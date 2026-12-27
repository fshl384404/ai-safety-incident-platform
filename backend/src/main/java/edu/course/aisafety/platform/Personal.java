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
        out.put("unread",store.count("select count(*) from notice n join incident i on i.id=n.event_id where i.status='PUBLISHED' and n.user_id=? and n.seen=0",who));
        out.put("latestNotice",first("select n.id,n.event_id eventId,"+EVENT_TITLE+" title,n.matched,n.created_at createdAt from notice n join incident i on i.id=n.event_id where n.user_id=? and i.status='PUBLISHED' order by n.id desc limit 1",who));

        out.put("reportPending",store.count("select count(*) from contribution where author=? and kind='REPORT' and visibility='VISIBLE' and state='待审核'",who));
        out.put("reportTotal",store.count("select count(*) from contribution where author=? and kind='REPORT' and visibility='VISIBLE'",who));
        out.put("latestReport",first("select id,title,state,created_at createdAt from contribution where author=? and kind='REPORT' and visibility='VISIBLE' order by id desc limit 1",who));

        long posts=store.count("select count(*) from contribution where author=? and kind='POST' and visibility='VISIBLE'",who);
        long comments=store.count("select count(*) from contribution where author=? and kind='COMMENT' and visibility='VISIBLE'",who);
        out.put("postTotal",posts);out.put("commentTotal",comments);out.put("activityTotal",posts+comments);
        out.put("latestActivity",first("select id,kind,title,left(body,90) excerpt,created_at createdAt from contribution where author=? and kind in ('POST','COMMENT') and visibility='VISIBLE' order by id desc limit 1",who));

        out.put("tagCount",store.count("select count(*) from subscription where user_id=?",who));
        out.put("tags",db.queryForList("select t.id,t.name,t.kind from subscription s join tag t on t.id=s.tag_id where s.user_id=? order by t.kind,t.name limit 8",who));

        out.put("favoriteCount",store.count("select count(*) from favorite where user_id=?",who));
        out.put("latestFavorite",first("select f.event_id id,"+EVENT_TITLE+" title,f.created_at savedAt from favorite f join incident i on i.id=f.event_id where f.user_id=? and i.status='PUBLISHED' order by f.created_at desc limit 1",who));

        out.put("historyCount",store.count("select count(*) from view_history where user_id=?",who));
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
        db.update("insert into view_history(user_id,event_id,viewed_at) values(?,?,now()) on duplicate key update viewed_at=now()",uid(),eventId);
    }

    @PostMapping("/history/clear")
    void clearHistory(){ db.update("delete from view_history where user_id=?",uid()); }
}
