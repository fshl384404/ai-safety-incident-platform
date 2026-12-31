package edu.course.aisafety.platform;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/** 只比较共享有效标签的公开事件，评分使用候选事件的完整标签集合。 */
@Service
class RelatedEventService {
    private final JdbcTemplate db;

    RelatedEventService(JdbcTemplate db) {
        this.db = db;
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
    /** 以共有标签权重除以全部不同标签权重，空集合不产生推荐。 */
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
            var baseIds=base.keySet();
            var candidateIds=tags.keySet();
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

    List<Map<String,Object>> related(long id){
        var baseRows=db.queryForList("""
            select t.id,t.name,t.kind from incident_tag it join tag t on t.id=it.tag_id
            where it.event_id=? and t.active and t.kind in ('威胁类型','模型','供应商','技术')
            """,id);
        var base=new HashMap<Long,RelatedTag>();
        for(var row:baseRows) base.put(((Number)row.get("id")).longValue(),new RelatedTag(
            ((Number)row.get("id")).longValue(),(String)row.get("name"),(String)row.get("kind")));
        if(base.isEmpty()) return List.of();

        // EXISTS 负责筛出有交集的候选，外层 JOIN 要取齐候选的全部有效分类标签，否则会低估 Jaccard 分母。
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
        // 堆顶始终保留入选项中排名最低的一项，同分时优先新发布的事件。
        var top=new PriorityQueue<RelatedCandidate>(bestFirst.reversed());
        for(var candidate:candidates.values()){
            var scored=candidate.scoreAgainst(base); if(scored==null) continue;
            if(top.size()<RELATED_LIMIT) top.add(scored);
            else if(bestFirst.compare(scored,top.peek())<0){top.poll();top.add(scored);}
        }
        return top.stream().sorted(bestFirst).map(RelatedCandidate::asMap).toList();
    }

}
