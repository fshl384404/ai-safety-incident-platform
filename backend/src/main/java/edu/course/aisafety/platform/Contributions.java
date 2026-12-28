package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;
import static edu.course.aisafety.platform.Sessions.currentUid;

@RestController
@RequestMapping("/api")
class Contributions {
    private final Store store;
    private final JdbcTemplate db;
    private final PlatformCache cache;
    private final Messages messages;
    private final AdminOps adminOps;
    Contributions(Store store,PlatformCache cache,Messages messages,AdminOps adminOps){
        this.store=store;db=store.db;this.cache=cache;this.messages=messages;this.adminOps=adminOps;
    }
    private static final String FIELDS="""
        select c.id,c.author,u.nickname,u.avatar,c.kind,c.title,c.body,c.url,c.state,c.answer,c.visibility,
        c.created_at createdAt,case when c.kind='POST' then
          (select i.id from incident i where i.id=c.event_id and i.status='PUBLISHED')
          when c.kind='COMMENT' then c.event_id end eventId,c.post_id postId,
        (select count(*) from contribution x where x.post_id=c.id and x.visibility='VISIBLE') comments
        from contribution c join app_user u on u.id=c.author
        """;
    private static final String VISIBLE="""
        c.visibility='VISIBLE' and (c.kind<>'COMMENT' or c.event_id is null or exists(select 1 from incident i where i.id=c.event_id and i.status='PUBLISHED'))
        and (c.post_id is null or exists(select 1 from contribution p where p.id=c.post_id and p.visibility='VISIBLE'))
        """;
    @GetMapping("/feed")
    Object feed(@RequestParam String kind,@RequestParam(defaultValue="0") long parent,
                @RequestParam(defaultValue="") String sort,@RequestParam(defaultValue="1") int page,
                @RequestParam(defaultValue="") String state,@RequestParam(defaultValue="") String keyword,
                @RequestParam(defaultValue="15") int size,
                @RequestParam(defaultValue="false") boolean mine,
                @RequestParam(defaultValue="false") boolean today,
                @RequestParam(defaultValue="0") long focus){
        String sql=FIELDS+" where "+VISIBLE+" and c.kind=?";
        var args=new ArrayList<Object>();
        args.add(kind);
        if(today) sql+=" and c.created_at>=curdate()";
        if(kind.equals("COMMENT")){
            check(parent!=0,"请指定评论对象");
            sql+=parent>0?" and c.event_id=?":" and c.post_id=?";
            args.add(Math.abs(parent));
        }
        if(kind.equals("REPORT") && !state.isEmpty()){sql+=" and c.state=?";args.add(state);}
        if(mine){
            Long who=currentUid();
            if(who==null) return store.list(sql+" and 1=0",args,page,size);
            sql+=" and c.author=?";args.add(who);
        }
        String term=keyword.strip();
        if(!term.isEmpty()){
            sql+="""
                and (locate(lower(?),lower(coalesce(c.title,'')))>0
                  or locate(lower(?),lower(coalesce(c.body,'')))>0
                  or locate(lower(?),lower(coalesce(c.url,'')))>0
                  or exists(select 1 from incident i where i.status='PUBLISHED'
                    and (i.id=c.event_id or exists(select 1 from report_event re where re.report_id=c.id and re.event_id=i.id))
                    and locate(lower(?),lower(i.title))>0))
                """;
            args.addAll(List.of(term,term,term,term));
        }
        String order;
        if(term.isEmpty()) order=sort.equals("hot")?" order by comments desc,c.id desc":" order by c.id desc";
        else {
            sql += " order by "
                + "(locate(lower(?),lower(concat(coalesce(c.title,''),' ',coalesce(c.body,''))))>0) desc,"
                + (sort.equals("hot") ? "comments desc," : "") + "c.id desc";
            args.add(term);
            order="";
        }
        int targetPage=page;
        if(kind.equals("COMMENT") && focus>0){
            long newer=store.count("select count(*) from contribution c where "+VISIBLE+" and c.kind='COMMENT' and "
                +(parent>0?"c.event_id=?":"c.post_id=?")+" and c.id>=?",Math.abs(parent),focus);
            if(newer>0) targetPage=(int)Math.max(1,(newer-1)/size+1);
        }
        return store.list(sql+order,args,targetPage,size);
    }
    @GetMapping("/feed/{id}")
    @Transactional(readOnly=true)
    Object thread(@PathVariable long id){
        var row=db.queryForMap(FIELDS+" where "+VISIBLE+" and c.id=? and c.kind in ('REPORT','POST')",id);
        row.put("events",db.queryForList("select i.id,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title from report_event r join incident i on i.id=r.event_id where r.report_id=? and i.status='PUBLISHED'",id));
        if("POST".equals(row.get("kind")) && row.get("eventId")!=null)
            row.put("event",db.queryForMap("select id,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title) title,coalesce(nullif(json_unquote(document->'$.summaryZh'),''),summary) summary from incident where id=? and status='PUBLISHED'",row.get("eventId")));
        return row;
    }
    @PostMapping("/contributions")
    @Transactional
    Object create(@RequestBody JsonNode d){
        String kind=text(d,"kind",12,true);
        check(Set.of("COMMENT","POST","REPORT").contains(kind),"类型无效");
        Long event=null,post=null;
        boolean comment=kind.equals("COMMENT");
        if(comment){
            long parent=d.path("parent").asLong();
            if(parent>0) {
                event=parent;
                db.queryForObject("select id from incident where id=? and status='PUBLISHED' for share",Long.class,event);
            }else{
                post=-parent;
                db.queryForObject("select id from contribution where id=? and kind='POST' and visibility='VISIBLE' for share",Long.class,post);
            }
        }else if(kind.equals("POST")){ event=linkedEvent(d); }
        long author=uid();
        long id=store.insert("insert into contribution(author,kind,event_id,post_id,title,body,url) values(?,?,?,?,?,?,?)",
            author,kind,event,post,text(d,"title",250,!comment),text(d,"body",comment?3000:10000,true),url(d,false));
        if(kind.equals("REPORT")){
            Set<Long> eventIds=new TreeSet<>();
            for(var n:d.path("eventIds")) if(n.isIntegralNumber()) eventIds.add(n.asLong());
            if(d.hasNonNull("eventId") && d.path("eventId").isIntegralNumber()) eventIds.add(d.path("eventId").asLong());
            check(eventIds.size()<=20,"最多关联 20 条事件");
            for(long eid:eventIds){
                db.queryForObject("select id from incident where id=? and status='PUBLISHED' for share",Long.class,eid);
                db.update("insert ignore into report_event(report_id,event_id) values(?,?)",id,eid);
            }
        }
        return Map.of("id",id);
    }
    private Long linkedEvent(JsonNode data){
        if(!data.hasNonNull("eventId")) return null;
        var id=data.path("eventId");
        check(id.isIntegralNumber() && id.canConvertToLong() && id.asLong()>0,"事件编号无效");
        return db.queryForObject("select id from incident where id=? and status='PUBLISHED' for share",Long.class,id.asLong());
    }

