package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;

/** 个人中心：工作台总览、我的内容、收藏与浏览记录。 */
@RestController
@RequestMapping("/api/me")
class Personal {
    private final Store store;
    private final JdbcTemplate db;
    Personal(Store store){this.store=store;db=store.db;}

    private static final String EVENT_TITLE="coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title)";

    private Map<String,Object> first(String sql,Object... args){
        var rows=db.queryForList(sql,args);
        return rows.isEmpty()?null:rows.get(0);
    }

    @GetMapping("/overview")
    Object overview(){
        long who=uid();
        var out=new LinkedHashMap<String,Object>();
        // 8 个计数标量子查询合并为 1 次 SQL 往返，替代原先 8 次独立 count 请求。
        var c=db.queryForMap("""
            select
              (select count(*) from notice n join incident i on i.id=n.event_id where i.status='PUBLISHED' and n.user_id=? and n.seen=0)
                + (select count(*) from user_message m where m.user_id=? and m.seen=false) unread,
              (select count(*) from contribution where author=? and kind='REPORT' and visibility='VISIBLE' and state='待审核') reportPending,
              (select count(*) from contribution where author=? and kind='REPORT' and visibility='VISIBLE') reportTotal,
              (select count(*) from contribution where author=? and kind='POST' and visibility='VISIBLE') postTotal,
              (select count(*) from contribution where author=? and kind='COMMENT' and visibility='VISIBLE') commentTotal,
              (select count(*) from subscription where user_id=?) tagCount,
              (select count(*) from favorite where user_id=?) favoriteCount,
              (select count(*) from view_history where user_id=?) historyCount
            """,who,who,who,who,who,who,who,who,who);
        out.put("unread",c.get("unread"));
        out.put("latestNotice",first("""
            select * from (
              select n.id id,'EVENT' source,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title,
                n.matched matched,concat('/events/',n.event_id) link,n.event_id eventId,n.created_at createdAt
              from notice n join incident i on i.id=n.event_id where n.user_id=? and i.status='PUBLISHED'
              union all
              select m.id id,'MSG' source,m.title title,
                case m.kind when 'BROADCAST' then '管理员广播' else '处理通知' end matched,m.link link,null eventId,m.created_at createdAt
              from user_message m where m.user_id=?
            ) latest order by createdAt desc,source desc,id desc limit 1
            """,who,who));
        out.put("reportPending",c.get("reportPending"));out.put("reportTotal",c.get("reportTotal"));
        out.put("latestReport",first("select id,title,state,created_at createdAt from contribution where author=? and kind='REPORT' and visibility='VISIBLE' order by id desc limit 1",who));
        long posts=((Number)c.get("postTotal")).longValue(),comments=((Number)c.get("commentTotal")).longValue();
        out.put("postTotal",c.get("postTotal"));out.put("commentTotal",c.get("commentTotal"));out.put("activityTotal",posts+comments);
        out.put("latestActivity",first("select id,kind,title,left(body,90) excerpt,created_at createdAt from contribution where author=? and kind in ('POST','COMMENT') and visibility='VISIBLE' order by id desc limit 1",who));
        out.put("tagCount",c.get("tagCount"));
        out.put("tags",db.queryForList("select t.id,t.name,t.kind from subscription s join tag t on t.id=s.tag_id where s.user_id=? order by t.kind,t.name limit 8",who));
        out.put("favoriteCount",c.get("favoriteCount"));
        out.put("latestFavorite",first("select f.event_id id,"+EVENT_TITLE+" title,f.created_at savedAt from favorite f join incident i on i.id=f.event_id where f.user_id=? and i.status='PUBLISHED' order by f.created_at desc limit 1",who));
        out.put("historyCount",c.get("historyCount"));
        out.put("latestHistory",first("select h.event_id id,"+EVENT_TITLE+" title,h.viewed_at viewedAt from view_history h join incident i on i.id=h.event_id where h.user_id=? and i.status='PUBLISHED' order by h.viewed_at desc limit 1",who));
        return out;
    }

