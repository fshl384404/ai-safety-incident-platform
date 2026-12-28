package edu.course.aisafety.platform;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class BackendGuardsTest {
    @Test
    void countQueryStripsOnlyOuterOrderBy() {
        assertEquals("select id from incident where status='PUBLISHED'",
            Store.withoutOrderBy("select id from incident where status='PUBLISHED' order by published_at desc,id desc"));
        assertEquals("select id from tag", Store.withoutOrderBy("select id from tag order by id"));
        assertEquals("select id from tag", Store.withoutOrderBy("select id from tag"));
    }

    @Test
    void loginRateLimitFallsBackToInMemoryWhenRedisUnavailable() {
        // 未连接真实 Redis 的 StringRedisTemplate 调用会抛异常，限流应自动落入内存桶而不抛 500。
        var sessions = new Sessions(null, null, new StringRedisTemplate());
        var req = new MockHttpServletRequest("POST", "/api/auth/login");
        req.setRemoteAddr("10.123.45.67");
        for (int i = 0; i < 60; i++) {
            sessions.checkAuthRateLimit(req);
        }
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
            () -> sessions.checkAuthRateLimit(req));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatusCode());

        // 不同 IP 互不影响
        var other = new MockHttpServletRequest("POST", "/api/auth/login");
        other.setRemoteAddr("10.123.45.68");
        assertDoesNotThrow(() -> sessions.checkAuthRateLimit(other));
    }
}
