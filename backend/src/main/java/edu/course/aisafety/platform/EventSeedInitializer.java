package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** 导入事件种子、双语字段及首次公开资料补充。 */
@Component
class EventSeedInitializer {
    private final Store store;
    private final Publication publication;

    EventSeedInitializer(Store store,Publication publication){this.store=store;this.publication=publication;}

    void importMissingEvents()throws Exception {
        var translations=readTranslations();
        var existing=new HashSet<>(store.db.queryForList(
            "select seed_id from incident where seed_id is not null",Integer.class));
        var tagIds=new HashMap<String,Long>();
        try(var input=new ClassPathResource("seed-events.json").getInputStream()){
            for(JsonNode event:store.mapper.readTree(input)){
                int seed=event.required("id").asInt();
                if(existing.contains(seed)) continue;
                String publishedAt=event.required("publishedAt").asText();
                attachTagIds(event,tagIds);
                addTranslation(event,translations.get(seed));
                var document=publication.normalize(event,true);
                long id=store.insert("""
                    insert into incident(title,summary,occurred_on,published_at,updated_at,status,document,revision,seed_id)
                    values(?,?,?,?,?,'PUBLISHED',?,1,?)
                    """,event.path("title").asText(),event.path("summary").asText(),event.path("occurredOn").asText(),
                    publishedAt,publishedAt,document.toString(),seed);
                publication.links(id,document);
                store.db.update("insert into revision(event_id,number,snapshot,note,created_at) values(?,1,?,'首次发布',?)",
                    id,document.toString(),publishedAt);
            }
        }
    }

    private void addTranslation(JsonNode event,JsonNode translation){
        if(translation==null) return;
        ((ObjectNode)event).put("titleZh",translation.path("titleZh").asText());
        ((ObjectNode)event).put("summaryZh",translation.path("summaryZh").asText());
    }

