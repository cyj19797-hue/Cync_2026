package com.sejong.sjc_app.service.translation;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** OpenAI is called only by the backend. No SDK, Python server, or client-side key is needed. */
@Component
@ConditionalOnProperty(name = "cync.translation.provider", havingValue = "openai", matchIfMissing = true)
public class OpenAiNoticeTranslationClient implements NoticeTranslationClient {
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final String RESPONSES_URL = "https://api.openai.com/v1/responses";
    private static final int MAX_RESPONSE_BYTES = 256_000;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final boolean enabled;
    private final String apiKey;
    private final String model;
    private final String endpoint;
    private final int maxOutputTokens;
    private final OkHttpClient http;

    @Autowired
    public OpenAiNoticeTranslationClient(
            @Value("${cync.translation.enabled:${AI_TRANSLATION_ENABLED:false}}") boolean enabled,
            @Value("${cync.translation.api-key:${OPENAI_API_KEY:}}") String apiKey,
            @Value("${cync.translation.model:${OPENAI_TRANSLATION_MODEL:gpt-4.1-mini}}") String model,
            @Value("${cync.translation.timeout-ms:${AI_TRANSLATION_TIMEOUT_MS:20000}}") long timeoutMs,
            @Value("${cync.translation.max-output-tokens:${AI_TRANSLATION_MAX_OUTPUT_TOKENS:4096}}") int maxOutputTokens) {
        this(enabled, apiKey, model, RESPONSES_URL, Duration.ofMillis(timeoutMs), maxOutputTokens);
    }

    // Endpoint injection stays package-private for tests; production sends credentials only to OpenAI.
    OpenAiNoticeTranslationClient(boolean enabled, String apiKey, String model, String endpoint,
                                 Duration timeout, int maxOutputTokens) {
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(60)) > 0) {
            throw new IllegalArgumentException("Translation timeout must be between 1 and 60000 ms");
        }
        if (maxOutputTokens < 256 || maxOutputTokens > 8192) {
            throw new IllegalArgumentException("Translation output token limit must be between 256 and 8192");
        }
        this.enabled = enabled;
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.endpoint = endpoint;
        this.maxOutputTokens = maxOutputTokens;
        this.http = new OkHttpClient.Builder()
                .callTimeout(timeout)
                .connectTimeout(timeout.compareTo(Duration.ofSeconds(5)) > 0 ? Duration.ofSeconds(5) : timeout)
                .readTimeout(timeout)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    @Override
    public Translation translate(String title, String content, String targetLanguage) {
        if (!enabled || apiKey.isBlank() || model == null || model.isBlank()) {
            throw new TranslationUnavailableException("Translation is not configured");
        }
        if (!"en".equals(targetLanguage)) {
            throw new TranslationUnavailableException("Unsupported translation language");
        }
        try {
            Map<String, Object> payload = Map.of(
                    "model", model, "store", false, "max_output_tokens", maxOutputTokens,
                    "instructions", NoticeTranslationFormat.INSTRUCTIONS,
                    "input", NoticeTranslationFormat.input(mapper, title, content),
                    "text", Map.of("format", Map.of("type", "json_schema", "name", "notice_translation",
                            "strict", true, "schema", NoticeTranslationFormat.SCHEMA)));
            Request request = new Request.Builder().url(endpoint)
                    .header("Authorization", "Bearer " + apiKey)
                    .post(RequestBody.create(mapper.writeValueAsString(payload), JSON)).build();

            try (Response response = http.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new TranslationUnavailableException("Translation provider is unavailable");
                }
                byte[] bytes = response.body().byteStream().readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new TranslationUnavailableException("Translation provider response is too large");
                }
                return parseResponse(new String(bytes, StandardCharsets.UTF_8), title, content);
            }
        } catch (TranslationUnavailableException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            // Do not propagate provider text, request details, keys, or potentially sensitive notice text.
            throw new TranslationUnavailableException("Translation request failed");
        }
    }

    private Translation parseResponse(String json, String originalTitle, String originalContent) {
        JsonNode response = mapper.readTree(json);
        if (!"completed".equals(response.path("status").asString()) || !response.path("output").isArray()) {
            throw new TranslationUnavailableException("Translation provider response is incomplete");
        }
        StringBuilder output = new StringBuilder();
        for (JsonNode item : response.path("output")) {
            if (!"message".equals(item.path("type").asString())) continue;
            for (JsonNode part : item.path("content")) {
                if ("refusal".equals(part.path("type").asString())) {
                    throw new TranslationUnavailableException("Translation provider declined the request");
                }
                if ("output_text".equals(part.path("type").asString())) {
                    output.append(part.path("text").asString());
                }
            }
        }
        return NoticeTranslationFormat.parse(mapper, output.toString(), originalTitle, originalContent);
    }
}