    @PatchMapping("/contributions/{id}")
    @Transactional
    void modify(@PathVariable long id,@RequestBody JsonNode data){
        String kind=db.queryForObject("select kind from contribution where id=? and author=? and visibility='VISIBLE' and kind<>'REPORT' for update",String.class,id,uid());
        if(data.path("delete").asBoolean()){
            // 作者本人删除走标记删除；若已有举报记录，物理删除由管理员端完成。
            db.update("update contribution set visibility='DELETED' where id=?",id);
        } else {
            if(kind.equals("POST") && data.has("eventId"))
                db.update("update contribution set event_id=? where id=?",linkedEvent(data),id);
            db.update("update contribution set title=?,body=? where id=?",text(data,"title",250,kind.equals("POST")),
            text(data,"body",kind.equals("POST")?10000:3000,true),id);
        }
    }
    @PostMapping("/contributions/{id}/flag")
    void flag(@PathVariable long id,@RequestBody JsonNode data){
        db.queryForObject("select id from contribution c where c.id=? and "+VISIBLE,Long.class,id);
        check(store.count("select count(*) from complaint where target=? and user_id=? and result is null",id,uid())==0,
            "你已举报过该内容，管理员正在处理，请勿重复举报");
        store.insert("insert into complaint(target,user_id,reason) values(?,?,?)",id,uid(),text(data,"reason",500,true));
    }

