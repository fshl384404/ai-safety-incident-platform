package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.time.LocalDate;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;

@RestController
@RequestMapping("/api")
class PlatformController {
    private final Store store;
    private final JdbcTemplate db;
    private final PlatformCache cache;
    private final RelatedEventService recommendations;

    PlatformController(Store store, PlatformCache cache, RelatedEventService recommendations) {
        this.store = store;
        this.db = store.db;
        this.cache = cache;
        this.recommendations = recommendations;
    }

    @GetMapping("/tags")
    Object facets(){
        return cache.facets();
    }

    /** 由经过权限校验的请求路径决定查询范围。公开路径忽略客户端传入的 status，强制限定为 PUBLISHED。 */
    @GetMapping({"/events","/admin/events"})
    Object events(@RequestParam Map<String,String> filters,@RequestParam(defaultValue="1") int page,
                  @RequestParam(defaultValue="20") int size,jakarta.servlet.http.HttpServletRequest request){
        boolean admin=request.getRequestURI().startsWith("/api/admin/");
        String sql="select id,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title) title,"+
            "coalesce(nullif(json_unquote(document->'$.summaryZh'),''),summary) summary,"+
            "occurred_on occurredOn,published_at publishedAt,updated_at updatedAt,revision,status,"+
            "json_extract(document,'$.tags') tags,json_unquote(document->'$.precision') datePrecision,json_length(document,'$.sources') sourceCount,json_extract(document,'$.sources') sources "+
            "from incident i where 1=1";
        var params=new ArrayList<Object>();
        String status=admin?filters.getOrDefault("status",""):"PUBLISHED";
        if(!status.isBlank()){sql+=" and status=?";params.add(status);}
        String keyword=filters.getOrDefault("keyword",filters.getOrDefault("q","")).strip();
        if(!keyword.isEmpty()){
            sql+=" and (locate(?,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title))>0 or locate(?,coalesce(nullif(json_unquote(document->'$.summaryZh'),''),summary))>0 or locate(?,title)>0 or locate(?,summary)>0 or locate(?,lower(cast(document as char)))>0)";
            params.addAll(List.of(keyword,keyword,keyword,keyword,keyword.toLowerCase(Locale.ROOT)));
        }
        // year 约束 occurred_on，from 和 to 约束 published_at。两组条件允许同时出现。
        if(filters.containsKey("year") && !filters.get("year").isBlank()){
            LocalDate start=LocalDate.of(Integer.parseInt(filters.get("year")),1,1);
            sql+=" and occurred_on>=? and occurred_on<?";
            params.add(start);params.add(start.plusYears(1));
        }
        if(!filters.getOrDefault("type","").isBlank()){
            sql+=" and exists(select 1 from incident_tag tx join tag tt on tt.id=tx.tag_id where tx.event_id=i.id and tt.kind='威胁类型' and tt.name=?)";
            params.add(filters.get("type"));
        }
        if(!filters.getOrDefault("tag","").isBlank()){
            sql+=" and exists(select 1 from incident_tag tx join tag tt on tt.id=tx.tag_id where tx.event_id=i.id and tt.name=?)";
            params.add(filters.get("tag"));
        }
        for(String key:List.of("from","to")){
            if(!filters.getOrDefault(key,"").isEmpty()){
                // 将截止日转换为次日零点之前，包含截止日当天所有时刻。
                LocalDate day=LocalDate.parse(filters.get(key));
                sql+=key.equals("from")?" and published_at>=?":" and published_at<?";
                params.add(key.equals("from")?day:day.plusDays(1));
            }
        }
        for(String key:List.of("threatTagId","tagId")){
            if(!filters.getOrDefault(key,"").isEmpty()){
                sql+=" and exists(select 1 from incident_tag it where it.event_id=i.id and it.tag_id=?)";
                params.add(Long.parseLong(filters.get(key)));
            }
        }
        sql+=" order by ";
        sql+=switch(filters.getOrDefault("sort",admin?"updated":"published")){
            case "occurred" -> "occurred_on desc,";
            case "occurredAsc" -> "occurred_on asc,";
            case "updated" -> "updated_at desc,";
            case "relevance" -> {params.add(keyword); yield "(locate(?,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title))>0) desc,";}
            default -> "";
        };
        // 发布时间相同的记录按唯一编号排序，避免翻页时同一批记录顺序不定。
        var result=store.list(sql+"published_at desc,id desc",params,page,size);
        var items=(List<Map<String,Object>>)result.get("items");
        for(var item:items){
            try{
                item.put("tags",store.mapper.readTree(String.valueOf(item.get("tags"))));
                item.put("sources",store.mapper.readTree(String.valueOf(item.get("sources"))));
            }catch(Exception e){item.put("tags",List.of());item.put("sources",List.of());}
        }
        return result;
    }

