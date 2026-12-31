package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;

/** 发布相关写操作共用事务，避免 incident、incident_tag、revision 和 notice 只写入一部分。 */
@RestController
@RequestMapping("/api/admin/events")
@Transactional
class Publication {
    private final Store store;
    private final JdbcTemplate db;
    private final PlatformCache cache;
    private final AdminOps adminOps;
    Publication(Store store,PlatformCache cache,AdminOps adminOps){this.store=store;db=store.db;this.cache=cache;this.adminOps=adminOps;}

    static String date(JsonNode node,String field,boolean required){
        String v=text(node,field,10,required);
        if(!v.isEmpty()) LocalDate.parse(v);
        return v;
    }
    static String precision(JsonNode data){
        String value=data.path("precision").asText("日");
        check(Set.of("日","月","年","估计").contains(value),"时间精度无效");
        return value;
    }
    /**
     * 将编辑表单、历史快照和种子数据转换成相同的存储格式，供写入和差异比较共用。
     * @param publishing 首次发布、公开修订和恢复版本时均为 true，草稿保存时为 false
     */
    ObjectNode normalize(JsonNode data,boolean publishing){
        ObjectNode doc=store.mapper.createObjectNode();
        doc.put("title",text(data,"title",300,true));
        doc.put("summary",text(data,"summary",5000,publishing));
        doc.put("titleZh",text(data,"titleZh",300,false));
        doc.put("summaryZh",text(data,"summaryZh",5000,false));
        JsonNode original=data.path("original");
        if(original.isObject()) {
            var source=doc.putObject("original");
            source.put("title",text(original,"title",1000,false));
            source.put("description",text(original,"description",20000,false));
        } else if(data.hasNonNull("originalTitle") && data.hasNonNull("originalDescription")) {
            doc.set("original",store.mapper.valueToTree(Map.of("title",text(data,"originalTitle",1000,false),
                "description",text(data,"originalDescription",20000,false))));
        }
        doc.put("occurredOn",date(data,"occurredOn",publishing));
        doc.put("discoveredOn",date(data,"discoveredOn",false));
        doc.put("precision",precision(data));
        var sources=doc.putArray("sources");
        check(data.path("sources").size()<=100,"来源数量过多");
        for(var s:data.path("sources")){
            sources.addObject().put("name",text(s,"name",150,true)).put("url",url(s,true))
                .put("title",text(s,"title",1000,false)).put("date",date(s,"date",false));
        }
        var timeline=doc.putArray("timeline");
        var nodes=new ArrayList<JsonNode>();
        data.path("timeline").forEach(nodes::add);
        check(nodes.size()<=100,"节点过多");
        nodes.sort(Comparator.comparing(n->n.path("date").asText()));
        for(var n:nodes) timeline.addObject().put("date",date(n,"date",true)).put("precision",precision(n))
            .put("title",text(n,"title",250,true)).put("body",text(n,"body",2000,false)).put("url",url(n,false));
        var tags=doc.putArray("tags");
        // 表单传标签编号，历史快照保存完整标签对象。统一按编号去重、排序，便于比较两次提交。
        var ids=new TreeSet<Long>();
        for(var tag:data.path("tags")) ids.add(tag.path("id").asLong(tag.asLong()));
        check(ids.size()<=32,"最多选择 32 个标签");
        boolean hasThreat=false;
        if(!ids.isEmpty()){
            // 批量查询标签替代逐个查询，避免最多 32 次往返；仍按原 TreeSet 顺序写入 JSON。
            String placeholders=String.join(",",Collections.nCopies(ids.size(),"?"));
            var rows=db.queryForList("select id,kind,name from tag where id in ("+placeholders+") and active for share",ids.toArray());
            var byId=new HashMap<Long,Map<String,Object>>();
            for(var r:rows) byId.put(((Number)r.get("id")).longValue(),r);
            for(long id:ids){
                var tag=byId.get(id);
                check(tag!=null,"标签已停用或不存在，请重新选择");
                tags.add(store.mapper.valueToTree(tag));
                if("威胁类型".equals(tag.get("kind"))) hasThreat=true;
            }
        }
        check(!publishing || (hasThreat && !sources.isEmpty()),"发布需要威胁类型和至少一个来源");
        return store.json(doc.toString());
    }
    // 快照保留当时的标签名称，关联表只反映当前选择，供筛选和订阅匹配使用。
    void links(long id,JsonNode doc){
        db.update("delete from incident_tag where event_id=?",id);
        for(var t:doc.path("tags")) db.update("insert into incident_tag values(?,?)",id,t.get("id").asLong());
    }
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Object create(@RequestBody JsonNode data){
        var d=normalize(data.path("document"),false);
        long id=store.insert("insert into incident(title,summary,occurred_on,document) values(?,?,nullif(?,''),?)",d.get("title").asText(),d.get("summary").asText(),d.get("occurredOn").asText(),d.toString());
        links(id,d);
        store.audit(uid(),"新建草稿",id,"");
        return Map.of("id",id,"rowVersion",0);
    }
    /**
     * FOR UPDATE 只能串行化事务内的写入，无法识别在事务开始前就已过期的编辑副本。
     * 取锁后必须用最新的 row_version 校验请求。后续写入须与本次加锁处于同一事务。
     */
    private Map<String,Object> lock(long id,JsonNode data){
        var row=db.queryForMap("select * from incident where id=? for update",id);
        conflict(data.path("rowVersion").asInt(-1)==(int)row.get("row_version"));
        return row;
    }
    @PatchMapping("/{id}")
    public Object save(@PathVariable long id,@RequestBody JsonNode data){
        var row=lock(id,data);
        check(Set.of("PUBLISHED","DRAFT").contains(row.get("status")),"请恢复后编辑");
        return write(id,row,data.path("document"),data,null,false);
    }
    @PostMapping("/{id}/publish")
    public Object publish(@PathVariable long id,@RequestBody JsonNode data){
        var row=lock(id,data);
        check("DRAFT".equals(row.get("status")),"仅草稿可首次发布");
        return write(id,row,store.json(row.get("document")),data,null,true);
    }
    @PostMapping("/{id}/revisions/{number}/restore")
    public Object restore(@PathVariable long id,@PathVariable int number,@RequestBody JsonNode data){
        var row=lock(id,data);
        check("PUBLISHED".equals(row.get("status")),"仅已发布事件可恢复版本");
        // 旧快照作为 write 的输入，原版本号写入 restored_from。不能直接回退 revision，否则会与已有快照冲突。
        var old=store.json(db.queryForObject("select snapshot from revision where event_id=? and number=?",String.class,id,number));
        return write(id,row,old,data,number,false);
    }
    /**
     * 首次发布、编辑和版本恢复共用写入路径。调用方须先锁定目标记录并传入锁定后的行数据。
     * @param restored 恢复来源的修订号，普通保存和首次发布传 null
     * @param first 仅草稿首次转为已发布时为 true，此时才设置 published_at
     */
    private Object write(long id,Map<String,Object> row,JsonNode doc,JsonNode data,Integer restored,boolean first){
        boolean visible=first || "PUBLISHED".equals(row.get("status"));
        var d=normalize(doc,visible);
        if(restored!=null) check(d.path("tags").equals(doc.path("tags")),"标签名称或分类已变化，无法原样恢复");
        String note=first?"首次发布":text(data,"changeNote",500,visible);
        if(visible && !first) check(!d.equals(store.json(row.get("document"))),"公开内容没有变化");
        // row_version 用于并发校验，每次写入都递增。revision 必须与快照编号一致，保存草稿时保持不变。
        int rev=(int)row.get("revision")+(visible?1:0);
        db.update("""
            update incident set title=?,summary=?,occurred_on=nullif(?,''),document=?,status=?,revision=?,
            row_version=row_version+1,updated_at=greatest(now(),coalesce(published_at,now()),updated_at),
            published_at=if(?,now(),published_at) where id=?
            """,d.get("title").asText(),d.get("summary").asText(),d.get("occurredOn").asText(),d.toString(),
            visible?"PUBLISHED":"DRAFT",rev,first,id);
        links(id,d);
        if(visible) db.update("""
            insert into revision(event_id,number,snapshot,note,restored_from,created_at)
            select id,?,?,?,?,updated_at from incident where id=?
            """,rev,d.toString(),note,restored,id);
        if(visible){
            // 首次发布新增订阅通知；后续每次正式修订也同步给当前命中标签的订阅者：
            // 新匹配的用户插入记录，已通知过的用户复用 (user_id,event_id) 唯一行重置为未读并置顶，不重复建行。
            db.update("""
                insert into notice(user_id,event_id,matched,seen,created_at)
                select s.user_id,it.event_id,group_concat(distinct t.name order by t.id separator '、'),0,now()
                from incident_tag it join subscription s on s.tag_id=it.tag_id join tag t on t.id=s.tag_id
                join app_user u on u.id=s.user_id where it.event_id=? and u.enabled and t.active
                group by s.user_id,it.event_id
                on duplicate key update matched=values(matched),seen=0,created_at=now()
                """,id);
        }
        store.audit(uid(),first?"发布事件":restored!=null?"恢复版本":visible?"修订事件":"保存草稿",id,note);
        if(visible) cache.evictPublished();
        return Map.of("id",id,"revision",rev,"rowVersion",(int)row.get("row_version")+1);
    }
    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",460,true);
        adminOps.deleteEvent(id,reason);
    }
    @PostMapping("/{id}/{action:archive|reopen|merge}")
    public void transition(@PathVariable long id,@PathVariable String action,@RequestBody JsonNode data){
        var row=lock(id,data);
        String reason=text(data,"reason",460,false);
        if(reason.isBlank()) reason="管理员操作";
        boolean reopen=action.equals("reopen");
        check((reopen?"ARCHIVED":"PUBLISHED").equals(row.get("status")),"当前状态不允许该操作");
        Long target=null;
        if(action.equals("merge")){
            target=data.path("target").asLong();
            check(target!=id && target>0,"请选择另一条已发布的事件");
            var dest=db.queryForMap("select * from incident where id=? and status='PUBLISHED' for update",target);
            var merged=store.json(dest.get("document"));
            // 来源按 URL 去重。即使无新增来源、跳过目标事件的 write，仍须迁移 report_event 和 contribution。
            var urls=new HashSet<String>();
            for(var s:merged.get("sources")) urls.add(s.get("url").asText());
            for(var s:store.json(row.get("document")).get("sources")){
                if(urls.add(s.get("url").asText())) merged.withArray("sources").add(s);
            }
            if(!merged.equals(store.json(dest.get("document"))))
                write(target,dest,merged,store.mapper.createObjectNode().put("changeNote","合并重复事件 #"+id+" 的来源"),null,false);
            db.update("insert ignore into report_event select report_id,? from report_event where event_id=?",target,id);
            db.update("update contribution set event_id=? where event_id=?",target,id);
            reason="合并至 #"+target+" "+reason;
        }
        db.update("update incident set status=?,merged_into=?,row_version=row_version+1 where id=?",reopen?"PUBLISHED":target==null?"ARCHIVED":"MERGED",target,id);
        cache.evictPublished();
        store.audit(uid(),reopen?"恢复归档":target==null?"归档事件":"合并事件",id,reason);
    }
}

