package edu.course.aisafety.platform;

import jakarta.servlet.Filter;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 配置接口权限，并剔除停用、注销或凭据已变更的会话。 */
@Configuration(proxyBeanMethods = false)
class SessionSecurity {
    private record FlagEntry(boolean enabled, int generation, long expiresAt) {}
    private static final Map<Long, FlagEntry> flagCache = new ConcurrentHashMap<>();
    private final AccountMapper users;

    SessionSecurity(AccountMapper users) {
        this.users = users;
    }

    static void clearUserCache() {
        flagCache.clear();
    }

    private boolean isCurrent(Sessions.Identity who) {
        long now = System.currentTimeMillis();
        // 同一账号的多个会话共享短期状态缓存，每次仍需用各自登录时的版本号核对。
        FlagEntry cached = flagCache.get(who.id());
        if (cached == null || cached.expiresAt() < now) {
            var user = users.selectById(who.id());
            cached = new FlagEntry(user != null && user.enabled && !user.deactivated,
                user != null ? user.generation : -1, now + 5_000L);
            flagCache.put(who.id(), cached);
        }
        return cached.enabled() && cached.generation() == who.generation();
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        Filter validateSession = (request, response, chain) -> {
            // 公开健康探测不读取账号，避免数据库中断时在进入探测前阻塞。
            if (request instanceof HttpServletRequest req && req.getRequestURI().startsWith("/api/")
                    && !"/api/health".equals(req.getRequestURI())) {
                var auth = SecurityContextHolder.getContext().getAuthentication();
                if (auth != null && auth.getPrincipal() instanceof Sessions.Identity who && !isCurrent(who)) {
                    SecurityContextHolder.clearContext();
                    var session = req.getSession(false);
                    if (session != null) session.invalidate();
                }
            }
            chain.doFilter(request, response);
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

}
