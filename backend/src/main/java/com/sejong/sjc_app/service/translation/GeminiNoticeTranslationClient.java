package com.sejong.sjc_app.service.translation;

import okhttp3.HttpUrl;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;

@Component
@ConditionalOnProperty(name = "cync.translation.provider", havingValue = "gemini")
public class GeminiNoticeTranslationClient implements NoticeTranslationClient {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final boolean enabled;
    private final GeminiTextClient gemini;

    @Autowired
    public GeminiNoticeTranslationClient(
            @Value("${cync.translation.enabled:${AI_TRANSLATION_ENABLED:false}}") boolean enabled,
            @Value("${cync.translation.gemini-api-key:${GEMINI_API_KEY:}}") String apiKey,
            @Value("${cync.translation.gemini-model:${GEMINI_TRANSLATION_MODEL:gemini-3.5-flash-lite}}") String model,
            @Value("${cync.translation.timeout-ms:${AI_TRANSLATION_TIMEOUT_MS:20000}}") long timeoutMs,
            @Value("${cync.translation.max-output-tokens:${AI_TRANSLATION_MAX_OUTPUT_TOKENS:4096}}") int maxOutputTokens) {
        this(enabled, apiKey, model, GeminiTextClient.MODELS_URL, Duration.ofMillis(timeoutMs), maxOutputTokens);
    }

    GeminiNoticeTranslationClient(boolean enabled, String apiKey, String model, HttpUrl modelsUrl,
                                Duration timeout, int maxOutputTokens) {
        this.enabled = enabled;
        this.gemini = new GeminiTextClient(apiKey, model, modelsUrl, timeout, maxOutputTokens);
    }

    @Override
    public Translation translate(String title, String content, String targetLanguage) {
        if (!enabled) {
            throw new TranslationUnavailableException("Translation is not configured");
        }
        if (!"en".equals(targetLanguage)) {
            throw new TranslationUnavailableException("Unsupported translation language");
        }
        try {
            String output = gemini.generate(NoticeTranslationFormat.INSTRUCTIONS,
                    NoticeTranslationFormat.input(mapper, title, content), NoticeTranslationFormat.SCHEMA);
            return NoticeTranslationFormat.parse(mapper, output, title, content);
        } catch (GeminiTextClient.UnavailableException exception) {
            throw new TranslationUnavailableException("Translation provider is unavailable");
        } catch (TranslationUnavailableException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new TranslationUnavailableException("Translation request failed");
        }
    }
}
