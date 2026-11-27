package com.sejong.sjc_app.service.translation;

import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public final class GeminiTextClient {
    static final HttpUrl MODELS_URL = HttpUrl.get("https://generativelanguage.googleapis.com/v1beta/models/");
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final int MAX_RESPONSE_BYTES = 256_000;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final String apiKey;
    private final HttpUrl url;
    private final int maxOutputTokens;
    private final OkHttpClient http;

    public GeminiTextClient(String apiKey, String model, Duration timeout, int maxOutputTokens) {
        this(apiKey, model, MODELS_URL, timeout, maxOutputTokens);
    }

    GeminiTextClient(String apiKey, String model, HttpUrl modelsUrl, Duration timeout, int maxOutputTokens) {
        if (timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(60)) > 0) {
            throw new IllegalArgumentException("Gemini timeout must be between 1 and 60000 ms");
        }
        if (maxOutputTokens < 256 || maxOutputTokens > 8192) {
            throw new IllegalArgumentException("Gemini output token limit must be between 256 and 8192");
        }
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        String modelName = model == null ? "" : model.trim();
        this.url = modelName.isEmpty() ? null : modelsUrl.newBuilder().addPathSegment(modelName + ":generateContent").build();
        this.maxOutputTokens = maxOutputTokens;
        this.http = new OkHttpClient.Builder()
                .callTimeout(timeout)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .build();
    }

    public String generate(String instructions, String input, Map<String, Object> schema) {
        if (apiKey.isBlank() || url == null) {
            throw new UnavailableException("Gemini is not configured");
        }
        try {
            Map<String, Object> payload = Map.of(
                    "systemInstruction", textParts(instructions),
                    "contents", List.of(textParts(input)),
                    "generationConfig", Map.of(
                            "maxOutputTokens", maxOutputTokens,
                            "responseMimeType", "application/json",
                            "responseJsonSchema", schema));
            Request request = new Request.Builder().url(url)
                    .header("x-goog-api-key", apiKey)
                    .post(RequestBody.create(mapper.writeValueAsString(payload), JSON)).build();

            try (Response response = http.newCall(request).execute()) {
                if (!response.isSuccessful() || response.body() == null) {
                    throw new UnavailableException("Gemini request was rejected");
                }
                byte[] bytes = response.body().byteStream().readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) {
                    throw new UnavailableException("Gemini response is too large");
                }
                JsonNode candidate = mapper.readTree(new String(bytes, StandardCharsets.UTF_8)).path("candidates").path(0);
                if (!"STOP".equals(candidate.path("finishReason").asString())) {
                    throw new UnavailableException("Gemini response is incomplete");
                }
                StringBuilder output = new StringBuilder();
                for (JsonNode part : candidate.path("content").path("parts")) {
                    if (!part.path("thought").asBoolean() && part.path("text").isString()) {
                        output.append(part.path("text").asString());
                    }
                }
                return output.toString();
            }
        } catch (UnavailableException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new UnavailableException("Gemini request failed");
        }
    }

    private static Map<String, Object> textParts(String text) {
        return Map.of("parts", List.of(Map.of("text", text)));
    }

    public static final class UnavailableException extends RuntimeException {
        private UnavailableException(String message) {
            super(message);
        }
    }
}