    @GetMapping("/events/{id}")
    Object detail(@PathVariable long id){
        var detail=event(id,false);
        detail.put("reports",db.queryForList("select c.id,c.title,c.state,c.created_at createdAt,left(c.body,140) excerpt from report_event r join contribution c on c.id=r.report_id where r.event_id=? and c.kind='REPORT' and c.visibility='VISIBLE' order by c.id desc",id));
        Long viewer=Sessions.currentUid();
        detail.put("favorited",viewer!=null && store.count("select count(*) from favorite where user_id=? and event_id=?",viewer,id)>0);
        detail.put("posts",db.queryForList("select c.id,c.title from contribution c where c.event_id=? and c.kind='POST' and c.visibility='VISIBLE' order by c.id desc limit 6",id));
        detail.put("related",recommendations.related(id));
        return detail;
    }

    @GetMapping("/events/{id}/related")
    Object relatedEndpoint(@PathVariable long id){
        event(id,false);
        return recommendations.related(id);
    }

    @GetMapping("/statistics")
    Object statistics(){
        return cache.statistics();
    }
    // admin 同时控制状态过滤和额外字段投影。公开子资源先调用 event(id,false)，复用主记录的可见性检查。
    Map<String,Object> event(long id,boolean admin){
        var row=db.queryForMap("select id,document,published_at publishedAt,updated_at updatedAt,revision,status,seed_id seedId"+
            (admin?",row_version rowVersion,merged_into mergedInto":"")+" from incident where id=?"+(admin?"":" and status='PUBLISHED'"),id);
        row.put("document",store.json(row.get("document")));
        return row;
    }
    @GetMapping("/admin/events/{id}")
    Object edit(@PathVariable long id){return event(id,true);}
    @GetMapping("/events/{id}/timeline")
    Object timeline(@PathVariable long id){return ((JsonNode)event(id,false).get("document")).get("timeline");}
    @GetMapping("/events/{id}/revisions")
    Object history(@PathVariable long id){
        event(id,false);
        return db.queryForList("select number,note,restored_from restoredFrom,created_at createdAt from revision where event_id=? order by number desc",id);
    }
    @GetMapping("/events/{id}/revisions/{number}")
    Object snapshot(@PathVariable long id,@PathVariable int number){
        return store.json(db.queryForObject("select snapshot from revision r join incident i on i.id=r.event_id where i.id=? and i.status='PUBLISHED' and r.number=?",String.class,id,number));
    }
    @PutMapping("/subscriptions/{id}")
    void subscribe(@PathVariable long id,@RequestBody JsonNode data){
        if(data.path("follow").asBoolean()){
            check(store.count("select count(*) from tag where id=? and active",id)>0,"标签已停用");
            db.update("insert into subscription values(?,?) on duplicate key update user_id=user_id",uid(),id);
        }else db.update("delete from subscription where user_id=? and tag_id=?",uid(),id);
    }
    // 两张表独立生成主键，合并后用 (source, id) 唯一定位。分页必须在 UNION ALL 外层执行。
    @GetMapping("/notices")
    Object notices(@RequestParam(defaultValue="1") int page){
        return store.list("""
            select * from (
              select n.id id,'EVENT' source,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title,
                '' body,n.matched matched,concat('/events/',n.event_id) link,n.event_id eventId,n.seen seen,n.created_at createdAt
              from notice n join incident i on i.id=n.event_id where n.user_id=? and i.status='PUBLISHED'
              union all
              select m.id id,'MSG' source,m.title title,m.body body,
                case m.kind when 'BROADCAST' then '管理员广播' else '处理通知' end matched,m.link link,null eventId,m.seen seen,m.created_at createdAt
              from user_message m where m.user_id=?
            ) merged order by createdAt desc,source desc,id desc
            """,List.of(uid(),uid()),page,20);
    }
    @PostMapping("/notices/{id}")
    void read(@PathVariable long id,@RequestBody(required=false) JsonNode data){
        boolean msg=data!=null && "MSG".equals(data.path("type").asText());
        // 编号 0 表示将当前用户的两类通知全部标为已读。
        if(id==0){
            db.update("update notice set seen=1 where user_id=?",uid());
            db.update("update user_message set seen=1 where user_id=?",uid());
        }else if(msg) db.update("update user_message set seen=1 where user_id=? and id=?",uid(),id);
        else db.update("update notice set seen=1 where user_id=? and id=?",uid(),id);
    }
}
