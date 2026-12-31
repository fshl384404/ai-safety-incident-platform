package edu.course.aisafety.platform;

import org.springframework.stereotype.Component;

/** 站内系统通知与管理员广播（独立于标签订阅事件通知 notice 表）。 */
@Component
class Messages {
    private final Store store;
    Messages(Store store){this.store=store;}

    void send(long userId, String kind, String title, String body, String link) {
        if (title == null || title.isBlank()) return;
        String safeTitle = title.length() > 250 ? title.substring(0, 250) : title;
        String safeBody = body == null ? "" : (body.length() > 8000 ? body.substring(0, 8000) : body);
        store.db.update("insert into user_message(user_id,kind,title,body,link) values(?,?,?,?,?)",
            userId, kind, safeTitle, safeBody, link);
    }

    int broadcast(String title, String body) {
        // INSERT ... SELECT 按接收者生成独立记录，各账号分别维护 seen，受影响行数即发送人数。
        int sent = store.db.update("""
            insert into user_message(user_id,kind,title,body)
            select id,'BROADCAST',?,? from app_user where enabled=true and role='USER'
            """, title, body);
        store.audit(Sessions.uid(), "广播通知", 0, title);
        return sent;
    }

    long unread(long userId) {
        return store.count("select count(*) from user_message where user_id=? and seen=false", userId);
    }
}
