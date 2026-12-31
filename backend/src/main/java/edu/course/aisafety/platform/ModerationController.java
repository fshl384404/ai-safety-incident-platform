package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static edu.course.aisafety.platform.Store.*;
import static edu.course.aisafety.platform.Sessions.uid;

/** 管理员写入操作与相应的通知、审计在同一事务内完成。 */
@RestController
@RequestMapping("/api/admin")
class ModerationController {
    private final Store store;
    private final JdbcTemplate db;
    private final PlatformCache cache;
    private final Messages messages;
    private final AdminOps adminOps;

    ModerationController(Store store, PlatformCache cache, Messages messages, AdminOps adminOps) {
        this.store = store;
        this.db = store.db;
        this.cache = cache;
        this.messages = messages;
        this.adminOps = adminOps;
    }

    /** 管理员处理报告：回复说明必填，关联事件可选；处理后自动给报告作者发系统通知。 */
    @PostMapping("/reports/{id}")
    @Transactional
    void resolve(@PathVariable long id,@RequestBody JsonNode data){
        String reason=text(data,"reason",500,true);
        var rows=db.queryForList("select author,title from contribution where kind='REPORT' and id=? and visibility<>'DELETED' for update",id);
        check(!rows.isEmpty(),"报告不存在");
        long author=((Number)rows.get(0).get("author")).longValue();
        String title=String.valueOf(rows.get(0).get("title"));
        check(data.path("events").size()<=20,"最多关联 20 条事件");
        // 表单提交的是完整关联列表。先清除旧关联，任一新事件校验失败时由事务整体回滚。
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

    /** 管理员广播通知：发送给所有启用中的普通用户，并写入审计日志。 */
    @PostMapping("/broadcast")
    @Transactional
    Object broadcast(@RequestBody JsonNode data){
        String title=text(data,"title",200,true),body=text(data,"body",5000,true);
        int sent=messages.broadcast(title,body);
        return Map.of("sent",sent);
    }
    @GetMapping("/broadcasts")
    Object broadcasts(){
        return db.queryForList("""
            select min(id) id,title,body,max(created_at) createdAt,count(*) recipients
            from user_message where kind='BROADCAST' group by title,body order by max(id) desc limit 30
            """);
    }

    @PostMapping("/manage/{area}/{id}")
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
                SessionSecurity.clearUserCache();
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
                // id 是举报单主键，target 是被举报内容的主键。按 target 操作会影响同一内容的其他举报。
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
                    // 删除前检查 incident_tag 和 subscription 两处外键。存在引用时只更新 active，保留原主键。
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
