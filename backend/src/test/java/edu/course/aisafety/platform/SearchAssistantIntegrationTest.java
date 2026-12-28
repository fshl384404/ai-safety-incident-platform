package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"AI_BASE_URL=", "AI_MODEL=", "AI_API_KEY="})
@AutoConfigureMockMvc
@Transactional
class SearchAssistantIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired JdbcTemplate db;
    @Autowired Store store;

    @org.junit.jupiter.api.BeforeEach
    void clearCachesBetweenTests(@Autowired org.springframework.cache.CacheManager cacheManager) {
        cacheManager.getCacheNames().forEach(name -> cacheManager.getCache(name).clear());
    }

    @Test
    void publicSearchFindsVagueDescriptionAndReturnsOnlyVisibleRelatedContent() throws Exception {
        long eventId = insertNavigationEvent();
        Long author = db.queryForObject("select id from app_user order by id limit 1", Long.class);
        db.update("insert into contribution(author,kind,event_id,title,body,visibility) values(?,'POST',?,?,?,'VISIBLE')",
            author, eventId, "导航助手讨论", "社区讨论正文");
        db.update("insert into contribution(author,kind,event_id,title,body,visibility) values(?,'POST',?,?,?,'HIDDEN')",
            author, eventId, "内部讨论", "不应出现在助手结果中的内容");
        long reportId = store.insert("insert into contribution(author,kind,title,body,visibility) values(?,'REPORT',?,?, 'VISIBLE')",
            author, "导航助手用户报告", "公开来源指出导航路线存在错误");
        db.update("insert into report_event(report_id,event_id) values(?,?)", reportId, eventId);

        var sessionResult = mvc.perform(get("/api/session")).andReturn();
        MockHttpSession session = (MockHttpSession) sessionResult.getRequest().getSession(false);
        String csrf = mapper.readTree(sessionResult.getResponse().getContentAsString()).path("csrf").asText();
        var searchResponse = mvc.perform(post("/api/search-assistant")
            .session(session).header("X-CSRF-TOKEN", csrf)
            .contentType("application/json")
            .content("{\"query\":\"前年有一个导航助手引发的事故\"}"))
            .andReturn().getResponse();
        assertEquals(200, searchResponse.getStatus(), searchResponse.getContentAsString());
        JsonNode result = mapper.readTree(searchResponse.getContentAsString());

        assertFalse(result.path("aiAvailable").asBoolean());
        JsonNode matching = null;
        for (JsonNode event : result.path("events")) if (event.path("id").asLong() == eventId) matching = event;
        assertNotNull(matching);
        assertEquals(2, matching.path("related").size());
        assertTrue(matching.path("related").findValuesAsText("kind").containsAll(List.of("POST", "REPORT")));
        assertFalse(matching.path("related").toString().contains("内部讨论"));
    }

    @Test
    void configuredOpenAiCompatibleModelWritesSummaryInOneCall() throws Exception {
        long eventId = insertNavigationEvent();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var authorization = new java.util.concurrent.atomic.AtomicReference<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            calls.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            String content = "你要找的可能是事件 " + eventId + "，记录提到了导航助手。";
            byte[] body = mapper.writeValueAsBytes(Map.of("choices", List.of(Map.of("message", Map.of("content", content)))));
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            var assistant = new SearchAssistant(db, mapper,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "qwen3.7-flash", "test-key");
            JsonNode result = mapper.valueToTree(assistant.search(mapper.readTree("{\"query\":\"前年有一个导航助手引发的事故\"}")));
            assertTrue(result.path("aiAvailable").asBoolean());
            assertTrue(result.path("summaryGenerated").asBoolean());
            assertTrue(result.path("summary").asText().contains("可能是"));
            assertEquals(eventId, result.path("events").get(0).path("id").asLong());
            assertEquals("Bearer test-key", authorization.get());
            assertEquals(1, calls.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void sseStreamEndpointPushesMetaThenDoneWhenAiDisabled() throws Exception {
        var sessionResult = mvc.perform(get("/api/session")).andReturn();
        MockHttpSession session = (MockHttpSession) sessionResult.getRequest().getSession(false);
        String csrf = mapper.readTree(sessionResult.getResponse().getContentAsString()).path("csrf").asText();

        var started = mvc.perform(post("/api/search-assistant/stream")
            .session(session).header("X-CSRF-TOKEN", csrf)
            .contentType("application/json")
            .content("{\"query\":\"前年导航助手\"}"))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.request().asyncStarted())
            .andReturn();
        var finished = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch(started))
            .andReturn();
        String body = new String(finished.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(200, finished.getResponse().getStatus(), body);
        int metaIndex = body.indexOf("event:meta"), doneIndex = body.indexOf("event:done");
        assertTrue(metaIndex >= 0 && doneIndex > metaIndex, "SSE 应先推 meta 再推 done，实际：" + body);
        String metaData = body.substring(body.indexOf("data:", metaIndex) + 5, body.indexOf("\n\n", metaIndex)).strip();
        JsonNode metaJson = mapper.readTree(metaData);
        assertTrue(metaJson.path("events").size() > 0, "meta 事件应携带已提交的候选事件");
    }

    private long insertNavigationEvent() {
        String document = "{\"titleZh\":\"导航助手测试事件\",\"summaryZh\":\"某导航助手在道路指引中提供错误信息\",\"tags\":[],\"sources\":[]}";
        return store.insert("""
            insert into incident(title,summary,occurred_on,published_at,status,document)
            values(?,?,?,?,?,?)
            """, "Navigation assistant test incident", "Navigation assistant gave incorrect road directions",
            LocalDate.of(2024, 5, 12), java.sql.Timestamp.valueOf("2024-06-01 00:00:00"), "PUBLISHED", document);
    }
}
