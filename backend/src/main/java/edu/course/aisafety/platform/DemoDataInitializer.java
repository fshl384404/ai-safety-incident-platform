package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;

@Component
class DemoDataInitializer implements CommandLineRunner {
    private final Store store;
    private final Publication publication;
    @Value("${ADMIN_PASSWORD:LocalDemo2026!}") String adminPassword;
    DemoDataInitializer(Store store,Publication publication){this.store=store;this.publication=publication;}

    @Override @Transactional public void run(String... args)throws Exception {
        var db=store.db;
        if(store.count("select count(*) from app_user where username='admin'")==0)
            store.insert("insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)","admin","admin@local.invalid","平台管理员",Sessions.bcrypt.encode(adminPassword),"ADMIN");
        // Only fill gaps. Existing events, including archived and restored versions, belong to the editor.
        var existing=new HashSet<>(db.queryForList("select seed_id from incident where seed_id is not null",Integer.class));
        var tagIds=new HashMap<String,Long>();
        try(var input=new ClassPathResource("seed-events.json").getInputStream()){
            for(JsonNode e:store.mapper.readTree(input)){
                int seed=e.required("id").asInt();
                if(existing.contains(seed)) continue;
                String time=e.required("publishedAt").asText();
                for(JsonNode t:e.required("tags")){
                    String name=t.required("name").asText();
                    long tagId=ensureTag(name,t.required("kind").asText(),tagIds);
                    ((ObjectNode)t).put("id",tagId);
                }
                var doc=publication.normalize(e,true);
                long id=store.insert("""
                    insert into incident(title,summary,occurred_on,published_at,updated_at,status,document,revision,seed_id)
                    values(?,?,?,?,?,'PUBLISHED',?,1,?)
                    """,e.path("title").asText(),e.path("summary").asText(),e.path("occurredOn").asText(),time,time,doc.toString(),seed);
                publication.links(id,doc);
                db.update("insert into revision(event_id,number,snapshot,note,created_at) values(?,1,?,'首次发布',?)",id,doc.toString(),time);
            }
        }
        // Enrichment and the demo accounts are committed in the same transaction.
        // Existing installations must retain later tag renames and deactivations.
        if(store.count("select count(*) from app_user where username='demo-community-1'")==0){
            enrichExisting(tagIds);
            seedCommunity();
        }
    }

    private long ensureTag(String name,String kind,Map<String,Long> ids){
        return ids.computeIfAbsent(name,key->{
            store.db.update("insert into tag(name,kind) values(?,?) on duplicate key update name=name",key,kind);
            return store.count("select id from tag where name=?",key);
        });
    }

    /** Add generated labels and a few factual revisions to the already-imported public records. */
    private void enrichExisting(Map<String,Long> tagIds)throws Exception{
        JsonNode root;
        try(var input=new ClassPathResource("seed-community.json").getInputStream()) { root=store.mapper.readTree(input); }
        var seeds=new HashMap<Integer,JsonNode>();
        try(var input=new ClassPathResource("seed-events.json").getInputStream()) {
            for(JsonNode e:store.mapper.readTree(input)) seeds.put(e.path("id").asInt(),e);
        }
        var additions=root.path("tags");
        var edits=root.path("edits");
        for(JsonNode e:seeds.values()){
            int seed=e.path("id").asInt();
            var rows=store.db.queryForList("select id,document,revision,published_at publishedAt from incident where seed_id=? and status='PUBLISHED'",seed);
            if(rows.isEmpty()) continue;
            var row=rows.getFirst();
            int revision=((Number)row.get("revision")).intValue();
            boolean hasTags=additions.has(String.valueOf(seed)) && additions.path(String.valueOf(seed)).isArray() && additions.path(String.valueOf(seed)).size()>0;
            JsonNode edit=edits.path(String.valueOf(seed));
            if(!hasTags && !edit.isArray()) continue;
            boolean hasEdit=edit.isArray() && edit.size()>=3;
            // Never rewrite a published revision on startup, even when its note matches the seed.
            if(revision!=1) continue;
            var doc=store.json(row.get("document"));
            var tags=store.mapper.createArrayNode();
            for(JsonNode t:e.path("tags")){
                long id=ensureTag(t.path("name").asText(),t.path("kind").asText(),tagIds);
                tags.addObject().put("id",id).put("kind",t.path("kind").asText()).put("name",t.path("name").asText());
            }
            doc.set("tags",tags);
            if(hasEdit) doc.put(edit.get(1).asText(),edit.get(2).asText());
            JsonNode normalized;
            try {
                normalized=publication.normalize(doc,true);
            } catch (RuntimeException ignored) {
                continue;
            }
            if(normalized.equals(store.json(row.get("document")))) continue;
            int changed=store.db.update("""
                update incident set document=?,revision=2,row_version=row_version+1,
                    updated_at=greatest(now(),published_at,updated_at)
                where id=? and revision=1 and row_version=0 and status='PUBLISHED'
                """,normalized.toString(),row.get("id"));
            if(changed==0) continue;
            publication.links(((Number)row.get("id")).longValue(),normalized);
            store.db.update("""
                insert into revision(event_id,number,snapshot,note,created_at)
                select id,revision,document,?,updated_at from incident where id=?
                """,hasEdit?"补充公开资料":"补充标签",row.get("id"));
        }
    }

