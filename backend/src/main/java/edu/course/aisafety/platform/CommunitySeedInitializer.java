package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.UUID;

/** 创建本地演示用的社区账号、帖子、报告和评论。 */
@Component
class CommunitySeedInitializer {
    private final Store store;
    CommunitySeedInitializer(Store store){this.store=store;}

    /** 社区演示账号使用的昵称，避免“演示用户”这类明显模板化的名称。 */
    private static final String[] NICKNAMES = {
        "林深见鹿","安全观测员","路过的运维","小周的笔记本","NLP搬运工","午夜编译","山雨","阿澈","不睡觉的猫","旧城以西",
        "数据清洁工","半糖去冰","陈默","Kira","老K的观察","夏目","安全小白","风过无痕","一颗栗子","Rita",
        "北纬三十九","匿名读者_07","橘子汽水","周三下午","Debug人生","木子李","小满","Alan","阿墨","云端漫步",
        "清风徐来","Nova","迟到的更新","十五","小鹿乱撞","边界条件","陆离","Yuki","白噪音","程序猿甲",
        "沈知","雾里看花","七月流火","小鱼干","Chris","一叶知秋","阿Ken","糯米团子","山河","路过人间"
    };

    /** 清理演示账号发布的重复评论，每组保留最早一条。 */
    void removeDuplicateDemoComments(){
        store.db.update("""
            delete duplicate_comment from contribution duplicate_comment
            join app_user duplicate_author on duplicate_author.id=duplicate_comment.author
            join contribution kept_comment on kept_comment.id<duplicate_comment.id
                and kept_comment.kind='COMMENT'
                and kept_comment.event_id <=> duplicate_comment.event_id
                and kept_comment.post_id <=> duplicate_comment.post_id
                and kept_comment.body=duplicate_comment.body
            join app_user kept_author on kept_author.id=kept_comment.author
            where duplicate_comment.kind='COMMENT'
                and duplicate_author.username like 'demo-community-%'
                and kept_author.username like 'demo-community-%'
            """);
    }

    void seed()throws Exception {
        JsonNode root;
        try(var input=new ClassPathResource("seed-community.json").getInputStream()){
            root=store.mapper.readTree(input);
        }
        var users=new ArrayList<Long>();
        for(int i=1;i<=50;i++) users.add(store.insert(
            "insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)",
            "demo-community-"+i,"demo-community-"+i+"@local.invalid",NICKNAMES[(i-1)%NICKNAMES.length],
            Sessions.bcrypt.encode(UUID.randomUUID().toString()),"USER"));
        var posts=new ArrayList<Long>();
        for(int i=0;i<root.path("posts").size();i++){
            JsonNode post=root.path("posts").get(i);
            Long event=eventId(post.path("eventId"));
            posts.add(store.insert(
                "insert into contribution(author,kind,event_id,title,body,visibility,created_at) values(?,?,?, ?,?, 'VISIBLE', date_sub(now(), interval ? day))",
                users.get(i%users.size()),"POST",event,post.path("title").asText(),post.path("body").asText(),i%4));
        }
        for(int i=0;i<root.path("reports").size();i++){
            JsonNode report=root.path("reports").get(i);
            Long event=eventId(report.path("eventId"));
            long id=store.insert(
                "insert into contribution(author,kind,event_id,title,body,url,state,answer,visibility) values(?,?,?, ?,?,?,?,?, 'VISIBLE')",
                users.get((i+3)%users.size()),"REPORT",event,report.path("title").asText(),
                report.path("body").asText(),report.hasNonNull("url")?report.path("url").asText():null,
                report.path("state").asText(),
                report.hasNonNull("answer")?report.path("answer").asText():null);
            if(event!=null) store.db.update("insert ignore into report_event(report_id,event_id) values(?,?)",id,event);
        }
        seedComments(root,users,posts);
    }

    private void seedComments(JsonNode root,ArrayList<Long> users,ArrayList<Long> posts){
        for(int i=0;i<root.path("comments").size();i++){
            JsonNode comment=root.path("comments").get(i);
            String kind=comment.path("parentKind").asText();
            int index=comment.path("parentIndex").asInt();
            if(kind.equals("POST")) store.db.update(
                "insert into contribution(author,kind,post_id,title,body,visibility) values(?,?,?,'',?,'VISIBLE')",
                users.get(i%users.size()),"COMMENT",posts.get(index),comment.path("body").asText());
            else if(kind.equals("REPORT")) store.db.update(
                "insert into contribution(author,kind,event_id,title,body,visibility) values(?,?,?,'',?,'VISIBLE')",
                users.get(i%users.size()),"COMMENT",eventId(root.path("reports").get(index).path("eventId")),comment.path("body").asText());
            else store.db.update(
                "insert into contribution(author,kind,event_id,title,body,visibility) values(?,?,?,'',?,'VISIBLE')",
                users.get(i%users.size()),"COMMENT",eventId(comment.path("eventSeedId")),comment.path("body").asText());
        }
    }

    private Long eventId(JsonNode seed){
        if(seed.isMissingNode() || seed.isNull() || seed.asText().isBlank()) return null;
        var ids=store.db.queryForList(
            "select id from incident where seed_id=? and status='PUBLISHED'",Long.class,seed.asInt());
        return ids.isEmpty()?null:ids.getFirst();
    }
}
