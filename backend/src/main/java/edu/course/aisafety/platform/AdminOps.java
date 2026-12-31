package edu.course.aisafety.platform;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;

/**
 * 由 Publication 和 ModerationController 在写事务内调用。删除顺序受外键约束，
 * 通知和审计依赖删除前的查询结果，调用方须将整个操作放在同一事务内。
 */
@Component
class AdminOps {
    private final Store store;
    private final JdbcTemplate db;
    private final PlatformCache cache;
    private final Messages messages;
    AdminOps(Store store, PlatformCache cache, Messages messages) {
        this.store = store; this.db = store.db; this.cache = cache; this.messages = messages;
    }

    static String kindLabel(Object kind) {
        String k = String.valueOf(kind);
        return k.equals("REPORT") ? "报告" : k.equals("POST") ? "帖子" : "评论";
    }

    static String excerptTitle(Object title, Object body) {
        String t = title == null ? "" : String.valueOf(title).trim();
        if (!t.isEmpty()) return t.length() > 60 ? t.substring(0, 60) : t;
        String b = body == null ? "" : String.valueOf(body).replaceAll("\\s+", " ").trim();
        return b.length() > 40 ? b.substring(0, 40) + "…" : (b.isEmpty() ? "无标题内容" : b);
    }

    /** 内容被隐藏或删除后，清掉历史站内通知里指向该页面的链接，避免用户点击后进入 404。 */
    static void unlinkContentLinks(JdbcTemplate db, String kind, long id) {
        String path = "REPORT".equals(kind) ? "/reports/" + id : "POST".equals(kind) ? "/posts/" + id : null;
        if (path != null) db.update("update user_message set link=null where link=?", path);
    }

    /**
     * 删除主内容、直接回复及相关引用。
     * @param notifyAuthor 是否同时通知主内容作者和受影响的回复作者
     * @return 删除前直接指向主内容的未办结举报数，不含针对回复的举报
     */
    long deleteContent(long id, boolean notifyAuthor, String reason, long actorId) {
        var rows = db.queryForList("select id,author,kind,title,body from contribution where id=?", id);
        check(!rows.isEmpty(), "内容不存在");
        var row = rows.get(0);
        long author = ((Number) row.get("author")).longValue();
        String kind = String.valueOf(row.get("kind"));
        String summaryTitle = excerptTitle(row.get("title"), row.get("body"));
        long openFlags = store.count("select count(*) from complaint where target=? and result is null", id);

        // 记录将随主内容一并删除的评论作者（排除主内容作者本人，避免重复通知），按人数统计条数
        Map<Long, Integer> affectedReplyAuthors = new HashMap<>();
        if ("POST".equals(kind)) {
            for (var r : db.queryForList("select author,count(*) cnt from contribution where post_id=? and author<>? group by author", id, author)) {
                affectedReplyAuthors.put(((Number) r.get("author")).longValue(), ((Number) r.get("cnt")).intValue());
            }
        }
        int childCount = "POST".equals(kind)
            ? (int) store.count("select count(*) from contribution where post_id=?", id) : 0;

        unlinkContentLinks(db, kind, id);
        // 先删举报和报告事件关联，再删回复（子行）与本体，避开外键 NO ACTION 限制。
        db.update("delete from complaint where target=? or target in (select id from contribution where post_id=?)", id, id);
        db.update("delete from report_event where report_id=?", id);
        db.update("delete from contribution where post_id=?", id);
        db.update("delete from contribution where id=?", id);

        if (notifyAuthor) {
            String msgBody = "原内容：" + summaryTitle + "\n处理原因：" + reason
                + (childCount > 0 ? "\n同时移除回复 " + childCount + " 条" : "");
            messages.send(author, "SYSTEM", "你的" + kindLabel(kind) + "已被管理员删除", msgBody, null);
            for (var entry : affectedReplyAuthors.entrySet()) {
                messages.send(entry.getKey(), "SYSTEM", "你的评论已随帖子删除一并移除",
                    "原帖：" + summaryTitle + "\n移除评论：" + entry.getValue() + " 条\n处理原因：" + reason, null);
            }
        }
        return openFlags;
    }

    // 删除会先清理多张关联表。先锁定账号行并检查注销状态，使注销和管理员写操作按顺序执行。
    private Map<String,Object> lockEditableUser(long targetId) {
        var rows = db.queryForList("select username,role,enabled,deactivated from app_user where id=? for update", targetId);
        check(!rows.isEmpty(), "用户不存在");
        var user = rows.get(0);
        check("USER".equals(user.get("role")), "无法更改管理员账号");
        if (Boolean.TRUE.equals(user.get("deactivated")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号已注销，无法操作");
        return user;
    }

    void setUserEnabled(long targetId, boolean enabled, String reason) {
        var user = lockEditableUser(targetId);
        if (Boolean.valueOf(enabled).equals(user.get("enabled")))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "账号状态已变化，请刷新后重试");
        db.update("update app_user set enabled=?,generation=generation+1 where id=?", enabled, targetId);
        SessionSecurity.clearUserCache();
        store.audit(Sessions.uid(), enabled ? "启用用户" : "停用用户", targetId, reason);
    }

    /** 彻底删除普通用户及其名下内容、举报、订阅与个人记录。 */
    void deleteUser(long targetId, String reason) {
        var user = lockEditableUser(targetId);
        long actor = Sessions.uid();

        Set<Long> ids = new HashSet<>(db.queryForList("select id from contribution where author=?", Long.class, targetId));
        List<Long> postIds = db.queryForList("select id from contribution where author=? and kind='POST'", Long.class, targetId);
        Set<Long> childIds = new HashSet<>();
        for (List<Long> chunk : chunks(new ArrayList<>(postIds))) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            childIds.addAll(db.queryForList("select id from contribution where post_id in (" + ph + ")", Long.class, chunk.toArray()));
        }
        ids.addAll(childIds);
        Set<Long> grand = new HashSet<>();
        for (List<Long> chunk : chunks(new ArrayList<>(childIds))) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            grand.addAll(db.queryForList("select id from contribution where post_id in (" + ph + ")", Long.class, chunk.toArray()));
        }
        ids.addAll(grand);
        Set<Long> own = new HashSet<>(db.queryForList("select id from contribution where author=?", Long.class, targetId));

