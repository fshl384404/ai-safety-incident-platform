package edu.course.aisafety.platform;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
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
    private record FlagEntry(boolean enabled,int generation,long expiresAt){}
    private static final Map<Long,FlagEntry> flagCache=new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String,long[]> localAuthBuckets=new java.util.concurrent.ConcurrentHashMap<>();
    static void clearUserCache(){flagCache.clear();}
    record Identity(long id,int generation){}
    static long uid(){return ((Identity)SecurityContextHolder.getContext().getAuthentication().getPrincipal()).id();}
    /** 当前登录用户编号；未登录（匿名访问）时返回 null，供公开接口判断身份。 */
    static Long currentUid(){
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a!=null && a.getPrincipal() instanceof Identity who) return who.id();
        return null;
    }
    Sessions(AccountMapper users,Store store,StringRedisTemplate redis){this.users=users;this.store=store;this.redis=redis;}

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        Filter validateSession=(request,response,chain)->{
            // 静态页面与资源无需会话有效性查库；仅对 /api 校验，并用 5 秒短缓存减少突发重复查询。
            if(request instanceof HttpServletRequest req && req.getRequestURI().startsWith("/api")){
                var context=SecurityContextHolder.getContext();
                var a=context.getAuthentication();
                if(a!=null && a.getPrincipal() instanceof Identity who) {
                    long now=System.currentTimeMillis();
                    FlagEntry cached=flagCache.get(who.id());
                    if(cached==null || cached.expiresAt()<now){
                        var user=users.selectById(who.id());
                        cached=new FlagEntry(user!=null && user.enabled,user!=null?user.generation:-1,now+5_000L);
                        flagCache.put(who.id(),cached);
                    }
                    if(!cached.enabled() || cached.generation()!=who.generation()){
                        var expired=SecurityContextHolder.createEmptyContext();
                        SecurityContextHolder.setContext(expired);
                        new HttpSessionSecurityContextRepository().saveContext(expired,req,(HttpServletResponse)response);
                        var session=req.getSession(false);
                        if(session!=null) session.invalidate();
                    }
                }
            }
            chain.doFilter(request,response);
        };
        return http.addFilterBefore(validateSession,AnonymousAuthenticationFilter.class)
            .authorizeHttpRequests(r->r.requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/auth/**","/error").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/search-assistant","/api/search-assistant/stream").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/events/**","/api/tags","/api/health","/api/feed/**","/api/session","/api/statistics").permitAll()
                .requestMatchers("/api/**").authenticated().anyRequest().permitAll())
            .exceptionHandling(e->e.authenticationEntryPoint((q,s,x)->s.setStatus(401))
                .accessDeniedHandler((q,s,x)->s.setStatus(403)))
            .logout(l->l.disable()).requestCache(c->c.disable()).build();
    }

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
        var user=users.selectOne(new QueryWrapper<AccountMapper.Account>().eq(name.contains("@")?"email":"username",name));
        check(user!=null && user.enabled && bcrypt.matches(data.path("password").asText(),user.passwordHash),"账号或密码错误，或账号已停用");
        req.getSession().invalidate();
        var context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(new Identity(user.id,user.generation),null,List.of(new SimpleGrantedAuthority("ROLE_"+user.role))));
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
            store.db.update("update app_user set password_hash=?,generation=generation+1 where id=?",bcrypt.encode(password(data)),uid());
            logout(request);
            return;
        }
        String nickname=text(data,"nickname",60,true);
        String avatar=data.hasNonNull("avatar")?data.path("avatar").asText():null;
        if(avatar!=null && !avatar.isEmpty()) check(AVATARS.contains(avatar),"头像无效");
        else avatar=null;
        store.db.update("update app_user set nickname=?,avatar=? where id=?",nickname,avatar,uid());
    }

    /** 注销账户：停用并匿名化账号、清理个人数据、立即失效会话；公开内容保留并显示为「已注销用户」。 */
    @DeleteMapping("/me")
    @Transactional
    void deactivate(HttpServletRequest request){
        long who=uid();
        var account=users.selectById(who);
        check(!"ADMIN".equals(account.role),"管理员账号不可注销");
        String tag="deleted_"+who;
        store.db.update("""
            update app_user set enabled=false,generation=generation+1,username=?,email=?,
            nickname='已注销用户',avatar=null,password_hash=? where id=?
            """,tag,tag+"@local.invalid",bcrypt.encode(UUID.randomUUID().toString()),who);
        store.db.update("delete from notice where user_id=?",who);
        store.db.update("delete from user_message where user_id=?",who);
        store.db.update("delete from subscription where user_id=?",who);
        store.db.update("delete from favorite where user_id=?",who);
        store.db.update("delete from view_history where user_id=?",who);
        logout(request);
    }
}


