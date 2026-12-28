package edu.course.aisafety.platform;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchAssistantTest {
    @Test
    void relativeYearUsesTheCurrentCalendarYear() {
        var range = SearchAssistant.resolveDates("前年有一个导航助手引发的事故", LocalDate.of(2026, 12, 25));

        assertEquals(LocalDate.of(2024, 1, 1), range.from());
        assertEquals(LocalDate.of(2025, 1, 1), range.toExclusive());
    }

    @Test
    void currentAndPreviousYearAreResolved() {
        assertEquals(LocalDate.of(2026, 1, 1), SearchAssistant.resolveDates("今年的事件", LocalDate.of(2026, 12, 25)).from());
        assertEquals(LocalDate.of(2025, 1, 1), SearchAssistant.resolveDates("去年发生的事件", LocalDate.of(2026, 12, 25)).from());
        assertEquals(LocalDate.of(2022, 1, 1), SearchAssistant.resolveDates("2022年的事件", LocalDate.of(2026, 12, 25)).from());
    }

    @Test
    void localFallbackKeepsTheUsefulPartOfAVagueDescription() {
        var terms = SearchAssistant.localTerms("前年有一个导航助手引发的事故");

        assertTrue(terms.contains("导航助手"));
        assertTrue(terms.contains("导航应用"));
        assertTrue(terms.size() <= 4);
    }

    @Test
    void chineseNarrativeSentenceExtractsKeywordsInsteadOfWholeSentence() {
        var terms = SearchAssistant.localTerms("导航助手把车开进沟里");
        assertTrue(terms.contains("导航助手"), "应提取核心领域词，实际：" + terms);
        assertFalse(terms.contains("导航助手把车开进沟里"), "不应把整句作为单个检索词");
        assertTrue(terms.size() <= 4);

        var productTerms = SearchAssistant.localTerms("Copilot 泄露代码");
        assertTrue(productTerms.contains("Copilot"));
        assertTrue(productTerms.contains("泄露代码"));
    }

    @Test
    void streamingModelCallEmitsTokensProgressivelyFromSseLines() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"你要找的\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"可能是\"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\" #1369\"}}]}\n\n"
                + "data: [DONE]\n\n";
            byte[] body = sse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) {
                for (byte b : body) {
                    output.write(b);
                    output.flush();
                    try { Thread.sleep(2); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                }
            }
        });
        server.start();
        try {
            var assistant = new SearchAssistant(new JdbcTemplate(), mapper,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "qwen3.7-flash", "test-key");
            var chunks = new java.util.ArrayList<String>();
            String full = assistant.callModelStream("系统", "用户", new java.util.concurrent.atomic.AtomicBoolean(false), chunks::add);
            assertEquals(3, chunks.size(), "SSE delta 应按分片回调而不是整段返回");
            assertEquals("你要找的", chunks.get(0));
            assertEquals("你要找的可能是 #1369", full);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void compatibleApiUsesConfiguredModelBearerKeyAndDisablesThinking() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        AtomicReference<String> requestBody = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body = "{\"choices\":[{\"message\":{\"content\":\"简要总结\"}}]}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            var assistant = new SearchAssistant(new JdbcTemplate(), mapper,
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "qwen3.7-flash", "test-key");
            assertEquals("简要总结", assistant.callModel("系统要求", "用户问题"));
            assertEquals("Bearer test-key", authorization.get());
            JsonNode payload = mapper.readTree(requestBody.get());
            assertEquals("qwen3.7-flash", payload.path("model").asText());
            assertFalse(payload.path("enable_thinking").asBoolean(true));
        } finally {
            server.stop(0);
        }
    }
}
