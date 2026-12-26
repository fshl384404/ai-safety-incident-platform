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
