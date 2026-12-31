package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;

@RestController
@RequestMapping("/api")
class Sessions {
    private final AccountMapper users;
    private final Store store;
    private final StringRedisTemplate redis;
    static final BCryptPasswordEncoder bcrypt=new BCryptPasswordEncoder();
    private final Map<String,long[]> localAuthBuckets=new java.util.concurrent.ConcurrentHashMap<>();
    // Identity 只记录登录时的 generation 快照。SessionSecurity 将其与账号当前值比较，统一失效旧会话。
    record Identity(long id,int generation){}
    private record LoginAccount(Identity identity,String role,String passwordHash){}
    static long uid(){return ((Identity)SecurityContextHolder.getContext().getAuthentication().getPrincipal()).id();}
    /** 当前登录用户编号；未登录（匿名访问）时返回 null，供公开接口判断身份。 */
    static Long currentUid(){
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a!=null && a.getPrincipal() instanceof Identity who) return who.id();
        return null;
    }
    Sessions(AccountMapper users,Store store,StringRedisTemplate redis){this.users=users;this.store=store;this.redis=redis;}

    // 匿名请求也要调用 getToken() 取得登录、注册所需的 CSRF 令牌。me() 依赖已认证的 Principal。
    @GetMapping("/session")
    Object session(CsrfToken token,java.security.Principal p){
        var data=new HashMap<String,Object>();
        data.put("csrf",token.getToken());
        if(p!=null) data.put("user",me());
        return data;
    }
    @GetMapping("/me")
    Object me(){
        var m=store.db.queryForMap("select id,username,email,role,nickname,avatar from app_user where id=?",uid());
        m.put("tags",store.db.queryForList("select tag_id from subscription where user_id=?",Long.class,uid()));
        m.put("unread",store.count("select count(*) from notice n join incident i on i.id=n.event_id where i.status='PUBLISHED' and n.user_id=? and n.seen=0",uid())
            + store.count("select count(*) from user_message where user_id=? and seen=false",uid()));
        return m;
    }
    // BCrypt 的输入上限按字节计算，中文等多字节字符不能只按字符串长度判断。
    static String password(JsonNode data){
        String v=data.path("password").asText("");
        check(!v.isBlank() && v.length()>=8 && v.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=72,"密码至少 8 位，最多 72 字节");
        return v;
    }
    /** 登录注册限流：优先用 Redis 全局限流，Redis 不可用时自动降级到单机内存计数，避免登录直接 500。 */
    void checkAuthRateLimit(HttpServletRequest req){
        long window=System.currentTimeMillis()/60000;
        String ip=req.getRemoteAddr();
        long n;
        try{
            // 分钟编号决定计数窗口，两分钟的过期时间只用于回收旧计数。
            String bucket="ais:auth:"+ip+":"+window;
            Long v=redis.opsForValue().increment(bucket);
            if(v==null) throw new IllegalStateException("redis unavailable");
            if(v==1) redis.expire(bucket,Duration.ofMinutes(2));
            n=v;
        }catch(Exception e){
            long[] slot=localAuthBuckets.computeIfAbsent(ip+":"+window,key->new long[2]);
            synchronized(slot){n=++slot[0];slot[1]=System.currentTimeMillis();}
            if(localAuthBuckets.size()>5000) localAuthBuckets.entrySet().removeIf(en->{
                long[] s=en.getValue(); synchronized(s){return System.currentTimeMillis()-s[1]>120_000L;}
            });
        }
        if(n>60) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"请稍后再试");
    }

    @PostMapping({"/auth/register","/auth/login"})
    void sign(@RequestBody JsonNode data,HttpServletRequest req,HttpServletResponse res){
        String name=text(data,"username",190,true);
        checkAuthRateLimit(req);
        if(req.getRequestURI().endsWith("register")){
            String email=text(data,"email",190,true);
            check(name.matches("[a-zA-Z0-9_]{3,40}"),"用户名需为 3 到 40 位英文、数字或下划线");
            check(email.matches("[^ @]+@[^ @]+[.][^ @]+"),"请检查邮箱地址");
            var emailTaken=store.count("select count(*) from app_user where email=?",email)>0;
            check(!emailTaken,"邮箱已经注册");
            try { store.insert("insert into app_user(username,email,nickname,password_hash) values(?,?,?,?)",name,email,name,bcrypt.encode(password(data))); }
            catch(org.springframework.dao.DuplicateKeyException e){ throw new ResponseStatusException(HttpStatus.CONFLICT,"用户名或邮箱已经注册"); }
        }
        // 注册成功后也通过这一步完成登录。用户名不允许包含 @，因此可以据此识别邮箱。
        // 直接读取当前事务中的账号状态，避免同一事务里刚注销或停用的账号命中 MyBatis 本地缓存。
        String field=name.contains("@")?"email":"username";
        var accounts=store.db.query("""
            select id,generation,role,password_hash from app_user
            where enabled=true and deactivated=false and %s=?
            """.formatted(field), (rs,n)->new LoginAccount(
                new Identity(rs.getLong("id"),rs.getInt("generation")),
                rs.getString("role"),rs.getString("password_hash")),name);
        check(!accounts.isEmpty() && bcrypt.matches(data.path("password").asText(),accounts.get(0).passwordHash()),
            "账号或密码错误，或账号已停用");
        var user=accounts.get(0);
        // 认证成功后让原会话失效，再显式保存新建的 SecurityContext，避免沿用认证前的会话标识。
        req.getSession().invalidate();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(user.identity(),null,
            List.of(new SimpleGrantedAuthority("ROLE_"+user.role()))));
        SecurityContextHolder.setContext(context);
        new HttpSessionSecurityContextRepository().saveContext(context,req,res);
    }
    @PostMapping("/auth/logout")
    void logout(HttpServletRequest req){req.getSession().invalidate();SecurityContextHolder.clearContext();}

    private static final Set<String> AVATARS=Set.of("cobalt","cyan","violet","emerald","coral","amber","indigo","rose");

    @PatchMapping("/me")
    void edit(@RequestBody JsonNode data,HttpServletRequest request){
        if(!data.path("password").asText("").isEmpty()){
            check(bcrypt.matches(data.path("old").asText(),users.selectById(uid()).passwordHash),"原密码不正确");
            check(store.db.update("update app_user set password_hash=?,generation=generation+1 where id=? and enabled and not deactivated",
                bcrypt.encode(password(data)),uid())==1,"账号状态已变化");
            SessionSecurity.clearUserCache();
            logout(request);
            return;
        }
        String nickname=text(data,"nickname",60,true);
        String avatar=data.hasNonNull("avatar")?data.path("avatar").asText():null;
        if(avatar!=null && !avatar.isEmpty()) check(AVATARS.contains(avatar),"头像无效");
        else avatar=null;
        // 防止注销前已进入控制器的请求在匿名化完成后写回原昵称和头像。
        check(store.db.update("update app_user set nickname=?,avatar=? where id=? and enabled and not deactivated",
            nickname,avatar,uid())==1,"账号状态已变化");
    }

    /** 注销账户：停用并匿名化账号、清理个人数据、立即失效会话；公开内容保留并显示为「已注销用户」。 */
    @DeleteMapping("/me")
    @Transactional
    void deactivate(HttpServletRequest request){
        long who=uid();
        var account=users.selectById(who);
        check(!"ADMIN".equals(account.role),"管理员账号不可注销");
        String tag="deleted_"+who;
        check(store.db.update("""
            update app_user set deactivated=true,enabled=false,generation=generation+1,username=?,email=?,
            nickname='已注销用户',avatar=null,password_hash=? where id=? and enabled and not deactivated
            """,tag,tag+"@local.invalid",bcrypt.encode(UUID.randomUUID().toString()),who)==1,"账号状态已变化");
        store.db.update("delete from notice where user_id=?",who);
        store.db.update("delete from user_message where user_id=?",who);
        store.db.update("delete from subscription where user_id=?",who);
        store.db.update("delete from favorite where user_id=?",who);
        store.db.update("delete from view_history where user_id=?",who);
        SessionSecurity.clearUserCache();
        logout(request);
    }
}