        // 记录将被连带移除评论的其他用户，删除后统一通知
        Map<Long, Integer> replyAuthors = new HashMap<>();
        for (List<Long> chunk : chunks(new ArrayList<>(ids))) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            for (var r : db.queryForList("select author,count(*) cnt from contribution where id in (" + ph + ") and author<>? and kind='COMMENT' group by author", appendParam(chunk, targetId))) {
                replyAuthors.put(((Number) r.get("author")).longValue(), ((Number) r.get("cnt")).intValue());
            }
        }

        for (List<Long> chunk : chunks(new ArrayList<>(ids))) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            db.update("delete from complaint where target in (" + ph + ")", chunk.toArray());
            db.update("delete from report_event where report_id in (" + ph + ")", chunk.toArray());
        }
        for (List<Long> chunk : chunks(new ArrayList<>(ids))) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            db.update("delete from contribution where post_id in (" + ph + ")", chunk.toArray());
        }
        List<Long> ownList = new ArrayList<>(own);
        for (List<Long> chunk : chunks(ownList)) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            db.update("delete from contribution where id in (" + ph + ")", chunk.toArray());
        }
        for (var entry : replyAuthors.entrySet()) {
            messages.send(entry.getKey(), "SYSTEM", "你的评论已随帖子删除一并移除",
                "原作者账号已被注销删除\n移除评论：" + entry.getValue() + " 条\n处理原因：" + reason, null);
        }

        db.update("delete from complaint where user_id=?", targetId);
        db.update("delete from notice where user_id=?", targetId);
        db.update("delete from user_message where user_id=?", targetId);
        db.update("delete from subscription where user_id=?", targetId);
        db.update("delete from favorite where user_id=?", targetId);
        db.update("delete from view_history where user_id=?", targetId);
        db.update("delete from audit where actor=?", targetId);
        int deleted = db.update("delete from app_user where id=?", targetId);
        check(deleted == 1, "删除用户失败");
        SessionSecurity.clearUserCache();
        store.audit(actor, "删除用户", targetId, user.get("username") + " / " + reason);
    }

    /** 彻底删除事件：清理订阅通知、标签、版本、收藏、历史、报告关联及事件下评论，并通知受影响的评论作者。 */
    void deleteEvent(long id, String reason) {
        var rows = db.queryForList("select id,title from incident where id=?", id);
        check(!rows.isEmpty(), "事件不存在");
        String title = String.valueOf(rows.get(0).get("title"));

        // 仅级联清理直属评论及其举报。帖子通过可空的 event_id 解关联，报告只删除 report_event 中的映射。
        List<Long> directComments = db.queryForList("select id from contribution where event_id=? and kind='COMMENT' and post_id is null", Long.class, id);
        Map<Long, Integer> commentAuthors = new HashMap<>();
        for (List<Long> chunk : chunks(directComments)) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            for (var r : db.queryForList("select author,count(*) cnt from contribution where id in (" + ph + ") group by author", chunk.toArray())) {
                commentAuthors.merge(((Number) r.get("author")).longValue(), ((Number) r.get("cnt")).intValue(), Integer::sum);
            }
        }

        db.update("update incident set merged_into=null where merged_into=?", id);
        for (List<Long> chunk : chunks(directComments)) {
            String ph = String.join(",", Collections.nCopies(chunk.size(), "?"));
            db.update("delete from complaint where target in (" + ph + ")", chunk.toArray());
            db.update("delete from contribution where id in (" + ph + ")", chunk.toArray());
        }
        db.update("update contribution set event_id=null where event_id=?", id);
        db.update("delete from report_event where event_id=?", id);
        db.update("delete from favorite where event_id=?", id);
        db.update("delete from view_history where event_id=?", id);
        db.update("delete from notice where event_id=?", id);
        db.update("delete from incident_tag where event_id=?", id);
        db.update("delete from revision where event_id=?", id);
        db.update("delete from incident where id=?", id);

        for (var entry : commentAuthors.entrySet()) {
            messages.send(entry.getKey(), "SYSTEM", "你在事件下的评论已被移除",
                "关联事件：" + title + "\n移除评论：" + entry.getValue() + " 条\n处理原因：" + reason, null);
        }
        cache.evictPublished();
        store.audit(Sessions.uid(), "删除事件", id, title + " / " + reason);
    }

    private static Object[] appendParam(List<Long> chunk, long extra) {
        Object[] arr = new Object[chunk.size() + 1];
        for (int i = 0; i < chunk.size(); i++) arr[i] = chunk.get(i);
        arr[chunk.size()] = extra;
        return arr;
    }

    private static List<List<Long>> chunks(List<Long> list) {
        List<List<Long>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += 500) out.add(list.subList(i, Math.min(list.size(), i + 500)));
        return out;
    }
}
