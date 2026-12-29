package edu.course.aisafety;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PlatformIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired org.springframework.cache.CacheManager cacheManager;
    @Autowired org.springframework.data.redis.core.StringRedisTemplate redis;
    @Value("${ADMIN_PASSWORD:LocalDemo2026!}") String password;

    @org.junit.jupiter.api.BeforeEach
    void clearCachesBetweenTests() {
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
    }

    class Client {
        MockHttpSession session=new MockHttpSession();
        String csrf;
        JsonNode request(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req,Object body,int code)throws Exception{
            req.session(session);
            if(body!=null)req.contentType("application/json").content(mapper.writeValueAsBytes(body)).header("X-CSRF-TOKEN",csrf);
            var result=mvc.perform(req).andReturn();
            String s=result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            assertEquals(code,result.getResponse().getStatus(),s);
            var active=result.getRequest().getSession(false);
            if(active!=null)session=(MockHttpSession)active;
            return mapper.readTree(s);
        }
        JsonNode read(String url)throws Exception{return request(get("/api/"+url),null,200);}
        void login(boolean admin)throws Exception{
            csrf=read("session").get("csrf").asText();
            String name=admin?"admin":"demo"+System.nanoTime();
            request(post(admin?"/api/auth/login":"/api/auth/register"),Map.of("username",name,"password",admin?password:"LocalTest123","email",name+"@example.org"),200);
            csrf=read("session").get("csrf").asText();
            assertEquals(admin?"ADMIN":"USER",read("me").get("role").asText());
        }
    }

    @Test void publicationAndParticipation()throws Exception{
        Client a=new Client(),u=new Client(),guest=new Client();
        a.login(true);u.login(false);
        guest.request(get("/api/admin/events"),null,401);
        u.request(get("/api/admin/events"),null,403);
        a.request(post("/api/admin/events"),null,403);
        var tags=db.queryForList("select id from tag where active order by kind='威胁类型' desc,id limit 2",Long.class);
        for(var id:tags)u.request(put("/api/subscriptions/"+id),Map.of("follow",true),200);
        var doc=mapper.createObjectNode().put("title","事务测试").put("summary","第一版").put("occurredOn","2020-03-01");
        doc.set("tags",mapper.valueToTree(tags));
        doc.putArray("sources").addObject().put("name","来源").put("url","https://example.org");
        var draft=a.request(post("/api/admin/events"),Map.of("document",doc),201);
        long id=draft.get("id").asLong();
        String admin="/api/admin/events/"+id,detail="events/"+id;
        for(int i=0;i<2;i++)a.request(patch(admin),Map.of("document",doc,"rowVersion",i),200);
        for(String suffix:List.of("","/timeline","/revisions"))guest.request(get("/api/"+detail+suffix),null,404);
        a.request(post(admin+"/publish"),Map.of("rowVersion",2),200);
        var v1=guest.read(detail);
        assertEquals(1,v1.get("revision").asInt());
        assertFalse(v1.has("rowVersion"));
        var report=u.request(post("/api/contributions"),Map.of("kind","REPORT","title","报告","body","正文"),200);
        long rid=report.get("id").asLong();
        a.request(post("/api/admin/reports/"+rid),Map.of("reason","采纳","events",List.of(id)),200);
        assertEquals("已处理",guest.read("feed/"+rid).get("state").asText());
        u.request(post("/api/contributions"),Map.of("kind","COMMENT","parent",id,"body","评论"),200);
        doc.put("summary","第二版");
        a.request(patch(admin),Map.of("document",doc,"rowVersion",3),400);
        a.request(patch(admin),Map.of("document",doc,"rowVersion",3,"changeNote","更新摘要"),200);
        a.request(patch(admin),Map.of("document",doc,"rowVersion",3,"changeNote","冲突"),409);
        a.request(post(admin+"/revisions/1/restore"),Map.of("rowVersion",4,"changeNote","回退"),200);
        var v3=guest.read(detail);
        assertEquals(3,v3.path("revision").asInt());
        assertEquals(v1.get("document"),v3.get("document"));
        assertEquals(v1.get("publishedAt"),v3.get("publishedAt"));
        assertEquals(1,v3.get("reports").size());
        assertEquals(1,guest.read("feed?kind=COMMENT&parent="+id).get("total").asInt());
        assertEquals("第二版",guest.read(detail+"/revisions/2").get("summary").asText());
        var notices=u.read("notices");
        assertEquals(2,notices.path("total").asInt(),"应包含 1 条标签订阅通知与 1 条报告处理系统通知");
        boolean hasTagNotice=false,hasReportMessage=false;
        for(var n:notices.path("items")){
            if(n.path("source").asText().equals("EVENT") && n.path("matched").asText().contains("、")) hasTagNotice=true;
            if(n.path("source").asText().equals("MSG") && n.path("link").asText().equals("/reports/"+rid)) hasReportMessage=true;
        }
        assertTrue(hasTagNotice && hasReportMessage,"两类通知均应可见，实际："+notices);
        u.request(post("/api/notices/0"),Map.of(),200);
        assertEquals(0,u.read("me").path("unread").asInt());
        a.request(post(admin+"/archive"),Map.of("reason","撤回","rowVersion",5),200);
        guest.request(get("/api/"+detail),null,404);
        a.request(post(admin+"/reopen"),Map.of("reason","确认","rowVersion",6),200);
        assertEquals(2,u.read("notices").path("total").asInt());
        a.request(post("/api/auth/logout"),Map.of(),200);
        guest.request(get("/api/admin/events"),null,401);
    }

    @Test void eventLinksAndTagRevisions() throws Exception {
        var admin=new Client();
        var user=new Client();
        var guest=new Client();
        admin.login(true);
        user.login(false);
        long threat=db.queryForObject("select min(id) from tag where active and kind='威胁类型'",Long.class);
        long model=db.queryForObject("select min(id) from tag where active and kind='模型'",Long.class);
        var doc=mapper.createObjectNode().put("title","关联测试").put("summary","摘要").put("occurredOn","2020-03-01");
        doc.putArray("tags").add(threat);
        doc.putArray("sources").addObject().put("name","来源").put("url","https://example.org");
        long id=admin.request(post("/api/admin/events"),Map.of("document",doc),201).get("id").asLong();
        var body=mapper.createObjectNode().put("kind","POST").put("title","讨论").put("body","正文").put("eventId",id);
        String path="/api/admin/events/"+id,detail="events/"+id;
        user.request(post("/api/contributions"),body,404);
        guest.request(get("/api/"+detail+"/related"),null,404);
        admin.request(post(path+"/publish"),Map.of("rowVersion",0),200);
        var postId=user.request(post("/api/contributions"),body,200).get("id").asLong();
        assertEquals(postId,guest.read(detail).at("/posts/0/id").asLong());
        assertEquals(id,guest.read("feed/"+postId).at("/event/id").asLong());
        user.request(patch("/api/contributions/"+postId),body.putNull("eventId"),200);
        assertTrue(guest.read(detail).path("posts").isEmpty());
        user.request(patch("/api/contributions/"+postId),body.put("eventId",id),200);
        doc.putArray("tags").add(model);
        admin.request(patch(path),Map.of("document",doc,"rowVersion",1,"changeNote","移除威胁类型"),400);
        doc.withArray("tags").add(threat);
        admin.request(patch(path),Map.of("document",doc,"rowVersion",1,"changeNote","补充模型"),200);
        assertEquals(1,guest.read(detail+"/revisions/1").path("tags").size());
        assertEquals(2,guest.read(detail+"/revisions/2").path("tags").size());
        var related=guest.read(detail+"/related");
        assertEquals(guest.read(detail).path("related"),related);
        assertTrue(related.size()>0 && related.size()<=6);
        double prev=Double.POSITIVE_INFINITY;
        for(var item:related){
            assertNotEquals(id,item.path("id").asLong());
            assertTrue(item.path("score").asDouble()>0 && item.path("score").asDouble()<=1.0);
            assertTrue(item.path("score").asDouble()<=prev);
            prev=item.path("score").asDouble();
        }
        var rid=user.request(post("/api/contributions"),Map.of("kind","REPORT","title","报告","body","正文"),200).path("id").asLong();
        admin.request(post("/api/admin/reports/"+rid),Map.of("reason","采纳","events",List.of(id)),200);
        assertEquals(id,guest.read("feed/"+rid).at("/events/0/id").asLong());
        assertEquals("正文",guest.read(detail).at("/reports/0/excerpt").asText());
        admin.request(post("/api/admin/manage/content/"+rid),Map.of("reason","隐藏","visibility","HIDDEN"),200);
        assertTrue(guest.read(detail).path("reports").isEmpty());
        admin.request(post(path+"/archive"),Map.of("rowVersion",2,"reason","撤回"),200);
        assertFalse(guest.read("feed/"+postId).hasNonNull("event"));
        user.request(post("/api/contributions"),body,404);
        guest.request(get("/api/"+detail+"/related"),null,404);
    }

    @Test void eventSortSupportsChronologicalAscAndDesc() throws Exception {
        var guest=new Client();
        var desc=guest.read("events?size=20&sort=occurred").path("items");
        var asc=guest.read("events?size=20&sort=occurredAsc").path("items");
        assertTrue(desc.size()>2 && asc.size()>2);
        for(int i=1;i<desc.size();i++) assertTrue(desc.get(i-1).path("occurredOn").asText().compareTo(desc.get(i).path("occurredOn").asText())>=0, "从新到旧应按发生日期降序");
        for(int i=1;i<asc.size();i++) assertTrue(asc.get(i-1).path("occurredOn").asText().compareTo(asc.get(i).path("occurredOn").asText())<=0, "从早到晚应按发生日期升序");
    }

    @Test void publicStatisticsMatchCatalog() throws Exception {
        var guest=new Client();
        var stats=guest.read("statistics");
        int total=guest.read("events?size=1").path("total").asInt();
        assertEquals(total,stats.at("/overview/totalEvents").asInt(-1));
        assertTrue(stats.at("/overview/totalTags").asInt()>0);
        assertTrue(stats.at("/overview/totalSources").asInt(-1)>0);
        double avgSources=stats.at("/overview/avgSources").asDouble(-1);
        double totalSources=stats.at("/overview/totalSources").asDouble(0);
        assertTrue(avgSources>0 && Math.abs(avgSources-totalSources/Math.max(1,total))<=0.01, "平均每事件来源数应等于总来源数除以事件总数");
        for(String key:List.of("threats","vendors","models","years")){
            var first=stats.path(key).get(0);
            String filter=key.equals("years")?"year="+first.path("label").asInt():"tagId="+first.path("id").asLong();
            assertEquals(guest.read("events?size=1&"+filter).path("total"),first.path("total"));
        }
    }

    @Test void redisCachesFacetsAndStatisticsAndEvictsOnPublish() throws Exception {
        var guest=new Client();
        var admin=new Client();
        guest.csrf=guest.read("session").get("csrf").asText();

        int before=guest.read("statistics").path("overview").path("totalEvents").asInt();
        var firstStats=cacheManager.getCache("statistics").get("published");
        assertNotNull(firstStats,"首次访问后统计结果应写入缓存");
        guest.read("tags");
        assertNotNull(cacheManager.getCache("facets").get("published"),"首次访问后标签分面应写入缓存");

        // 再次读取命中缓存且反序列化结果一致（直接读 Redis 中的字符串内容验证非空 JSON）
        var cachedBytes=redis.execute((org.springframework.data.redis.core.RedisCallback<byte[]>) conn ->
            conn.stringCommands().get("ais:cache:statistics:published".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        assertNotNull(cachedBytes,"Redis 中应存在 ais:cache:statistics:published 键");
        assertTrue(new String(cachedBytes,java.nio.charset.StandardCharsets.UTF_8).contains("totalEvents"));
        int second=guest.read("statistics").path("overview").path("totalEvents").asInt();
        assertEquals(before,second);

        // 管理员发布新事件后同步清除缓存，下一次查询立即反映新增事件
        admin.login(true);
        var doc=mapper.createObjectNode().put("title","缓存失效验证事件").put("summary","缓存失效验证摘要").put("occurredOn","2026-05-01");
        long threat=db.queryForObject("select min(id) from tag where active and kind='威胁类型'",Long.class);
        doc.putArray("tags").add(threat);
        doc.putArray("sources").addObject().put("name","缓存测试来源").put("url","https://example.org/cache-check");
        long id=admin.request(post("/api/admin/events"),Map.of("document",doc),201).get("id").asLong();
        admin.request(post("/api/admin/events/"+id+"/publish"),Map.of("rowVersion",0),200);

        assertNull(cacheManager.getCache("statistics").get("published"),"发布后统计缓存应被清除");
        assertNull(cacheManager.getCache("facets").get("published"),"发布后标签缓存应被清除");
        assertEquals(before+1,guest.read("statistics").path("overview").path("totalEvents").asInt());
    }

    @Test void contributionKeywordSearch() throws Exception {
        var guest=new Client();
        var posts=guest.read("feed?kind=POST&keyword=自动驾驶");
        assertTrue(posts.path("total").asInt()>0);
        assertTrue(posts.at("/items/0/title").asText().contains("自动驾驶")
            || posts.at("/items/0/body").asText().contains("自动驾驶"));
        var reports=guest.read("feed?kind=REPORT&keyword=Amazon");
        assertTrue(reports.path("total").asInt()>0);
        assertTrue(reports.at("/items/0/title").asText().contains("Amazon")
            || reports.at("/items/0/body").asText().contains("Amazon"));
        var filtered=guest.read("feed?kind=REPORT&keyword=Amazon&state=待审核");
        assertTrue(filtered.path("total").asInt()<=reports.path("total").asInt());
    }

    @Test void paginationAndFilter()throws Exception{
        var c=new Client();
        String key="check"+System.nanoTime();
        for(int i=0;i<21;i++) db.update("""
          insert into incident(title,summary,occurred_on,published_at,status,document)
          values(?,'test','2021-05-02','2026-01-01','PUBLISHED',json_object('tags',json_array(),'sources',json_array(1,2)))
          """,key+i);
        String path="events?year=2021&keyword="+key;
        var a=c.read(path+"&page=1");var b=c.read(path+"&page=2");
        assertEquals(21,a.get("total").asInt());
        assertEquals(20,a.get("items").size());
        assertEquals(1,b.get("items").size());
        assertTrue(a.at("/items/19/id").asLong()>b.at("/items/0/id").asLong());
        assertEquals(0,c.read(path+"&from=2026-02-01").get("total").asLong());
    }

    @Test void profileAvatarAndDeactivation()throws Exception{
        Client guest=new Client(),u=new Client(),admin=new Client();
        guest.csrf=guest.read("session").get("csrf").asText();
        guest.request(get("/api/me"),null,401);
        guest.request(delete("/api/me"),Map.of(),401);
        u.login(false);
        u.request(patch("/api/me"),Map.of("nickname","新昵称","avatar","coral"),200);
        assertEquals("新昵称",u.read("session").at("/user/nickname").asText());
        assertEquals("coral",u.read("session").at("/user/avatar").asText());
        u.request(patch("/api/me"),Map.of("nickname","无效头像","avatar","not-exist"),400);
        var post=u.request(post("/api/contributions"),Map.of("kind","POST","title","注销前帖子","body","保留内容"),200);
        long pid=post.get("id").asLong();
        assertEquals("新昵称",guest.read("feed/"+pid).get("nickname").asText());
        assertEquals("coral",guest.read("feed/"+pid).get("avatar").asText());
        u.request(delete("/api/me"),Map.of(),200);
        u.request(get("/api/me"),null,401);
        assertEquals("已注销用户",guest.read("feed/"+pid).get("nickname").asText());
        assertTrue(guest.read("feed/"+pid).get("avatar").isNull());
        admin.login(true);
        admin.request(delete("/api/me"),Map.of(),400);
        assertEquals("ADMIN",admin.read("me").get("role").asText());
    }

    @Test void overviewAggregationAndGuardedModeration() throws Exception {
        var user=new Client(); var admin=new Client(); var guest=new Client();
        guest.csrf=guest.read("session").get("csrf").asText();
        user.login(false); admin.login(true);

        long eid=db.queryForList("select id from incident where status='PUBLISHED' limit 1",Long.class).get(0);
        long tagId=db.queryForObject("select id from tag where active order by id limit 1",Long.class);
        user.request(post("/api/contributions"),Map.of("kind","POST","title","概览聚合帖子","body","正文内容"),200);
        user.request(post("/api/contributions"),Map.of("kind","REPORT","title","概览聚合报告","body","报告正文"),200);
        user.request(put("/api/subscriptions/"+tagId),Map.of("follow",true),200);
        user.request(put("/api/me/favorites/"+eid),Map.of("saved",true),200);
        user.request(post("/api/me/history"),Map.of("eventId",eid),200);

        var ov=user.read("me/overview");
        assertEquals(1,ov.path("postTotal").asInt());
        assertEquals(1,ov.path("reportTotal").asInt());
        assertEquals(1,ov.path("activityTotal").asInt());
        assertEquals(1,ov.path("tagCount").asInt());
        assertEquals(1,ov.path("favoriteCount").asInt());
        assertEquals(1,ov.path("historyCount").asInt());

        // 同一目标未办结前重复举报返回 400，办结后可再次举报
        long postId=user.read("me/posts").path("items").get(0).path("id").asLong();
        user.request(post("/api/contributions/"+postId+"/flag"),Map.of("reason","测试举报原因"),200);
        var dup=user.request(post("/api/contributions/"+postId+"/flag"),Map.of("reason","重复举报"),400);
        assertTrue(dup.path("message").asText().contains("重复"));
        long cid=db.queryForObject("select id from complaint where target=? order by id desc limit 1",Long.class,postId);
        admin.request(post("/api/admin/manage/flags/"+cid),Map.of("reason","核实无违规"),200);
        user.request(post("/api/contributions/"+postId+"/flag"),Map.of("reason","仍有疑问再次举报"),200);

        // 有关联事件的标签执行删除时转为停用，未关联标签正常物理删除
        String tagName="软停用测试标签"+System.nanoTime();
        admin.request(post("/api/admin/manage/tags/0"),Map.of("name",tagName,"kind","模型"),200);
        long newTagId=db.queryForObject("select id from tag where name=?",Long.class,tagName);
        // 通过创建并发布事件关联新标签（走批量标签查询与缓存失效路径）
        long threatTag=db.queryForObject("select min(id) from tag where active and kind='威胁类型'",Long.class);
        var doc=mapper.createObjectNode().put("title","标签软停用关联测试").put("summary","摘要").put("occurredOn","2026-06-01");
        doc.putArray("tags").add(threatTag).add(newTagId);
        doc.putArray("sources").addObject().put("name","来源").put("url","https://example.org/soft-tag");
        long eventId=admin.request(post("/api/admin/events"),Map.of("document",doc),201).get("id").asLong();
        admin.request(post("/api/admin/events/"+eventId+"/publish"),Map.of("rowVersion",0),200);

        admin.request(post("/api/admin/manage/tags/"+newTagId),Map.of("delete",true),200);
        assertEquals(0,db.queryForObject("select active from tag where id=?",Integer.class,newTagId).intValue(),"有关联的标签应保留记录并停用");

        String freeName="无关联删除测试标签"+System.nanoTime();
        admin.request(post("/api/admin/manage/tags/0"),Map.of("name",freeName,"kind","模型"),200);
        long freeTagId=db.queryForObject("select id from tag where name=?",Long.class,freeName);
        admin.request(post("/api/admin/manage/tags/"+freeTagId),Map.of("delete",true),200);
        assertEquals(0,storeCount("select count(*) from tag where id=?",freeTagId));

        // 事件列表直接返回来源数组供首页焦点复用
        var list=guest.read("events?size=3");
        assertTrue(list.at("/items/0/sources").isArray(),"事件列表项应包含 sources 数组");
        assertTrue(list.at("/items/0/tags").isArray());
    }

    private int storeCount(String sql,Object... args){
        return db.queryForObject(sql,Integer.class,args);
    }

    @Test void permissionMatrixIsolation()throws Exception{
        Client guest=new Client(),a=new Client(),b=new Client(),admin=new Client();
        guest.csrf=guest.read("session").get("csrf").asText();
        guest.request(get("/api/me"),null,401);
        guest.request(get("/api/me/overview"),null,401);
        guest.request(get("/api/me/favorites"),null,401);
        guest.request(get("/api/notices"),null,401);
        guest.request(get("/api/admin/manage/users"),null,401);
        guest.request(post("/api/contributions"),Map.of("kind","POST","title","游客","body","正文"),401);
        a.login(false);b.login(false);admin.login(true);
        var post=a.request(post("/api/contributions"),Map.of("kind","POST","title","作者A的帖子","body","正文"),200);
        long pid=post.get("id").asLong();
        a.request(patch("/api/contributions/"+pid),Map.of("title","作者A改过","body","正文"),200);
        assertEquals("作者A改过",guest.read("feed/"+pid).get("title").asText());
        b.request(patch("/api/contributions/"+pid),Map.of("title","越权改他人","body","正文"),404);
        assertEquals("作者A改过",guest.read("feed/"+pid).get("title").asText());
        var report=a.request(post("/api/contributions"),Map.of("kind","REPORT","title","作者A的报告","body","正文"),200);
        long rid=report.get("id").asLong();
        b.request(patch("/api/contributions/"+rid),Map.of("title","越权改报告","body","正文"),404);
        b.request(get("/api/admin/manage/users"),null,403);
        b.request(post("/api/admin/reports/"+rid),Map.of("reason","越权处理","events",List.of()),403);
        a.request(post("/api/admin/reports/"+rid),Map.of("reason","越权处理","events",List.of()),403);
        long eid=db.queryForList("select id from incident where status='PUBLISHED' limit 1",Long.class).get(0);
        a.request(put("/api/me/favorites/"+eid),Map.of("saved",true),200);
        assertEquals(1,a.read("me/favorites").get("total").asInt());
        assertEquals(0,b.read("me/favorites").get("total").asInt());
        admin.request(get("/api/admin/manage/users"),null,200);
        admin.request(post("/api/admin/reports/"+rid),Map.of("reason","核实采纳","events",List.of()),200);
        assertEquals("已处理",guest.read("feed/"+rid).get("state").asText());
    }

    @Test void adminLifecycleDeletionOneStepFlagsMessagesAndBroadcast() throws Exception {
        var admin = new Client(); var author = new Client(); var reporter = new Client();
        admin.login(true); author.login(false); reporter.login(false);
        long eventId = db.queryForList("select id from incident where status='PUBLISHED' limit 1", Long.class).get(0);

        // 提交报告时可选关联事件；处理报告无需重填关联事件，处理后作者收到带跳转链接的通知
        var rep = author.request(post("/api/contributions"),
            Map.of("kind", "REPORT", "title", "带关联的报告", "body", "报告正文", "eventIds", List.of(eventId)), 200);
        long rid = rep.path("id").asLong();
        assertEquals(eventId, reporter.read("feed/" + rid).at("/events/0/id").asLong());
        admin.request(post("/api/admin/reports/" + rid), Map.of("reason", "已核实，感谢反馈"), 200);
        var authorNotices = author.read("notices").path("items");
        boolean gotReportMsg = false;
        for (var n : authorNotices) if (n.path("link").asText().equals("/reports/" + rid)) gotReportMsg = true;
        assertTrue(gotReportMsg, "报告处理后作者应收到通知");
        assertTrue(author.read("me").path("unread").asInt() >= 1);

        // 广播通知：所有启用用户收到，支持单独标记已读
        var br = admin.request(post("/api/admin/broadcast"), Map.of("title", "系统维护公告", "body", "今晚例行维护"), 200);
        assertTrue(br.path("sent").asInt() > 0);
        var guestMsg = reporter.read("notices").path("items").findValuesAsText("source").contains("MSG");
        assertTrue(guestMsg, "广播应出现在通知列表中");
        long msgId = 0;
        for (var n : reporter.read("notices").path("items")) if ("MSG".equals(n.path("source").asText())) msgId = n.path("id").asLong();
        reporter.request(post("/api/notices/" + msgId), Map.of("type", "MSG"), 200);
        for (var n : reporter.read("notices").path("items")) if (n.path("id").asLong() == msgId && "MSG".equals(n.path("source").asText())) assertTrue(n.path("seen").asBoolean());

        // 举报一键“隐藏并办结”：被举报内容隐藏，所有未办结举报一并办结，作者收到通知
        long postId = author.request(post("/api/contributions"), Map.of("kind", "POST", "title", "违规测试帖", "body", "违规正文"), 200).path("id").asLong();
        reporter.request(post("/api/contributions/" + postId + "/flag"), Map.of("reason", "违规内容举报"), 200);
        long flagId = db.queryForObject("select id from complaint where target=? and result is null limit 1", Long.class, postId);
        admin.request(post("/api/admin/manage/flags/" + flagId), Map.of("action", "hide", "reason", "核实违规，予以隐藏"), 200);
        assertEquals(0, storeCount("select count(*) from contribution where id=? and visibility='VISIBLE'", postId));
        assertEquals(0, storeCount("select count(*) from complaint where target=? and result is null", postId));

        // 有未办结举报的内容可以直接物理删除（举报一并清理）
        long post2 = author.request(post("/api/contributions"), Map.of("kind", "POST", "title", "被举报且直接删除", "body", "正文"), 200).path("id").asLong();
        reporter.request(post("/api/contributions/" + post2 + "/flag"), Map.of("reason", "再次举报"), 200);
        long flag2 = db.queryForObject("select id from complaint where target=? and result is null limit 1", Long.class, post2);
        admin.request(post("/api/admin/manage/flags/" + flag2), Map.of("action", "delete", "reason", "删除违规内容"), 200);
        assertEquals(0, storeCount("select count(*) from contribution where id=?", post2));
        assertEquals(0, storeCount("select count(*) from complaint where target=?", post2));

        // 管理员直接硬删带帖子和被举报记录的用户（连同其内容与举报全部清理）
        long targetUid = db.queryForObject("select author from contribution where id=?", Long.class, postId);
        long victimPost = author.request(post("/api/contributions"), Map.of("kind", "POST", "title", "待删用户新帖", "body", "正文"), 200).path("id").asLong();
        reporter.request(post("/api/contributions/" + victimPost + "/flag"), Map.of("reason", "投诉该用户内容"), 200);
        admin.request(post("/api/admin/manage/users/" + targetUid), Map.of("delete", true, "reason", "多次违规，删除账号"), 200);
        assertEquals(0, storeCount("select count(*) from app_user where id=?", targetUid));
        assertEquals(0, storeCount("select count(*) from contribution where author=?", targetUid));

        // 管理员彻底删除事件：关联标签、收藏、通知、评论全部清理
        var doc = mapper.createObjectNode().put("title", "将被彻底删除的事件").put("summary", "摘要").put("occurredOn", "2026-01-01");
        long threat = db.queryForObject("select min(id) from tag where active and kind='威胁类型'", Long.class);
        doc.putArray("tags").add(threat);
        doc.putArray("sources").addObject().put("name", "来源").put("url", "https://example.org/del");
        long delEid = admin.request(post("/api/admin/events"), Map.of("document", doc), 201).get("id").asLong();
        admin.request(post("/api/admin/events/" + delEid + "/publish"), Map.of("rowVersion", 0), 200);
        admin.request(delete("/api/admin/events/" + delEid), Map.of("reason", "测试彻底删除事件"), 200);
        assertEquals(0, storeCount("select count(*) from incident where id=?", delEid));
        assertEquals(0, storeCount("select count(*) from incident_tag where event_id=?", delEid));
        reporter.request(get("/api/events/" + delEid), null, 404);
    }

    @Test void commentFocusAuditMetadataAndCompleteDeleteNotifications() throws Exception {
        var admin = new Client(); var author = new Client(); var replier = new Client();
        admin.login(true); author.login(false); replier.login(false);
        long authorId = author.read("me").path("id").asLong();
        long replierId = replier.read("me").path("id").asLong();

        // 详情接口不下发报道正文字段
        long publishedId = db.queryForList("select id from incident where status='PUBLISHED' limit 1", Long.class).get(0);
        assertFalse(admin.read("events/" + publishedId).has("reading"), "详情接口不应返回 reading 字段");

        // 评论 focus 参数：目标评论不在第一页时也准确返回其所在页
        long postId = author.request(post("/api/contributions"), Map.of("kind", "POST", "title", "焦点定位测试帖", "body", "正文"), 200).path("id").asLong();
        long targetCid = 0;
        for (int i = 0; i < 22; i++) {
            long cid = author.request(post("/api/contributions"), Map.of("kind", "COMMENT", "parent", -postId, "body", "评论 " + i), 200).path("id").asLong();
            if (i == 2) targetCid = cid; // 较早的评论，id 较小，默认排序在第 2 页
        }
        var focusPage = admin.read("feed?kind=COMMENT&parent=" + (-postId) + "&size=15&focus=" + targetCid);
        boolean foundTarget = false;
        for (var n : focusPage.path("items")) if (n.path("id").asLong() == targetCid) foundTarget = true;
        assertTrue(foundTarget, "focus 定位应返回包含目标评论的分页，实际第一页 items 数=" + focusPage.path("items").size());

        // 隐藏报告：通知正文必须称“报告”而不是“评论”
        long repId = author.request(post("/api/contributions"), Map.of("kind", "REPORT", "title", "称谓测试报告", "body", "正文"), 200).path("id").asLong();
        admin.request(post("/api/admin/manage/content/" + repId), Map.of("visibility", "HIDDEN"), 200);
        boolean sawReportHide = false;
        for (var n : author.read("notices").path("items")) if (n.path("title").asText().contains("你的报告已被管理员隐藏")) sawReportHide = true;
        assertTrue(sawReportHide, "隐藏报告应给作者发‘报告’称谓的通知");

        // 隐藏内容后审计记录带 area/refState=HIDDEN，恢复后变 VISIBLE
        boolean auditHidden = false;
        for (var a : admin.read("admin/manage/audit?q=" + repId).path("items")) {
            if ("content".equals(a.path("area").asText()) && a.path("refId").asLong() == repId && "HIDDEN".equals(a.path("refState").asText())) auditHidden = true;
        }
        assertTrue(auditHidden, "审计记录应标注归属 content 与当前状态 HIDDEN");
        admin.request(post("/api/admin/manage/content/" + repId), Map.of("visibility", "VISIBLE"), 200);

        // 删除帖子：作者收到帖子删除通知，连带被删评论的作者也收到评论移除通知
        replier.request(post("/api/contributions"), Map.of("kind", "COMMENT", "parent", -postId, "body", "其他用户的评论"), 200);
        int beforeReplierUnread = replier.read("me").path("unread").asInt();
        admin.request(post("/api/admin/manage/content/" + postId), Map.of("visibility", "DELETED"), 200);
        assertEquals(0, storeCount("select count(*) from contribution where id=?", targetCid));
        boolean authorGotDelete = false;
        for (var n : author.read("notices").path("items")) if (n.path("title").asText().contains("你的帖子已被管理员删除") && n.path("body").asText().contains("焦点定位测试帖")) authorGotDelete = true;
        assertTrue(authorGotDelete, "删除帖子作者应收到通知");
        assertTrue(replier.read("me").path("unread").asInt() > beforeReplierUnread, "连带删除的评论作者也应收到通知");

        // 管理员删除自己发布的内容，同样收到通知
        int adminBefore = admin.read("me").path("unread").asInt();
        long selfPost = admin.request(post("/api/contributions"), Map.of("kind", "POST", "title", "管理员自测删除", "body", "正文"), 200).path("id").asLong();
        admin.request(post("/api/admin/manage/content/" + selfPost), Map.of("visibility", "DELETED"), 200);
        assertEquals(adminBefore + 1, admin.read("me").path("unread").asInt());
    }

    @Test void subscriptionRevisionClosureDeadLinkCleanupAndAuditRefExists() throws Exception {
        var admin = new Client(); var u1 = new Client(); var u2 = new Client();
        admin.login(true); u1.login(false); u2.login(false);
        long threat = db.queryForObject("select min(id) from tag where active and kind='威胁类型'", Long.class);
        u1.request(put("/api/subscriptions/" + threat), Map.of("follow", true), 200);

        var doc = mapper.createObjectNode().put("title", "订阅闭环测试事件").put("summary", "首版摘要").put("occurredOn", "2026-05-01");
        doc.putArray("tags").add(threat);
        doc.putArray("sources").addObject().put("name", "测试来源").put("url", "https://example.org/sub-test");
        long eid = admin.request(post("/api/admin/events"), Map.of("document", doc), 201).path("id").asLong();
        admin.request(post("/api/admin/events/" + eid + "/publish"), Map.of("rowVersion", 0), 200);
        long firstNoticeId = u1.read("notices").path("items").get(0).path("id").asLong();
        u1.request(post("/api/notices/0"), Map.of(), 200);
        assertEquals(0, u1.read("me").path("unread").asInt());

        // 另一个用户在首发后才订阅该标签，修订时也应首次收到通知
        u2.request(put("/api/subscriptions/" + threat), Map.of("follow", true), 200);
        var fresh = admin.read("admin/events/" + eid);
        ((ObjectNode) doc).put("summary", "修订后摘要");
        admin.request(patch("/api/admin/events/" + eid), Map.of("document", doc, "rowVersion", fresh.path("rowVersion").asInt(), "changeNote", "补充摘要"), 200);

        // u1 原通知记录不重复建行，而是复用原 id 重置为未读；u2 新增一条
        var u1Items = u1.read("notices").path("items");
        int u1MatchCount = 0; boolean u1ReUnread = false;
        for (var n : u1Items) if (n.path("eventId").asLong() == eid) {
            u1MatchCount++;
            if (n.path("id").asLong() == firstNoticeId && !n.path("seen").asBoolean()) u1ReUnread = true;
        }
        assertEquals(1, u1MatchCount, "同一用户对同一事件的通知不重复建行");
        assertTrue(u1ReUnread, "订阅事件修订后原通知应重新变为未读并复用原 ID");
        assertEquals(1, u1.read("me").path("unread").asInt());
        int u2MatchCount = 0;
        for (var n : u2.read("notices").path("items")) if (n.path("eventId").asLong() == eid) u2MatchCount++;
        assertEquals(1, u2MatchCount, "首发后才订阅的用户应在修订时收到首次通知");

        // 报告处理通知产生 link=/reports/{id}，报告隐藏后该链接自动置空避免 404
        long rid = u1.request(post("/api/contributions"), Map.of("kind", "REPORT", "title", "链接清理测试报告", "body", "正文"), 200).path("id").asLong();
        admin.request(post("/api/admin/reports/" + rid), Map.of("reason", "已核实处理"), 200);
        assertEquals(1, storeCount("select count(*) from user_message where link=?", "/reports/" + rid));
        admin.request(post("/api/admin/manage/content/" + rid), Map.of("visibility", "HIDDEN"), 200);
        assertEquals(0, storeCount("select count(*) from user_message where link=?", "/reports/" + rid), "报告隐藏后历史通知链接应清空避免打开 404");

        // 审计 refExists：被物理删除的内容对应审计记录标记 refExists=false
        long delPost = u1.request(post("/api/contributions"), Map.of("kind", "POST", "title", "审计已删定位测试", "body", "正文"), 200).path("id").asLong();
        admin.request(post("/api/admin/manage/content/" + delPost), Map.of("visibility", "HIDDEN"), 200);
        admin.request(post("/api/admin/manage/content/" + delPost), Map.of("visibility", "DELETED"), 200);
        boolean sawGoneAudit = false;
        for (var a : admin.read("admin/manage/audit?q=" + delPost).path("items")) {
            if ("content".equals(a.path("area").asText()) && a.path("refId").asLong() == delPost) {
                assertFalse(a.path("refExists").asBoolean(), "已删除目标的审计 refExists 应为 false");
                sawGoneAudit = true;
            }
        }
        assertTrue(sawGoneAudit, "审计中应能查到该已删内容的操作记录");
    }
}
