package com.sejong.sjc_app.service.translation;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OpenAiNoticeTranslationClientTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AtomicReference<JsonNode> request = new AtomicReference<>();
    private final AtomicReference<String> authorization = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private HttpServer server;
    private String body;
    private int status = 200;
    private long delayMs;

    @BeforeEach
    void startServer() throws Exception {
        body = completed(Map.of("title", "Scholarship notice", "content", "Apply by October 20.\nRoom B201."));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/responses", exchange -> {
            calls.incrementAndGet();
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            request.set(mapper.readTree(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            try { Thread.sleep(delayMs); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
            byte[] response = body.getBytes(StandardCharsets.UTF_8);
            try {
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            } finally { exchange.close(); }
        });
        server.start();
    }

    @AfterEach
    void stopServer() { server.stop(0); }

    @Test
    void translatesUsingResponsesSchemaWithoutStoringProviderResponse() {
        String original = "10월 20일까지 신청\nB201";
        var translated = client(true, "unit-test-key", Duration.ofSeconds(3)).translate("장학 공지", original, "en");
        assertEquals("Scholarship notice", translated.title());
        assertEquals("Apply by October 20.\nRoom B201.", translated.content());
        assertEquals("Bearer unit-test-key", authorization.get());
        assertFalse(request.get().path("store").asBoolean());
        assertEquals("json_schema", request.get().path("text").path("format").path("type").asString());
        assertTrue(request.get().path("text").path("format").path("strict").asBoolean());
        assertEquals(original, mapper.readTree(request.get().path("input").asString()).path("content").asString());
        assertEquals(1, calls.get());
    }

    @Test
    void disabledOrMissingKeyNeverCallsProvider() {
        assertThrows(TranslationUnavailableException.class, () -> client(false, "unit-test-key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        assertThrows(TranslationUnavailableException.class, () -> client(true, "", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        assertEquals(0, calls.get());
    }

    @Test
    void unsupportedTargetNeverCallsProvider() {
        assertThrows(TranslationUnavailableException.class, () -> client(true, "unit-test-key", Duration.ofSeconds(1)).translate("제목", "본문", "fr"));
        assertEquals(0, calls.get());
    }

    @Test
    void malformedCredentialUsesSafeFailureWithoutSendingRequest() {
        assertThrows(TranslationUnavailableException.class, () -> client(true, "invalid\nkey", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        assertEquals(0, calls.get());
    }

    @Test
    void upstreamFailureIsNotRetriedAndDoesNotExposeResponseOrKey() {
        status = 429;
        body = "private-provider-details unit-test-key";
        var error = assertThrows(TranslationUnavailableException.class, () -> client(true, "unit-test-key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        assertFalse(error.getMessage().contains("unit-test-key"));
        assertFalse(error.getMessage().contains("private-provider-details"));
        assertNull(error.getCause());
        assertEquals(1, calls.get());
    }

    @Test
    void incompleteOrRefusedOutputIsNeverAcceptedAsTranslation() {
        body = "{\"status\":\"incomplete\",\"output\":[]}";
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        body = mapper.writeValueAsString(Map.of("status", "completed", "output", List.of(Map.of("type", "message", "content", List.of(Map.of("type", "refusal", "refusal", "No"))))));
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
    }

    @Test
    void malformedJsonMissingFieldsAndBlankContentAreRejected() {
        body = "not-json";
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        body = completed(Map.of("title", "Title"));
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
        body = completed(Map.of("title", "Title", "content", " "));
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofSeconds(1)).translate("제목", "본문", "en"));
    }

    @Test
    void totalCallTimeoutBoundsProviderWait() {
        delayMs = 500;
        assertThrows(TranslationUnavailableException.class, () -> client(true, "key", Duration.ofMillis(100)).translate("제목", "본문", "en"));
    }

    private OpenAiNoticeTranslationClient client(boolean enabled, String key, Duration timeout) {
        return new OpenAiNoticeTranslationClient(enabled, key, "gpt-4.1-mini",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/responses", timeout, 4096);
    }

    private String completed(Map<String, String> translation) {
        return mapper.writeValueAsString(Map.of("status", "completed", "output", List.of(
                Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", mapper.writeValueAsString(translation)))))));
    }
}