    @GetMapping("/reports")
    Object reports(@RequestParam(defaultValue="") String state,@RequestParam(defaultValue="1") int page){
        var args=new ArrayList<Object>();args.add(uid());
        String sql=("""
            select c.id,c.title,left(c.body,180) excerpt,c.state,c.answer,c.url,c.created_at createdAt,
              (select group_concat(concat('#',i.id,' ',%s) separator '；') from report_event re join incident i on i.id=re.event_id where re.report_id=c.id and i.status='PUBLISHED') events
            from contribution c where c.author=? and c.kind='REPORT' and c.visibility='VISIBLE'
            """).formatted(EVENT_TITLE);
        if(!state.isEmpty()){sql+=" and c.state=?";args.add(state);}
        sql+=" order by c.id desc";
        return store.list(sql,args,page,10);
    }

    @GetMapping("/posts")
    Object posts(@RequestParam(defaultValue="1") int page){
        return store.list("""
            select c.id,c.title,left(c.body,160) excerpt,c.created_at createdAt,
              (select count(*) from contribution x where x.post_id=c.id and x.visibility='VISIBLE') comments
            from contribution c where c.author=? and c.kind='POST' and c.visibility='VISIBLE' order by c.id desc
            """,List.of(uid()),page,10);
    }

    @GetMapping("/comments")
    Object comments(@RequestParam(defaultValue="1") int page){
        return store.list(("""
            select c.id,left(c.body,160) excerpt,c.created_at createdAt,c.post_id postId,c.event_id eventId,
              p.title postTitle,%s eventTitle
            from contribution c
            left join contribution p on p.id=c.post_id and p.visibility='VISIBLE'
            left join incident i on i.id=c.event_id and i.status='PUBLISHED'
            where c.author=? and c.kind='COMMENT' and c.visibility='VISIBLE'
              and (c.post_id is null or p.id is not null) and (c.event_id is null or i.id is not null)
            order by c.id desc
            """).formatted(EVENT_TITLE),List.of(uid()),page,10);
    }

    @GetMapping("/favorites")
    Object favorites(@RequestParam(defaultValue="1") int page){
        return store.list(("""
            select f.event_id id,%s title,i.occurred_on occurredOn,f.created_at savedAt,
              (select group_concat(distinct t.name order by t.kind separator ' · ') from incident_tag it join tag t on t.id=it.tag_id and t.active where it.event_id=i.id) tags
            from favorite f join incident i on i.id=f.event_id where f.user_id=? and i.status='PUBLISHED' order by f.created_at desc,f.event_id desc
            """).formatted(EVENT_TITLE),List.of(uid()),page,10);
    }

    @PutMapping("/favorites/{eventId}")
    @Transactional
    Object favorite(@PathVariable long eventId,@RequestBody JsonNode data){
        boolean saved=data.path("saved").asBoolean();
        // 复合主键 (user_id, event_id) 保证唯一。重复插入时执行空更新，保留首次收藏的 created_at。
        if(saved){
            check(store.count("select count(*) from incident where id=? and status='PUBLISHED'",eventId)>0,"事件不存在或未发布");
            db.update("insert into favorite(user_id,event_id) values(?,?) on duplicate key update user_id=user_id",uid(),eventId);
        }else db.update("delete from favorite where user_id=? and event_id=?",uid(),eventId);
        return Map.of("saved",saved);
    }

    @GetMapping("/history")
    Object history(@RequestParam(defaultValue="1") int page){
        return store.list(("""
            select h.event_id id,%s title,i.occurred_on occurredOn,h.viewed_at viewedAt
            from view_history h join incident i on i.id=h.event_id where h.user_id=? and i.status='PUBLISHED' order by h.viewed_at desc,h.event_id desc
            """).formatted(EVENT_TITLE),List.of(uid()),page,10);
    }

    @PostMapping("/history")
    void record(@RequestBody JsonNode data){
        long eventId=data.path("eventId").asLong();
        check(store.count("select count(*) from incident where id=? and status='PUBLISHED'",eventId)>0,"事件不存在或未发布");
        // 与收藏使用相同的复合主键，但冲突时刷新 viewed_at，历史列表便可按最近访问时间排序。
        db.update("insert into view_history(user_id,event_id,viewed_at) values(?,?,now()) on duplicate key update viewed_at=now()",uid(),eventId);
    }

    @PostMapping("/history/clear")
    void clearHistory(){ db.update("delete from view_history where user_id=?",uid()); }
}
