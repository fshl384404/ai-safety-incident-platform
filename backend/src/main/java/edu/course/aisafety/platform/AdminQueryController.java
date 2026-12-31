package edu.course.aisafety.platform;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

import static edu.course.aisafety.platform.ContributionSql.FIELDS;

/** 后台分页查询及审计记录的关联状态，独立于内容修改与审批。 */
@RestController
@RequestMapping("/api/admin")
class AdminQueryController {
    private final Store store;
    private final JdbcTemplate db;

    AdminQueryController(Store store) {
        this.store = store;
        this.db = store.db;
    }

    /** 指定内容当前收到的举报（供详情页/评论区管理员处理条展示）。 */
    @GetMapping("/complaints")
    Object complaintsOf(@RequestParam long target){
        return db.queryForList("""
            select f.id,f.target,f.reason,f.result,f.user_id userId,u.nickname reporter,f.created_at createdAt
            from complaint f join app_user u on u.id=f.user_id where f.target=? order by (f.result is null) desc,f.id desc
            """,target);
    }

    @GetMapping("/manage/{area}")
    Object list(@PathVariable String area,@RequestParam(defaultValue="1") int page,
                @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status){
        var args=new ArrayList<Object>();
        String sql;
        switch(area){
            case "tags" -> {
                sql="select * from tag where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(name))>0 or id=?)";args.add(q.trim());args.add(parseIdOrMissing(q));}
                sql+=" order by id desc";
            }
            case "audit" -> {
                sql="select a.*,u.username from audit a join app_user u on u.id=a.actor where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(a.action))>0 or locate(lower(?),lower(coalesce(a.note,'')))>0 or locate(lower(?),lower(u.username))>0 or a.target=?)";args.add(q.trim());args.add(q.trim());args.add(q.trim());args.add(parseIdOrMissing(q));}
                sql+=" order by a.id desc";
            }
            case "users" -> {
                sql="select id,username,nickname,enabled,deactivated,role from app_user where 1=1";
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(username))>0 or locate(lower(?),lower(nickname))>0 or id=?)";args.add(q.trim());args.add(q.trim());args.add(parseIdOrMissing(q));}
                sql+=" order by id desc";
            }
            case "reports" -> {
                sql=FIELDS+" where kind='REPORT'";
                if(!status.isBlank()){sql+=" and state=?";args.add(status);}
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(c.title))>0 or locate(lower(?),lower(c.body))>0 or c.id=?)";args.add(q.trim());args.add(q.trim());args.add(parseIdOrMissing(q));}
                sql+=" order by (state='待审核') desc,c.id desc";
            }
            case "content" -> {
                sql=FIELDS+" where kind<>'REPORT'";
                if(!status.isBlank()){sql+=" and visibility=?";args.add(status);}
                if(!q.isBlank()){sql+=" and (locate(lower(?),lower(c.title))>0 or locate(lower(?),lower(c.body))>0 or c.id=?)";args.add(q.trim());args.add(q.trim());args.add(parseIdOrMissing(q));}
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
                    args.add(q.trim());args.add(q.trim());args.add(q.trim());args.add(parseIdOrMissing(q));args.add(parseIdOrMissing(q));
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
        // audit.target 没有记录表名，按 action 推断所属表。新增审计动作时要同步维护下面的分类规则。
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
        // 不同业务表的主键可以相同，按业务类型分别记录状态。
        Map<String,Map<Long,String>> states=new HashMap<>();
        Map<String,Set<Long>> existing=new HashMap<>();
        for(var entry:byArea.entrySet()){
            String area=entry.getKey();
            Map<Long,String> stateMap=new HashMap<>();
            states.put(area,stateMap);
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
            if(area.equals("content") || area.equals("events") || area.equals("reports")) row.put("refState",states.get(area).get(ref));
        }
    }
    private static List<List<Long>> batchChunks(List<Long> list){
        List<List<Long>> out=new ArrayList<>();
        for(int i=0;i<list.size();i+=500) out.add(list.subList(i,Math.min(list.size(),i+500)));
        return out;
    }

    private static long parseIdOrMissing(String s){
        try{return Long.parseLong(s.trim());}catch(NumberFormatException e){return -1;}
    }

    @GetMapping("/stats")
    Object stats(){
        return db.queryForMap("""
          select (select count(*) from app_user) users,(select count(*) from contribution where kind='REPORT' and state='待审核' and visibility='VISIBLE') pending,
          (select count(*) from complaint where result is null) flags,(select count(*) from incident where status='DRAFT') drafts
          """);
    }

}
