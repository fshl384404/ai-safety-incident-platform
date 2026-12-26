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
    record Identity(long id,int generation){}
    static long uid(){return ((Identity)SecurityContextHolder.getContext().getAuthentication().getPrincipal()).id();}
    Sessions(AccountMapper users,Store store,StringRedisTemplate redis){this.users=users;this.store=store;this.redis=redis;}

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        Filter validateSession=(request,response,chain)->{
            var context=SecurityContextHolder.getContext();
            var a=context.getAuthentication();
            if(a!=null && a.getPrincipal() instanceof Identity who) {
                var user=users.selectById(who.id());
                if(user==null || !user.enabled || user.generation!=who.generation()){
                    var expired=SecurityContextHolder.createEmptyContext();
                    SecurityContextHolder.setContext(expired);
                    new HttpSessionSecurityContextRepository().saveContext(expired,(HttpServletRequest)request,(HttpServletResponse)response);
                    var session=((HttpServletRequest)request).getSession(false);
                    if(session!=null) session.invalidate();
                }
            }
            chain.doFilter(request,response);
        };
        return http.addFilterBefore(validateSession,AnonymousAuthenticationFilter.class)
            .authorizeHttpRequests(r->r.requestMatchers("/api/admin/**").hasRole("ADMIN")
                .requestMatchers("/api/auth/**","/error").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/search-assistant").permitAll()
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
        var m=store.db.queryForMap("select id,username,email,role,nickname from app_user where id=?",uid());
        m.put("tags",store.db.queryForList("select tag_id from subscription where user_id=?",Long.class,uid()));
        m.put("unread",store.count("select count(*) from notice n join incident i on i.id=n.event_id where i.status='PUBLISHED' and n.user_id=? and n.seen=0",uid()));
        return m;
    }
    static String password(JsonNode data){
        String v=data.path("password").asText("");
        check(!v.isBlank() && v.length()>=8 && v.getBytes(java.nio.charset.StandardCharsets.UTF_8).length<=72,"密码至少 8 位，最多 72 字节");
        return v;
    }
    @PostMapping({"/auth/register","/auth/login"})
    void sign(@RequestBody JsonNode data,HttpServletRequest req,HttpServletResponse res){
        String name=text(data,"username",190,true);
        String bucket="ais:auth:"+req.getRemoteAddr()+":"+System.currentTimeMillis()/60000;
        long n=redis.opsForValue().increment(bucket);
        if(n==1) redis.expire(bucket,Duration.ofMinutes(2));
        if(n>60) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"请稍后再试");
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

    @PatchMapping("/me")
    void edit(@RequestBody JsonNode data,HttpServletRequest request){
        if(!data.path("password").asText("").isEmpty()){
            check(bcrypt.matches(data.path("old").asText(),users.selectById(uid()).passwordHash),"原密码不正确");
            store.db.update("update app_user set password_hash=?,generation=generation+1 where id=?",bcrypt.encode(password(data)),uid());
            logout(request);
        }else store.db.update("update app_user set nickname=? where id=?",text(data,"nickname",60,true),uid());
    }
}