    private void seedCommunity()throws Exception{
        JsonNode root;
        try(var input=new ClassPathResource("seed-community.json").getInputStream()) { root=store.mapper.readTree(input); }
        var users=new ArrayList<Long>();
        for(int i=1;i<=50;i++) users.add(store.insert("insert into app_user(username,email,nickname,password_hash,role) values(?,?,?,?,?)",
                "demo-community-"+i,"demo-community-"+i+"@local.invalid","演示用户"+i,Sessions.bcrypt.encode(UUID.randomUUID().toString()),"USER"));
        var postIds=new ArrayList<Long>();
        for(int i=0;i<root.path("posts").size();i++){
            JsonNode p=root.path("posts").get(i); Long event=eventId(p.path("eventId"));
            postIds.add(store.insert("insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?, ?,?,?, 'VISIBLE')",
                    users.get(i%users.size()),"POST",event,p.path("title").asText(),p.path("body").asText(),"本地演示"));
        }
        var reportIds=new ArrayList<Long>();
        for(int i=0;i<root.path("reports").size();i++){
            JsonNode p=root.path("reports").get(i); Long event=eventId(p.path("eventId"));
            long id=store.insert("insert into contribution(author,kind,event_id,title,body,labels,state,visibility) values(?,?,?, ?,?,?,?,'VISIBLE')",
                    users.get((i+3)%users.size()),"REPORT",event,p.path("title").asText(),p.path("body").asText(),"本地演示",p.path("state").asText());
            if(event!=null) store.db.update("insert ignore into report_event(report_id,event_id) values(?,?)",id,event);
            reportIds.add(id);
        }
        for(int i=0;i<root.path("comments").size();i++){
            JsonNode c=root.path("comments").get(i);
            String kind=c.path("parentKind").asText(); int index=c.path("parentIndex").asInt();
            if(kind.equals("POST")) store.db.update("insert into contribution(author,kind,post_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",users.get(i%users.size()),"COMMENT",postIds.get(index),c.path("body").asText());
            else if(kind.equals("REPORT")) store.db.update("insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",users.get(i%users.size()),"COMMENT",eventId(root.path("reports").get(index).path("eventId")),c.path("body").asText());
            else store.db.update("insert into contribution(author,kind,event_id,title,body,labels,visibility) values(?,?,?,'',?,'本地演示','VISIBLE')",users.get(i%users.size()),"COMMENT",eventId(c.path("eventSeedId")),c.path("body").asText());
        }
    }

    private Long eventId(JsonNode seed){
        if(seed.isMissingNode() || seed.isNull() || seed.asText().isBlank()) return null;
        var ids=store.db.queryForList("select id from incident where seed_id=? and status='PUBLISHED'",Long.class,seed.asInt());
        return ids.isEmpty()?null:ids.getFirst();
    }
}