    void enrichExistingEvents()throws Exception {
        JsonNode seedCommunity=readJson("seed-community.json");
        var seeds=new HashMap<Integer,JsonNode>();
        try(var input=new ClassPathResource("seed-events.json").getInputStream()){
            for(JsonNode event:store.mapper.readTree(input)) seeds.put(event.path("id").asInt(),event);
        }
        var tagIds=new HashMap<String,Long>();
        JsonNode additions=seedCommunity.path("tags");
        JsonNode edits=seedCommunity.path("edits");
        for(JsonNode seedEvent:seeds.values()){
            int seed=seedEvent.path("id").asInt();
            var rows=store.db.queryForList(
                "select id,document,revision from incident where seed_id=? and status='PUBLISHED'",seed);
            if(rows.isEmpty()) continue;
            var row=rows.getFirst();
            int revision=((Number)row.get("revision")).intValue();
            boolean hasTags=additions.path(String.valueOf(seed)).isArray()
                && additions.path(String.valueOf(seed)).size()>0;
            JsonNode edit=edits.path(String.valueOf(seed));
            if(!hasTags && !edit.isArray()) continue;
            boolean hasEdit=edit.isArray() && edit.size()>=3;
            // 保留已经产生后续修订的记录，只补充仍处于第一个修订版本的演示事件。
            if(revision!=1) continue;
            var document=store.json(row.get("document"));
            var tags=store.mapper.createArrayNode();
            for(JsonNode tag:seedEvent.path("tags")){
                long id=ensureTag(tag.path("name").asText(),tag.path("kind").asText(),tagIds);
                tags.addObject().put("id",id).put("kind",tag.path("kind").asText()).put("name",tag.path("name").asText());
            }
            document.set("tags",tags);
            if(hasEdit) document.put(edit.get(1).asText(),edit.get(2).asText());
            JsonNode normalized;
            try{normalized=publication.normalize(document,true);}
            catch(RuntimeException ignored){continue;}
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

    /** 从已有公开来源的报道日期与标题生成时间线，只填充仍为空的非单来源事件，不改版本号、不触发通知。 */
    void backfillSourceTimelines(){
        var rows=store.db.queryForList("""
            select id,document from incident
            where status='PUBLISHED' and json_length(document,'$.timeline')=0 and json_length(document,'$.sources')>=2
            """);
        var datePattern=java.util.regex.Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
        for(var row:rows){
            var document=store.json(row.get("document"));
            var nodes=new ArrayList<com.fasterxml.jackson.databind.node.ObjectNode>();
            for(JsonNode source:document.path("sources")){
                String date=source.path("date").asText("");
                if(!datePattern.matcher(date).matches()) continue;
                String name=source.path("name").asText("来源");
                String title=source.path("title").asText("").strip();
                if(title.isEmpty()) title=name+" 报道";
                if(title.length()>240) title=title.substring(0,240);
                nodes.add(store.mapper.createObjectNode()
                    .put("date",date).put("precision","日").put("title",title)
                    .put("body","来源："+name).put("url",source.path("url").asText("")));
            }
            if(nodes.size()<2) continue;
            nodes.sort(Comparator.comparing(n->n.path("date").asText("")));
            var timeline=store.mapper.createArrayNode();
            for(var node:nodes) timeline.add(node);
            ((ObjectNode)document).set("timeline",timeline);
            store.db.update("update incident set document=? where id=? and json_length(document,'$.timeline')=0",
                document.toString(),row.get("id"));
        }
    }

    private Map<Integer,JsonNode> readTranslations()throws Exception {
        var translations=new HashMap<Integer,JsonNode>();
        try(var input=new ClassPathResource("seed-event-translations.json").getInputStream()){
            JsonNode root=store.mapper.readTree(input);
            root.fields().forEachRemaining(entry->{
                int seed=Integer.parseInt(entry.getKey());
                JsonNode translation=entry.getValue();
                if(translation.path("titleZh").asText().isBlank()
                    || translation.path("summaryZh").asText().isBlank())
                    throw new IllegalStateException("事件中文标题或摘要缺失："+seed);
                translations.put(seed,translation);
            });
        }
        return translations;
    }

    void applyTranslations()throws Exception {
        Map<Integer,JsonNode> translations=readTranslations();
        for(var entry:translations.entrySet()){
            var rows=store.db.queryForList(
                "select id,document,revision,row_version from incident where seed_id=?",entry.getKey());
            if(rows.isEmpty()) continue;
            var row=rows.getFirst();
            var document=store.json(row.get("document"));
            if(!document.path("titleZh").asText().isBlank()
                && !document.path("summaryZh").asText().isBlank()) continue;
            JsonNode translation=entry.getValue();
            if(document.path("titleZh").asText().isBlank())
                document.put("titleZh",translation.path("titleZh").asText());
            if(document.path("summaryZh").asText().isBlank())
                document.put("summaryZh",translation.path("summaryZh").asText());
            int revision=((Number)row.get("revision")).intValue()+1;
            int changed=store.db.update("""
                update incident set document=?,revision=?,row_version=row_version+1,
                    updated_at=greatest(now(),published_at,updated_at)
                where id=? and revision=? and row_version=?
                """,document.toString(),revision,row.get("id"),row.get("revision"),row.get("row_version"));
            if(changed==0) continue;
            store.db.update("""
                insert into revision(event_id,number,snapshot,note,created_at)
                select id,revision,document,'补充中文标题和摘要',updated_at from incident where id=?
                """,row.get("id"));
        }
    }

    private void attachTagIds(JsonNode event,Map<String,Long> tagIds){
        for(JsonNode tag:event.required("tags")){
            long id=ensureTag(tag.required("name").asText(),tag.required("kind").asText(),tagIds);
            ((ObjectNode)tag).put("id",id);
        }
    }

    private long ensureTag(String name,String kind,Map<String,Long> ids){
        return ids.computeIfAbsent(name,key->{
            store.db.update("insert into tag(name,kind) values(?,?) on duplicate key update name=name",key,kind);
            return store.count("select id from tag where name=?",key);
        });
    }

    private JsonNode readJson(String filename)throws Exception {
        try(var input=new ClassPathResource(filename).getInputStream()){
            return store.mapper.readTree(input);
        }
    }
}
