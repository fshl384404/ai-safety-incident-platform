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
    Contributions(Store store){this.store=store;db=store.db;}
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
                @RequestParam(defaultValue="false") boolean today){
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
            // 让帖子自身标题或正文命中的结果优先，关联事件命中的结果随后展示。
            sql += " order by "
                + "(locate(lower(?),lower(concat(coalesce(c.title,''),' ',coalesce(c.body,''))))>0) desc,"
                + (sort.equals("hot") ? "comments desc," : "") + "c.id desc";
            args.add(term);
            order="";
        }
        return store.list(sql+order,args,page,size);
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
        long id=store.insert("insert into contribution(author,kind,event_id,post_id,title,body,url) values(?,?,?,?,?,?,?)",
            uid(),kind,event,post,text(d,"title",250,!comment),text(d,"body",comment?3000:10000,true),url(d,false));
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
        if(data.path("delete").asBoolean()) db.update("update contribution set visibility='DELETED' where id=?",id);
        else {
            if(kind.equals("POST") && data.has("eventId"))
                db.update("update contribution set event_id=? where id=?",linkedEvent(data),id);
            db.update("update contribution set title=?,body=? where id=?",text(data,"title",250,kind.equals("POST")),
            text(data,"body",kind.equals("POST")?10000:3000,true),id);
        }
    }
    @PostMapping("/contributions/{id}/flag")
    void flag(@PathVariable long id,@RequestBody JsonNode data){
        db.queryForObject("select id from contribution c where c.id=? and "+VISIBLE,Long.class,id);
        store.insert("insert into complaint(target,user_id,reason) values(?,?,?)",id,uid(),text(data,"reason",500,true));
    }
    @PostMapping("/admin/reports/{id}")
    @Transactional
    void resolve(@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",500,true);
        db.queryForObject("select id from contribution where kind='REPORT' and id=? and visibility<>'DELETED' for update",Long.class,id);
        db.update("delete from report_event where report_id=?",id);
        for(var item:data.path("events")){
            long event=item.asLong();
            db.queryForObject("select id from incident where id=? and status='PUBLISHED' for share",Long.class,event);
            db.update("insert into report_event values(?,?)",id,event);
        }
        db.update("update contribution set state='已处理',answer=? where id=?",reason,id);
        store.audit(uid(),"处理报告",id,reason);
    }

    @GetMapping("/admin/manage/{area}")
    Object list(@PathVariable String area,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="") String q){
        var args=new ArrayList<Object>();
        String sql=switch(area){
            case "tags" -> "select * from tag order by id desc";
            case "audit" -> "select a.*,u.username from audit a join app_user u on u.id=a.actor order by a.id desc";
            case "users" -> {args.add(q);args.add(q);yield "select id,username,nickname,enabled,role from app_user where locate(?,username)>0 or locate(?,nickname)>0 order by id desc";}
            case "reports" -> FIELDS+" where kind='REPORT' order by (state='待审核') desc,c.id desc";
            case "content" -> FIELDS+" where kind<>'REPORT' order by c.id desc";
            case "flags" -> "select f.id,f.reason,f.target,f.result,c.body,c.visibility from complaint f join contribution c on c.id=f.target order by (result is null) desc,f.id desc";
            default -> throw new IllegalArgumentException();
        };
        return store.list(sql,args,page,20);
    }
    @GetMapping("/admin/stats")
    Object stats(){
        return db.queryForMap("""
          select (select count(*) from app_user) users,(select count(*) from contribution where kind='REPORT' and state='待审核' and visibility='VISIBLE') pending,
          (select count(*) from complaint where result is null) flags,(select count(*) from incident where status='DRAFT') drafts
          """);
    }
    @PostMapping("/admin/manage/{area}/{id}")
    @Transactional
    void moderate(@PathVariable String area,@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",500,!area.equals("tags"));
        String action;
        switch(area){
            case "users" -> {
                boolean enabled=data.path("enabled").asBoolean();
                check(db.update("update app_user set enabled=?,generation=generation+1 where id=? and role='USER'",enabled,id)==1,"无法更改管理员");
                action=enabled?"启用用户":"停用用户";
            }
            case "content" -> {
                String state=text(data,"visibility",12,true);
                check(Set.of("VISIBLE","HIDDEN","DELETED").contains(state),"无效状态");
                check(db.update("update contribution set visibility=? where id=? and visibility<>'DELETED'",state,id)==1,"记录不存在或已删除");
                action="内容状态 "+state;
            }
            case "flags" -> {
                conflict(db.update("update complaint set result=? where id=? and result is null",reason,id)==1);
                action="处理举报";
            }
            case "tags" -> {
                if(data.path("delete").asBoolean()){
                    check(db.update("delete from tag where id=?",id)==1,"标签不存在");
                    action="删除标签";
                }else{
                    String name=text(data,"name",80,true),kind=text(data,"kind",35,true);
                    if(id==0) id=store.insert("insert into tag(name,kind) values(?,?)",name,kind);
                    else check(db.update("update tag set name=?,kind=?,active=? where id=?",name,kind,data.path("active").asBoolean(true),id)==1,"标签不存在");
                    action="维护标签";reason=kind+" / "+name;
                }
            }
            default -> throw new IllegalArgumentException();
        }
        store.audit(uid(),action,id,reason);
    }
}
