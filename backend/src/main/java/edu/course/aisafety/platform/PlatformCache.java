package edu.course.aisafety.platform;

import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/** 公开标签分面与统计聚合查询：缓存结果均为可变 JDK 集合，兼容 Redis JSON 反序列化。 */
@Service
class PlatformCache {
    private final Store store;
    private final JdbcTemplate db;
    private final CacheManager cacheManager;

    PlatformCache(Store store, JdbcTemplate db, CacheManager cacheManager) {
        this.store = store;
        this.db = db;
        this.cacheManager = cacheManager;
    }

    @Cacheable("facets")
    public Map<String, Object> facets() {
        var out = new LinkedHashMap<String, Object>();
        // 左连接保留尚未使用的启用标签。停用标签仅在仍有公开事件引用时出现在筛选列表中。
        out.put("items", new ArrayList<>(db.queryForList("""
            select t.id,t.name,t.kind,t.active,count(i.id) total from tag t
            left join incident_tag it on it.tag_id=t.id
            left join incident i on i.id=it.event_id and i.status='PUBLISHED'
            group by t.id having t.active or total>0 order by total desc,t.id
            """)));
        out.put("years", new ArrayList<>(db.queryForList(
            "select distinct year(occurred_on) y from incident where status='PUBLISHED' and occurred_on is not null order by y desc",
            Integer.class)));
        out.put("total", store.count("select count(*) from incident where status='PUBLISHED'"));
        return out;
    }

    @Cacheable("statistics")
    @Transactional(readOnly = true)
    public Map<String, Object> statistics() {
        var overview = new LinkedHashMap<String, Object>(db.queryForMap("""
            select count(*) totalEvents,coalesce(sum(json_length(document,'$.sources')),0) totalSources
            from incident where status='PUBLISHED'
            """));
        var tags = new ArrayList<>(db.queryForList("""
            select t.id,t.kind,t.name label,count(*) total
            from incident i join incident_tag it on it.event_id=i.id join tag t on t.id=it.tag_id
            where i.status='PUBLISHED' and t.active
            group by t.id order by total desc,t.name,t.id
            """));
        // 统计页只计入公开事件实际使用的启用标签，因此数量可能与筛选列表不同。
        overview.put("totalTags", tags.size());
        var totalSources = new java.math.BigDecimal(overview.get("totalSources").toString());
        var totalEvents = new java.math.BigDecimal(overview.get("totalEvents").toString());
        double avgSources = totalEvents.signum() == 0 ? 0d
            : totalSources.divide(totalEvents, 2, java.math.RoundingMode.HALF_UP).doubleValue();
        overview.put("avgSources", avgSources);
        var years = new ArrayList<>(db.queryForList("""
            select year(occurred_on) label,count(*) total from incident where status='PUBLISHED' and occurred_on is not null
            group by year(occurred_on) order by label
            """));
        var out = new LinkedHashMap<String, Object>();
        out.put("overview", overview);
        out.put("years", years);
        out.put("threats", tags.stream().filter(t -> "威胁类型".equals(t.get("kind"))).collect(Collectors.toCollection(ArrayList::new)));
        out.put("vendors", tags.stream().filter(t -> "供应商".equals(t.get("kind"))).limit(10).collect(Collectors.toCollection(ArrayList::new)));
        out.put("models", tags.stream().filter(t -> "模型".equals(t.get("kind"))).limit(10).collect(Collectors.toCollection(ArrayList::new)));
        return out;
    }

    /** 事件或标签数据变更后同步清理相关缓存，下一次读取自动回源重建。 */
    void evictPublished() {
        for (String name : new String[]{"facets", "statistics"}) {
            var cache = cacheManager.getCache(name);
            if (cache != null) {
                try { cache.clear(); } catch (RuntimeException ignored) { /* 由 errorHandler 兜底，这里防御直接调用 */ }
            }
        }
    }
}
