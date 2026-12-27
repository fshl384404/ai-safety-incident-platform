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
        Long viewer=Sessions.currentUid();
        detail.put("favorited",viewer!=null && store.count("select count(*) from favorite where user_id=? and event_id=?",viewer,id)>0);
        detail.put("posts",db.queryForList("select c.id,c.title from contribution c where c.event_id=? and c.kind='POST' and c.visibility='VISIBLE' order by c.id desc limit 6",id));
        detail.put("related",related(id));
        return detail;
    }

    @GetMapping("/events/{id}/related")
    Object relatedEndpoint(@PathVariable long id){
        event(id,false);
        return related(id);
    }

    private static final int RELATED_LIMIT=6;
    private record RelatedTag(long id,String name,String kind){
        int weight(){return switch(kind){case "威胁类型"->3;case "模型","供应商"->2;case "技术"->1;default->0;};}
    }
    private record RelatedCandidate(long id,String title,Object occurredOn,Object publishedAt,double score,String matchedTags){
        Map<String,Object> asMap(){
            var result=new LinkedHashMap<String,Object>();
            result.put("id",id); result.put("title",title); result.put("occurredOn",occurredOn);
            result.put("publishedAt",publishedAt); result.put("score",Math.round(score*1000d)/1000d);
            result.put("matchedTags",matchedTags); return result;
        }
    }
    static double weightedJaccard(Set<Long> left,Set<Long> right,Map<Long,Integer> weights){
        int intersection=0,union=0;
        for(long tag:left){
            int weight=weights.getOrDefault(tag,0); union+=weight;
            if(right.contains(tag)) intersection+=weight;
        }
        for(long tag:right) if(!left.contains(tag)) union+=weights.getOrDefault(tag,0);
        return union==0?0:intersection/(double)union;
    }
    private static final class CandidateBuilder{
        final long id; final String title; final Object occurredOn,publishedAt;
        final Map<Long,RelatedTag> tags=new HashMap<>();
        CandidateBuilder(Map<String,Object> row){
            id=((Number)row.get("id")).longValue(); title=(String)row.get("title");
            occurredOn=row.get("occurredOn"); publishedAt=row.get("publishedAt"); add(row);
        }
        void add(Map<String,Object> row){
            long tagId=((Number)row.get("tagId")).longValue();
            tags.putIfAbsent(tagId,new RelatedTag(tagId,(String)row.get("tagName"),(String)row.get("tagKind")));
        }
        RelatedCandidate scoreAgainst(Map<Long,RelatedTag> base){
            var baseIds=new HashSet<>(base.keySet());
            var candidateIds=new HashSet<>(tags.keySet());
            var weights=new HashMap<Long,Integer>();
            base.values().forEach(tag->weights.put(tag.id(),tag.weight()));
            tags.values().forEach(tag->weights.put(tag.id(),tag.weight()));
            double score=weightedJaccard(baseIds,candidateIds,weights);
            if(score==0) return null;
            var matched=tags.values().stream().filter(tag->base.containsKey(tag.id()))
                .sorted(Comparator.comparing(RelatedTag::kind).thenComparing(RelatedTag::name))
                .map(RelatedTag::name).distinct().toList();
            return new RelatedCandidate(id,title,occurredOn,publishedAt,score,String.join("、",matched));
        }
    }

    private List<Map<String,Object>> related(long id){
        var baseRows=db.queryForList("""
            select t.id,t.name,t.kind from incident_tag it join tag t on t.id=it.tag_id
            where it.event_id=? and t.active and t.kind in ('威胁类型','模型','供应商','技术')
            """,id);
        var base=new HashMap<Long,RelatedTag>();
        for(var row:baseRows) base.put(((Number)row.get("id")).longValue(),new RelatedTag(
            ((Number)row.get("id")).longValue(),(String)row.get("name"),(String)row.get("kind")));
        if(base.isEmpty()) return List.of();

        String placeholders=String.join(",",Collections.nCopies(base.size(),"?"));
        var params=new ArrayList<Object>(); params.add(id); params.addAll(base.keySet());
        String sql="select i.id,coalesce(nullif(json_unquote(i.document->'$.titleZh'),''),i.title) title,"+
            "i.occurred_on occurredOn,i.published_at publishedAt,t.id tagId,t.name tagName,t.kind tagKind "+
            "from incident i join incident_tag it on it.event_id=i.id join tag t on t.id=it.tag_id "+
            "where i.status='PUBLISHED' and i.id<>? and t.active and t.kind in ('威胁类型','模型','供应商','技术') "+
            "and exists(select 1 from incident_tag shared where shared.event_id=i.id and shared.tag_id in ("+placeholders+"))";
        var rows=db.queryForList(sql,params.toArray());
        var candidates=new LinkedHashMap<Long,CandidateBuilder>();
        for(var row:rows) candidates.compute(((Number)row.get("id")).longValue(),(key,current)->{
            if(current==null) return new CandidateBuilder(row); current.add(row); return current;
        });

        Comparator<RelatedCandidate> bestFirst=(a,b)->{
            int byScore=Double.compare(b.score(),a.score()); if(byScore!=0) return byScore;
            int byDate=String.valueOf(b.publishedAt()).compareTo(String.valueOf(a.publishedAt()));
            return byDate!=0?byDate:Long.compare(b.id(),a.id());
        };
        var top=new PriorityQueue<RelatedCandidate>(bestFirst.reversed());
        for(var candidate:candidates.values()){
            var scored=candidate.scoreAgainst(base); if(scored==null) continue;
            if(top.size()<RELATED_LIMIT) top.add(scored);
            else if(bestFirst.compare(scored,top.peek())<0){top.poll();top.add(scored);}
        }
        return top.stream().sorted(bestFirst).map(RelatedCandidate::asMap).toList();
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

