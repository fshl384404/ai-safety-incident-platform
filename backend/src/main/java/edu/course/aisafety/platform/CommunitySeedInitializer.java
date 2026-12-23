package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.UUID;

/** 创建本地演示用的社区账号、帖子、线索和评论。 */
@Component
class CommunitySeedInitializer {
    private final Store store;
    CommunitySeedInitializer(Store store){this.store=store;}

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
            "demo-community-"+i,"demo-community-"+i+"@local.invalid","演示用户"+i,
            Sessions.bcrypt.encode(UUID.randomUUID().toString()),"USER"));
        var posts=new ArrayList<Long>();
        for(int i=0;i<root.path("posts").size();i++){
            JsonNode post=root.path("posts").get(i);
            Long event=eventId(post.path("eventId"));
            posts.add(store.insert(
                "insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?, ?,?,?, 'VISIBLE')",
                users.get(i%users.size()),"POST",event,post.path("title").asText(),post.path("body").asText(),"本地演示"));
        }
        for(int i=0;i<root.path("reports").size();i++){
            JsonNode report=root.path("reports").get(i);
            Long event=eventId(report.path("eventId"));
            long id=store.insert(
                "insert into contribution(author,kind,event_id,title,body,labels,state,visibility) values(?,?,?, ?,?,?,?,'VISIBLE')",
                users.get((i+3)%users.size()),"REPORT",event,report.path("title").asText(),
                report.path("body").asText(),"本地演示",report.path("state").asText());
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
                "insert into contribution(author,kind,post_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",
                users.get(i%users.size()),"COMMENT",posts.get(index),comment.path("body").asText());
            else if(kind.equals("REPORT")) store.db.update(
                "insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",
                users.get(i%users.size()),"COMMENT",eventId(root.path("reports").get(index).path("eventId")),comment.path("body").asText());
            else store.db.update(
                "insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",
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
