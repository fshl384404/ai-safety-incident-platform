package edu.course.aisafety.platform;

import edu.course.aisafety.platform.SearchQueryParser.DateRange;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.StringJoiner;

/** 查询公开事件并按相关度排序，集中维护检索 SQL、评分规则和结果转换。 */
@Repository
class EventSearchRepository {
    private static final int RESULT_LIMIT = 6;
    private static final int SUMMARY_LIMIT = 500;
    // 中英文命中同一字段只计一次。多个字段可以累加，文档还覆盖来源、时间线等内容。
    private static final String TERM_SCORE = """
        case when locate(lower(:%1$s),lower(i.title))>0
               or locate(lower(:%1$s),lower(i.document->>'$.titleZh'))>0 then 5 else 0 end
      + case when exists (
            select 1 from incident_tag it join tag t on t.id=it.tag_id
            where it.event_id=i.id and t.active and locate(lower(:%1$s),lower(t.name))>0
        ) then 4 else 0 end
      + case when locate(lower(:%1$s),lower(i.summary))>0
               or locate(lower(:%1$s),lower(i.document->>'$.summaryZh'))>0 then 3 else 0 end
      + case when locate(lower(:%1$s),lower(cast(i.document as char)))>0 then 1 else 0 end
        """;

    private final NamedParameterJdbcTemplate db;

    EventSearchRepository(JdbcTemplate jdbc) {
        this.db = new NamedParameterJdbcTemplate(jdbc);
    }

    /**
     * 先按发生日期缩小候选集，再计算相关度并取前六条。空词列表允许按日期单独检索。
     * 返回列表不可增删，元素保留为可变 Map，供 SearchAssistant 补入关联内容。
     */
    List<Map<String, Object>> findEvents(List<String> terms, DateRange dates) {
        var params = new MapSqlParameterSource("limit", RESULT_LIMIT);
        // scoreN 的下标对应 terms 的位置。排序使用总分，toSearchResult 通过各列的正分项还原命中词。
        var scores = new StringJoiner(", ", ", ", "").setEmptyValue("");
        var total = new StringJoiner(" + ").setEmptyValue("0");
        // 只拼接程序生成的参数名与列名，用户输入全部交给 JDBC 绑定。
        for (int index = 0; index < terms.size(); index++) {
            String parameter = "term" + index;
            String column = "score" + index;
            params.addValue(parameter, terms.get(index));
            scores.add(TERM_SCORE.formatted(parameter) + " as " + column);
            total.add(column);
        }

        String dateFilter = "";
        if (dates.from() != null) {
            dateFilter = "and i.occurred_on >= :from and i.occurred_on < :to";
            params.addValue("from", dates.from()).addValue("to", dates.toExclusive());
        }

        // 先按分数和发布时间选出编号，再为入选事件取摘要和标签。仅指定年份时保留零分记录。
        String sql = """
            with scored as (
                select i.id, i.published_at %s
                from incident i where i.status='PUBLISHED' %s
            ), ranked as (
                select scored.*, %s as matchScore from scored
                order by matchScore desc, published_at desc, id desc
                limit :limit
            )
            select ranked.*, i.occurred_on occurredOn,
                   coalesce(nullif(i.document->>'$.titleZh',''),i.title) title,
                   coalesce(nullif(i.document->>'$.summaryZh',''),i.summary) summary,
                   (select group_concat(t.name order by t.kind,t.name separator '、')
                    from incident_tag it join tag t on t.id=it.tag_id and t.active
                    where it.event_id=i.id) tagNames
            from ranked join incident i on i.id=ranked.id
            %s
            order by ranked.matchScore desc, ranked.published_at desc, ranked.id desc
            """.formatted(scores, dateFilter, total, terms.isEmpty() ? "" : "where ranked.matchScore > 0");

        return db.queryForList(sql, params).stream()
            .map(row -> toSearchResult(row, terms))
            .toList();
    }

    private static Map<String, Object> toSearchResult(Map<String, Object> row, List<String> terms) {
        String summary = Objects.toString(row.get("summary"), "");
        String tags = Objects.toString(row.get("tagNames"), "");
        // 直接复用每个词的得分，避免在 Java 中重复检索整份文档。
        var matched = new ArrayList<String>();
        for (int index = 0; index < terms.size(); index++) {
            if (((Number) row.get("score" + index)).intValue() > 0) matched.add(terms.get(index));
        }

        var item = new LinkedHashMap<String, Object>();
        item.put("id", ((Number) row.get("id")).longValue());
        item.put("title", row.get("title"));
        item.put("summary", summary.length() > SUMMARY_LIMIT ? summary.substring(0, SUMMARY_LIMIT) + "…" : summary);
        item.put("occurredOn", row.get("occurredOn"));
        item.put("publishedAt", row.get("published_at"));
        item.put("tags", tags.isBlank() ? List.of() : Arrays.stream(tags.split("、")).filter(tag -> !tag.isBlank()).toList());
        item.put("matchReason", matched.isEmpty() ? "发生时间符合描述" : "匹配词：" + String.join("、", matched));
        return item;
    }

    /** 仅附带公开可见的关联帖子和报告，内部处理内容不会进入模型上下文。 */
    List<Map<String, Object>> relatedContent(long eventId) {
        return db.queryForList("""
            select c.id,c.kind,c.title,left(c.body,220) excerpt,c.created_at createdAt
            from contribution c
            where c.visibility='VISIBLE' and (
              (c.kind='POST' and c.event_id=:eventId) or
              (c.kind='REPORT' and exists(select 1 from report_event re where re.report_id=c.id and re.event_id=:eventId))
            )
            order by c.id desc limit 4
            """, new MapSqlParameterSource("eventId", eventId));
    }
}
