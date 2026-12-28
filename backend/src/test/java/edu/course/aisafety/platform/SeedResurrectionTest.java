package edu.course.aisafety.platform;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证被物理删除的种子事件/演示用户不会在重新初始化时被“复活”（事务内回滚，不污染数据库）。 */
@SpringBootTest(properties = {"AI_BASE_URL=", "AI_MODEL=", "AI_API_KEY="})
@Transactional
class SeedResurrectionTest {
    @Autowired DemoDataInitializer initializer;
    @Autowired AdminOps adminOps;
    @Autowired JdbcTemplate db;

    @org.junit.jupiter.api.AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void hardDeletedSeedEventAndDemoUserNeverResurrect() throws Exception {
        var adminRow = db.queryForMap("select id,generation from app_user where role='ADMIN' order by id limit 1");
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
            new Sessions.Identity(((Number) adminRow.get("id")).longValue(), ((Number) adminRow.get("generation")).intValue()),
            null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        // 上下文启动时已完成初始化，显式跑一次确保 app_meta 标记已落库
        initializer.runSeedIfNeeded();

        Long seedIncidentId = db.queryForList(
            "select id from incident where seed_id is not null and status='PUBLISHED' order by id limit 1", Long.class)
            .stream().findFirst().orElse(null);
        assertNotNull(seedIncidentId, "测试库应存在带 seed_id 的种子事件");
        Long seedId = db.queryForObject("select seed_id from incident where id=?", Long.class, seedIncidentId);
        long totalBefore = count("select count(*) from incident");

        // 物理删除一条种子事件后重新执行种子初始化，事件不得复活
        adminOps.deleteEvent(seedIncidentId, "回归测试删除种子事件");
        assertEquals(0, count("select count(*) from incident where id=?", seedIncidentId));
        initializer.runSeedIfNeeded();
        assertEquals(totalBefore - 1, count("select count(*) from incident"), "重启初始化不得复活已删除的种子事件");
        assertEquals(0, count("select count(*) from incident where seed_id=?", seedId));

        // 物理删除演示用户 demo-community-1 后重新执行初始化，不得重造整套社区种子
        Long demoUserId = db.queryForList("select id from app_user where username='demo-community-1'", Long.class)
            .stream().findFirst().orElse(null);
        if (demoUserId != null) {
            long usersBefore = count("select count(*) from app_user");
            adminOps.deleteUser(demoUserId, "回归测试删除演示用户");
            assertEquals(0, count("select count(*) from app_user where id=?", demoUserId));
            initializer.runSeedIfNeeded();
            assertEquals(usersBefore - 1, count("select count(*) from app_user"), "重启初始化不得重建被删除的演示用户");
            assertEquals(0, count("select count(*) from app_user where username='demo-community-1'"));
        }
    }

    private long count(String sql, Object... args) {
        Long v = db.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }
}