    /** 管理员处理报告：回复说明必填，关联事件可选；处理后自动给报告作者发系统通知。 */
    @PostMapping("/admin/reports/{id}")
    @Transactional
    void resolve(@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",500,true);
        var rows=db.queryForList("select author,title from contribution where kind='REPORT' and id=? and visibility<>'DELETED' for update",id);
        check(!rows.isEmpty(),"报告不存在");
        long author=((Number)rows.get(0).get("author")).longValue();
        String title=String.valueOf(rows.get(0).get("title"));
        check(data.path("events").size()<=20,"最多关联 20 条事件");
        db.update("delete from report_event where report_id=?",id);
        for(var item:data.path("events")){
            long event=item.asLong();
            db.queryForObject("select id from incident where id=? and status='PUBLISHED' for share",Long.class,event);
            db.update("insert into report_event values(?,?)",id,event);
        }
        String state=data.path("state").asText("已处理");
        check(Set.of("已处理","待审核").contains(state),"报告状态无效");
        db.update("update contribution set state=?,answer=? where id=?",state,reason,id);
        store.audit(uid(),"处理报告",id,reason);
        messages.send(author,"SYSTEM","你的报告《"+title+"》" + (state.equals("已处理")?"已收到管理员回复":"处理状态已更新"),
            reason,"/reports/"+id);
    }

    /** 指定内容当前收到的举报（供详情页/评论区管理员处理条展示）。 */
    @GetMapping("/admin/complaints")
    Object complaintsOf(@RequestParam long target){
        return db.queryForList("""
            select f.id,f.target,f.reason,f.result,f.user_id userId,u.nickname reporter,f.created_at createdAt
            from complaint f join app_user u on u.id=f.user_id where f.target=? order by (f.result is null) desc,f.id desc
            """,target);
    }

