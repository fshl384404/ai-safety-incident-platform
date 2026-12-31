package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;
import static edu.course.aisafety.platform.Sessions.currentUid;

import static edu.course.aisafety.platform.ContributionSql.*;

/** 统一处理 contribution 表的三种记录。公开查询需复用 VISIBLE，防止只过滤评论本身而遗漏父记录状态。 */
@RestController
@RequestMapping("/api")
class Contributions {
    private final Store store;
    private final JdbcTemplate db;

    Contributions(Store store) {
        this.store = store;
        this.db = store.db;
    }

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
            // 评论接口约定正数指向事件，负数指向帖子，取绝对值后才是表中的主键。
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
            // 按编号倒序定位评论。计数包含目标本身，减一后再整除，页尾的评论才不会落到下一页。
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
            // FOR SHARE 将父记录的可见性校验与评论插入放在同一事务中，避免校验后父记录被隐藏或删除。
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
            // 合并单值 eventId 和数组 eventIds。TreeSet 去重后按主键升序加锁，避免不同提交顺序造成锁顺序不一致。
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
        // 在同一次锁定读中校验作者、可见性和内容类型。后续 UPDATE 仅按 id 定位，依赖此处的校验。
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

}
