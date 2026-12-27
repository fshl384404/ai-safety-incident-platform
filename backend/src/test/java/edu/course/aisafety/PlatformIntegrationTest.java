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
    @Value("${ADMIN_PASSWORD:LocalDemo2026!}") String password;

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
        assertEquals(1,notices.path("total").asInt());
        assertTrue(notices.at("/items/0/matched").asText().contains("、"));
        u.request(post("/api/notices/0"),Map.of(),200);
        assertEquals(0,u.read("me").path("unread").asInt());
        a.request(post(admin+"/archive"),Map.of("reason","撤回","rowVersion",5),200);
        guest.request(get("/api/"+detail),null,404);
        a.request(post(admin+"/reopen"),Map.of("reason","确认","rowVersion",6),200);
        assertEquals(1,u.read("notices").path("total").asInt());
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

    @Test void publicStatisticsMatchCatalog() throws Exception {
        var guest=new Client();
        var stats=guest.read("statistics");
        int total=guest.read("events?size=1").path("total").asInt();
        assertEquals(total,stats.at("/overview/totalEvents").asInt(-1));
        assertTrue(stats.at("/overview/totalTags").asInt()>0);
        assertTrue(stats.at("/overview/totalSources").asInt(-1)>0);
        int reading=stats.at("/overview/withReading").asInt(-1);
        assertTrue(reading>=0 && reading<=total);
        for(String key:List.of("threats","vendors","models","years")){
            var first=stats.path(key).get(0);
            String filter=key.equals("years")?"year="+first.path("label").asInt():"tagId="+first.path("id").asLong();
            assertEquals(guest.read("events?size=1&"+filter).path("total"),first.path("total"));
        }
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
}
