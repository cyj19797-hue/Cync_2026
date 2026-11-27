package com.sejong.sjc_app.service.translation;

import com.sun.net.httpserver.HttpServer;
import okhttp3.HttpUrl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class GeminiNoticeTranslationClientTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private final AtomicReference<String> apiKey = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private int status = 200;
    private String body = """
            {"candidates":[{"finishReason":"STOP","content":{"parts":[
              {"thought":true,"text":"A thought to exclude"},
              {"text":"{\\"title\\":\\"Library hours\\",\\"content\\":\\"Open until 6 PM.\\"}"}
            ]}}]}
            """;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/test-model:generateContent", exchange -> {
            calls.incrementAndGet();
            apiKey.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            request.set(mapper.readTree(exchange.getRequestBody().readAllBytes()));
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsTheKeyInTheGeminiHeaderAndParsesStructuredTranslation() {
        var translated = client(true, "test-key").translate("도서관 안내", "오후 6시까지 운영합니다.", "en");

        assertEquals(new NoticeTranslationClient.Translation("Library hours", "Open until 6 PM."), translated);
        assertEquals("test-key", apiKey.get());
        assertNull(authorization.get());
        JsonNode config = request.get().path("generationConfig");
        assertEquals("application/json", config.path("responseMimeType").asString());
        assertEquals("object", config.path("responseJsonSchema").path("type").asString());
        JsonNode input = request.get().path("contents").path(0).path("parts").path(0);
        assertEquals("도서관 안내", mapper.readTree(input.path("text").asString()).path("title").asString());
    }

    @Test
    void skipsProviderWhenDisabledOrMissingTheKey() {
        assertThrows(TranslationUnavailableException.class, () -> client(false, "test-key").translate("제목", "본문", "en"));
        assertThrows(TranslationUnavailableException.class, () -> client(true, "").translate("제목", "본문", "en"));
        assertEquals(0, calls.get());
    }

    @Test
    void rejectsIncompleteOrFailedProviderResponses() {
        body = "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\"}]}";
        assertThrows(TranslationUnavailableException.class, () -> client(true, "test-key").translate("제목", "본문", "en"));

        status = 429;
        body = "test-key and private provider details";
        var error = assertThrows(TranslationUnavailableException.class,
                () -> client(true, "test-key").translate("제목", "본문", "en"));
        assertEquals("Translation provider is unavailable", error.getMessage());
        assertNull(error.getCause());
        assertEquals(2, calls.get());
    }

    private GeminiNoticeTranslationClient client(boolean enabled, String key) {
        HttpUrl url = HttpUrl.get("http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta/models/");
        return new GeminiNoticeTranslationClient(enabled, key, "test-model", url, Duration.ofSeconds(3), 4096);
    }
}
