package edu.course.aisafety.platform;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** 验证来源时间线回填只补空时间线、不改版本元数据且不覆盖已有节点（事务回滚，不污染数据库）。 */
@SpringBootTest(properties = {"AI_BASE_URL=", "AI_MODEL=", "AI_API_KEY="})
@Transactional
class TimelineBackfillTest {
    @Autowired EventSeedInitializer eventSeeds;
    @Autowired Store store;
    @Autowired JdbcTemplate db;

    @Test
    void backfillFillsOnlyEmptyTimelinesAndKeepsVersionMetadata() {
        Long id = db.queryForList(
            "select id from incident where status='PUBLISHED' and json_length(document,'$.sources')>=2 order by id limit 1",
            Long.class).get(0);
        db.update("update incident set document=json_set(document,'$.timeline',json_array()) where id=?", id);
        var before = db.queryForMap("select revision,row_version,updated_at from incident where id=?", id);

        eventSeeds.backfillSourceTimelines();

        var after = db.queryForMap("select revision,row_version,updated_at,document from incident where id=?", id);
        assertEquals(before.get("revision"), after.get("revision"), "回填不得改变 revision");
        assertEquals(before.get("row_version"), after.get("row_version"), "回填不得改变 row_version");
        assertEquals(before.get("updated_at"), after.get("updated_at"), "回填不得改变 updated_at");

        var timeline = store.json(after.get("document")).path("timeline");
        assertTrue(timeline.size() >= 2, "多来源事件应回填至少 2 个时间节点");
        var dates = new ArrayList<String>();
        for (var node : timeline) {
            assertFalse(node.path("title").asText().isBlank(), "时间线标题不能为空");
            assertTrue(node.path("title").asText().length() <= 250, "时间线标题应符合编辑器长度限制");
            assertFalse(node.path("url").asText().isBlank(), "时间线来源链接不能为空");
            dates.add(node.path("date").asText());
        }
        var sorted = new ArrayList<>(dates);
        sorted.sort(String::compareTo);
        assertEquals(sorted, dates, "时间线节点应按日期升序排列");

        // 人为写入自定义时间线后再次回填，已有节点必须原样保留
        var custom = store.mapper.createObjectNode();
        custom.put("date", "2024-01-01").put("precision", "日").put("title", "人工维护节点").put("body", "").put("url", "");
        var customArr = store.mapper.createArrayNode().add(custom);
        var docAfter = (com.fasterxml.jackson.databind.node.ObjectNode) store.json(after.get("document"));
        docAfter.set("timeline", customArr);
        db.update("update incident set document=? where id=?", docAfter.toString(), id);

        eventSeeds.backfillSourceTimelines();

        var again = store.json(db.queryForObject("select document from incident where id=?", String.class, id)).path("timeline");
        assertEquals(1, again.size(), "已有时间线的事件不得被再次回填覆盖");
        assertEquals("人工维护节点", again.get(0).path("title").asText());
    }
}
