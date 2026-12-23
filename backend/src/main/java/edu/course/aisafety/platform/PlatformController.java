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
    PlatformController(Store store){this.store=store;db=store.db;}

    @GetMapping("/tags")
    Object facets(){
        return Map.of("items",db.queryForList("""
            select t.id,t.name,t.kind,t.active,count(i.id) total from tag t
            left join incident_tag it on it.tag_id=t.id
            left join incident i on i.id=it.event_id and i.status='PUBLISHED'
            group by t.id having t.active or total>0 order by total desc,t.id
            """),"years",db.queryForList("select distinct year(occurred_on) y from incident where status='PUBLISHED' and occurred_on is not null order by y desc",Integer.class),
            "total",store.count("select count(*) from incident where status='PUBLISHED'"));
    }

    @GetMapping({"/events","/admin/events"})
    Object events(@RequestParam Map<String,String> filters,@RequestParam(defaultValue="1") int page,
                  @RequestParam(defaultValue="20") int size,jakarta.servlet.http.HttpServletRequest request){
        boolean admin=request.getRequestURI().startsWith("/api/admin/");
        String sql="select id,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title) title,"+
            "coalesce(nullif(json_unquote(document->'$.summaryZh'),''),summary) summary,"+
            "occurred_on occurredOn,published_at publishedAt,updated_at updatedAt,revision,status,"+
            "json_extract(document,'$.tags') tags,json_unquote(document->'$.precision') datePrecision,json_length(document,'$.sources') sourceCount "+
            "from incident i where 1=1";
        var params=new ArrayList<Object>();
        String status=admin?filters.getOrDefault("status",""):"PUBLISHED";
        if(!status.isBlank()){sql+=" and status=?";params.add(status);}
        String keyword=filters.getOrDefault("keyword",filters.getOrDefault("q","")).strip();
        if(!keyword.isEmpty()){
            sql+=" and (locate(?,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title))>0 or locate(?,coalesce(nullif(json_unquote(document->'$.summaryZh'),''),summary))>0 or locate(?,title)>0 or locate(?,summary)>0 or locate(?,lower(cast(document as char)))>0)";
            params.addAll(List.of(keyword,keyword,keyword,keyword,keyword.toLowerCase(Locale.ROOT)));
        }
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
            case "updated" -> "updated_at desc,";
            case "relevance" -> {params.add(keyword); yield "(locate(?,coalesce(nullif(json_unquote(document->'$.titleZh'),''),title))>0) desc,";}
            default -> "";
        };
        var result=store.list(sql+"published_at desc,id desc",params,page,size);
        var items=(List<Map<String,Object>>)result.get("items");
        for(var item:items) item.put("tags",store.json("{\"tags\":"+item.get("tags")+"}").get("tags"));
        return result;
    }

    @GetMapping("/events/{id}")
    Object detail(@PathVariable long id){
        var detail=event(id,false);
        var document=(JsonNode)detail.get("document");
        for(var reading:db.queryForList("select url,source,title,kind,body from event_reading where event_id=?",id)){
            for(JsonNode source:document.path("sources")) if(reading.get("url").equals(source.path("url").asText())) {
                detail.put("reading",reading);
                break;
            }
            if(detail.containsKey("reading")) break;
        }
        detail.put("reports",db.queryForList("select c.id,c.title,c.state,c.created_at createdAt,left(c.body,140) excerpt from report_event r join contribution c on c.id=r.report_id where r.event_id=? and c.kind='REPORT' and c.visibility='VISIBLE' order by c.id desc",id));
        detail.put("posts",db.queryForList("select c.id,c.title from contribution c where c.event_id=? and c.kind='POST' and c.visibility='VISIBLE' order by c.id desc limit 6",id));
        detail.put("related",related(id));
        return detail;
    }

    @GetMapping("/events/{id}/related")
    Object relatedEndpoint(@PathVariable long id){
        event(id,false);
        return related(id);
    }

    private List<Map<String,Object>> related(long id){
        return db.queryForList("""
            select i.id,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title,i.occurred_on occurredOn,i.published_at publishedAt,
                   sum(case when t.kind='威胁类型' then 3 when t.kind in ('模型','供应商') then 2 when t.kind='技术' then 1 else 0 end) score,
                   group_concat(distinct t.name order by t.kind,t.name separator '、') matchedTags
            from incident_tag base
            join incident_tag shared on shared.tag_id=base.tag_id and shared.event_id<>base.event_id
            join incident i on i.id=shared.event_id and i.status='PUBLISHED'
            join tag t on t.id=shared.tag_id and t.active
            where base.event_id=? and t.kind in ('威胁类型','模型','供应商','技术')
            group by i.id
            having score>0
            order by score desc,i.published_at desc,i.id desc
            limit 6
            """,id);
    }

    @GetMapping("/statistics")
    @Transactional(readOnly=true)
    Object statistics(){
        var overview=db.queryForMap("""
            select count(*) totalEvents,coalesce(sum(json_length(document,'$.sources')),0) totalSources
            from incident where status='PUBLISHED'
            """);
        var tags=db.queryForList("""
            select t.id,t.kind,t.name label,count(*) total
            from incident i join incident_tag it on it.event_id=i.id join tag t on t.id=it.tag_id
            where i.status='PUBLISHED' and t.active
            group by t.id order by total desc,t.name,t.id
            """);
        overview.put("totalTags",tags.size());
        overview.put("withReading",store.count("select count(distinct event_id) from event_reading r join incident i on i.id=r.event_id where i.status='PUBLISHED'"));
        var years=db.queryForList("""
            select year(occurred_on) label,count(*) total from incident where status='PUBLISHED' and occurred_on is not null
            group by year(occurred_on) order by label
            """);
        return Map.of("overview",overview,"years",years,
            "threats",tags.stream().filter(t->"威胁类型".equals(t.get("kind"))).toList(),
            "vendors",tags.stream().filter(t->"供应商".equals(t.get("kind"))).limit(10).toList(),
            "models",tags.stream().filter(t->"模型".equals(t.get("kind"))).limit(10).toList());
    }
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
    @GetMapping("/notices")
    Object notices(@RequestParam(defaultValue="1") int page){
        return store.list("select n.id,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title,n.event_id eventId,n.matched,n.seen,n.created_at createdAt from notice n join incident i on i.id=n.event_id where n.user_id=? and i.status='PUBLISHED' order by n.id desc",List.of(uid()),page,20);
    }
    @PostMapping("/notices/{id}")
    void read(@PathVariable long id){db.update("update notice set seen=1 where user_id=? and (id=? or ?=0)",uid(),id,id);}
}