    @GetMapping("/admin/manage/{area}")
    Object list(@PathVariable String area,@RequestParam(defaultValue="1") int page,
                @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status){
        var args=new ArrayList<Object>();
        String sql;
        switch(area){
            case "tags" -> {
                sql="select * from tag where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(name))>0 or id=?)";args.add(q.trim());args.add(parseLongOrZero(q));}
                sql+=" order by id desc";
            }
            case "audit" -> {
                sql="select a.*,u.username from audit a join app_user u on u.id=a.actor where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(a.action))>0 or locate(lower(?),lower(coalesce(a.note,'')))>0 or locate(lower(?),lower(u.username))>0 or a.target=?)";args.add(q.trim());args.add(q.trim());args.add(q.trim());args.add(parseLongOrZero(q));}
                sql+=" order by a.id desc";
            }
            case "users" -> {
                sql="select id,username,nickname,enabled,role from app_user where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(username))>0 or locate(lower(?),lower(nickname))>0 or id=?)";args.add(q.trim());args.add(q.trim());args.add(parseLongOrZero(q));}
                sql+=" order by id desc";
            }
            case "reports" -> {
                sql=FIELDS+" where kind='REPORT'";
                if(!status.isBlank()){sql+=" and state=?";args.add(status);}
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(c.title))>0 or locate(lower(?),lower(c.body))>0 or c.id=?)";args.add(q.trim());args.add(q.trim());args.add(parseLongOrZero(q));}
                sql+=" order by (state='待审核') desc,c.id desc";
            }
            case "content" -> {
                sql=FIELDS+" where kind<>'REPORT'";
                if(!status.isBlank()){sql+=" and visibility=?";args.add(status);}
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(c.title))>0 or locate(lower(?),lower(c.body))>0 or c.id=?)";args.add(q.trim());args.add(q.trim());args.add(parseLongOrZero(q));}
                sql+=" order by c.id desc";
            }
            case "flags" -> {
                sql="""
                    select f.id,f.reason,f.target,f.result,f.created_at createdAt,ru.nickname reporter,
                    c.kind,c.title,c.body,c.url,c.state,c.visibility,c.post_id postId,c.event_id eventId,
                    (select u2.nickname from app_user u2 where u2.id=c.author) cauthor,
                    (select count(*) from complaint x where x.target=f.target and x.result is null) pendingCount
                    from complaint f join app_user ru on ru.id=f.user_id join contribution c on c.id=f.target
                    """;
                StringBuilder where=new StringBuilder();
                if(status.isEmpty()) where.append("f.result is null");
                else if(!status.equals("all")) where.append(status.equals("done")?"f.result is not null":"1=1");
                else where.append("1=1");
                if(!q.isBlank()){
                    if(where.length()>0) where.append(" and ");
                    where.append("(locate(lower(?),lower(c.body))>0 or locate(lower(?),lower(coalesce(c.title,'')))>0 or locate(lower(?),lower(f.reason))>0 or f.target=? or f.id=?)");
                    args.add(q.trim());args.add(q.trim());args.add(q.trim());args.add(parseLongOrZero(q));args.add(parseLongOrZero(q));
                }
                if(where.length()>0) sql+=" where "+where;
                sql+=" order by (f.result is null) desc,f.id desc";
            }
            default -> throw new IllegalArgumentException();
        }
        var result=store.list(sql,args,page,20);
        if(area.equals("audit")) enrichAudit(result);
        return result;
    }

    @SuppressWarnings("unchecked")
    private void enrichAudit(Map<String,Object> result){
        List<Map<String,Object>> items=(List<Map<String,Object>>)result.get("items");
        Map<String,List<Long>> byArea=new LinkedHashMap<>();
        for(var row:items){
            String action=String.valueOf(row.get("action"));
            long target=((Number)row.get("target")).longValue();
            String area;
            if(action.contains("广播")) area="broadcast";
            else if(action.contains("标签")) area="tags";
            else if(action.contains("用户")) area="users";
            else if(action.contains("举报")) area="flags";
            else if(action.contains("报告")) area="reports";
            else if(action.contains("事件") || action.contains("草稿") || action.contains("版本") || action.contains("归档")) area="events";
            else area="content";
            row.put("area",area);
            row.put("refId",target);
            byArea.computeIfAbsent(area,k->new ArrayList<>()).add(target);
        }
        Map<Long,String> stateMap=new HashMap<>();
        Map<String,Set<Long>> existing=new HashMap<>();
        for(var entry:byArea.entrySet()){
            String area=entry.getKey();
            Set<Long> found=new HashSet<>();
            for(List<Long> chunk:batchChunks(entry.getValue())){
                String ph=String.join(",",Collections.nCopies(chunk.size(),"?"));
                String sql=switch(area){
                    case "content" -> "select id,visibility val from contribution where id in ("+ph+")";
                    case "events" -> "select id,status val from incident where id in ("+ph+")";
                    case "reports" -> "select id,visibility val from contribution where kind='REPORT' and id in ("+ph+")";
                    case "users" -> "select id,cast(enabled as char) val from app_user where id in ("+ph+")";
                    case "tags" -> "select id,cast(active as char) val from tag where id in ("+ph+")";
                    case "flags" -> "select id,case when result is null then '0' else '1' end val from complaint where id in ("+ph+")";
                    default -> null;
                };
                if(sql==null){found.addAll(chunk);continue;}
                for(var r:db.queryForList(sql,chunk.toArray())){
                    long id=((Number)r.get("id")).longValue();
                    found.add(id);
                    stateMap.put(id,String.valueOf(r.get("val")));
                }
            }
            existing.put(area,found);
        }
        for(var row:items){
            String area=String.valueOf(row.get("area"));
            long ref=((Number)row.get("refId")).longValue();
            boolean exists=area.equals("broadcast") || existing.getOrDefault(area,Set.of()).contains(ref);
            row.put("refExists",exists);
            if(area.equals("content") || area.equals("events") || area.equals("reports")) row.put("refState",stateMap.get(ref));
        }
    }
    private static List<List<Long>> batchChunks(List<Long> list){
        List<List<Long>> out=new ArrayList<>();
        for(int i=0;i<list.size();i+=500) out.add(list.subList(i,Math.min(list.size(),i+500)));
        return out;
    }

    private static long parseLongOrZero(String s){
        try{return Long.parseLong(s.trim());}catch(Exception e){return -1;}
    }

    @GetMapping("/admin/stats")
    Object stats(){
        return db.queryForMap("""
          select (select count(*) from app_user) users,(select count(*) from contribution where kind='REPORT' and state='待审核' and visibility='VISIBLE') pending,
          (select count(*) from complaint where result is null) flags,(select count(*) from incident where status='DRAFT') drafts
          """);
    }

    /** 管理员广播通知：发送给所有启用中的普通用户，并写入审计日志。 */
    @PostMapping("/admin/broadcast")
    @Transactional
    Object broadcast(@RequestBody JsonNode data){
        String title=text(data,"title",200,true),body=text(data,"body",5000,true);
        int sent=messages.broadcast(title,body);
        return Map.of("sent",sent);
    }
    @GetMapping("/admin/broadcasts")
    Object broadcasts(){
        return db.queryForList("""
            select min(id) id,title,body,max(created_at) createdAt,count(*) recipients
            from user_message where kind='BROADCAST' group by title,body order by max(id) desc limit 30
            """);
    }

    @PostMapping("/admin/manage/{area}/{id}")
    @Transactional
    void moderate(@PathVariable String area,@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",500,false);
        if(reason.isBlank() && !area.equals("tags")) reason="管理员处理";
        long actor=uid();
        switch(area){
            case "users" -> {
                if(data.path("delete").asBoolean()){
                    adminOps.deleteUser(id,reason);
                    return;
                }
                boolean enabled=data.path("enabled").asBoolean();
                check(db.update("update app_user set enabled=?,generation=generation+1 where id=? and role='USER'",enabled,id)==1,"无法更改管理员");
                Sessions.clearUserCache();
                store.audit(actor,enabled?"启用用户":"停用用户",id,reason);
                return;
            }
            case "content" -> {
                String state=text(data,"visibility",12,true);
                check(Set.of("VISIBLE","HIDDEN","DELETED").contains(state),"无效状态");
                if(state.equals("DELETED") || data.path("delete").asBoolean()){
                    adminOps.deleteContent(id,true,reason,actor);
                    store.audit(actor,"删除内容",id,reason);
                    return;
                }
                var rows=db.queryForList("select author,kind,title,body from contribution where id=?",id);
                check(!rows.isEmpty() && !state.equals("DELETED"),"记录不存在");
                check(db.update("update contribution set visibility=? where id=? and visibility<>'DELETED'",state,id)==1,"记录不存在或已删除");
                var row=rows.get(0);
                long author=((Number)row.get("author")).longValue();
                String kindLabel=AdminOps.kindLabel(row.get("kind"));
                String title=AdminOps.excerptTitle(row.get("title"),row.get("body"));
                if(state.equals("HIDDEN")){
                    db.update("update complaint set result=? where target=? and result is null","已隐藏内容："+reason,id);
                    AdminOps.unlinkContentLinks(db,String.valueOf(row.get("kind")),id);
                    messages.send(author,"SYSTEM","你的"+kindLabel+"已被管理员隐藏","原内容："+title+"\n处理原因："+reason,null);
                }else{
                    messages.send(author,"SYSTEM","你的"+kindLabel+"已恢复展示","原内容："+title+"\n说明："+reason,null);
                }
                store.audit(actor,state.equals("HIDDEN")?"隐藏内容":"恢复内容",id,reason);
                return;
            }
            case "flags" -> {
                String mode=data.path("action").asText("dismiss");
                var frows=db.queryForList("select target from complaint where id=?",id);
                check(!frows.isEmpty(),"举报单不存在");
                long target=((Number)frows.get(0).get("target")).longValue();
                switch(mode){
                    case "hide" -> {
                        var crows=db.queryForList("select author,kind,title,body from contribution where id=?",target);
                        check(!crows.isEmpty(),"被举报内容不存在");
                        db.update("update contribution set visibility='HIDDEN' where id=? and visibility<>'DELETED'",target);
                        db.update("update complaint set result=? where target=? and result is null","已隐藏内容："+reason,target);
                        var cr=crows.get(0);
                        AdminOps.unlinkContentLinks(db,String.valueOf(cr.get("kind")),target);
                        long author=((Number)cr.get("author")).longValue();
                        messages.send(author,"SYSTEM","你的"+AdminOps.kindLabel(cr.get("kind"))+"因举报被管理员隐藏",
                            "原内容："+AdminOps.excerptTitle(cr.get("title"),cr.get("body"))+"\n处理原因："+reason,null);
                        store.audit(actor,"处理举报（隐藏并办结）",id,"内容 #"+target+" / "+reason);
                        return;
                    }
                    case "delete" -> {
                        long closed=adminOps.deleteContent(target,true,reason,actor);
                        store.audit(actor,"处理举报（删除内容并办结）",id,"内容 #"+target+"，清理未办结举报 "+closed+" 条 / "+reason);
                        return;
                    }
                    case "dismiss" -> {
                        conflict(db.update("update complaint set result=? where id=? and result is null","驳回举报："+reason,id)==1);
                        store.audit(actor,"驳回举报（保留内容）",id,reason);
                        return;
                    }
                    case "remove" -> {
                        check(db.update("delete from complaint where id=?",id)==1,"举报单不存在");
                        store.audit(actor,"删除举报记录",id,"内容 #"+target+" / "+reason);
                        return;
                    }
                    default -> throw new IllegalArgumentException("无效处理动作");
                }
            }
            case "tags" -> {
                if(data.path("delete").asBoolean()){
                    long used=store.count("select (select count(*) from incident_tag where tag_id=?) + (select count(*) from subscription where tag_id=?)",id,id);
                    if(used>0){
                        check(db.update("update tag set active=false where id=?",id)==1,"标签不存在");
                        store.audit(actor,"停用标签（存在关联，转停用）",id,"因存在 "+used+" 处事件或订阅关联改为停用");
                    }else{
                        check(db.update("delete from tag where id=?",id)==1,"标签不存在");
                        store.audit(actor,"删除标签",id,reason);
                    }
                }else{
                    String name=text(data,"name",80,true),kind=text(data,"kind",35,true);
                    if(id==0) id=store.insert("insert into tag(name,kind) values(?,?)",name,kind);
                    else check(db.update("update tag set name=?,kind=?,active=? where id=?",name,kind,data.path("active").asBoolean(true),id)==1,"标签不存在");
                    store.audit(actor,"维护标签",id,kind+" / "+name);
                }
                cache.evictPublished();
            }
            default -> throw new IllegalArgumentException();
        }
    }
}
