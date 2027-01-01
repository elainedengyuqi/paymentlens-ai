package com.paymentlens.demo;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Google Gemini Developer API generateContent text adapter.
 * No third-party SDK, server-side key only, no raw provider error leakage.
 * Model-produced text is validated by the same evidence/agenda rules as OpenAI.
 */
public final class GeminiGenerateContentClient implements LlmEvidenceAssistant.ModelClient {
    private static final String API_ROOT =
        "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final Set<String> SAFE_STATUS = Set.of(
        "RESOURCE_EXHAUSTED", "UNAUTHENTICATED", "PERMISSION_DENIED",
        "INVALID_ARGUMENT", "NOT_FOUND", "FAILED_PRECONDITION", "INTERNAL",
        "UNAVAILABLE", "DEADLINE_EXCEEDED");

    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10)).build();
    private final String key;
    private final String model;
    private final URI url;

    public GeminiGenerateContentClient(String key, String model) {
        this(key, model, URI.create(API_ROOT + model + ":generateContent"));
    }

    /** Explicit endpoint injection is package-only, exclusively for offline loopback tests. */
    GeminiGenerateContentClient(String key, String model, URI endpoint) {
        if (key == null || key.isBlank())
            throw new IllegalArgumentException("GEMINI_API_KEY required for Gemini");
        if (model == null || !model.matches("[A-Za-z0-9._-]{2,80}"))
            throw new IllegalArgumentException("Invalid GEMINI_MODEL");
        if (endpoint == null || !Set.of("https", "http").contains(endpoint.getScheme()))
            throw new IllegalArgumentException("Invalid Gemini endpoint");
        this.key = key;
        this.model = model;
        this.url = endpoint;
    }

    @Override public String complete(String instructions, String input)
        throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(url)
            .timeout(Duration.ofSeconds(60))
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", key)
            .POST(HttpRequest.BodyPublishers.ofString(
                requestBody(instructions, input), StandardCharsets.UTF_8))
            .build();
        // Google documents 503 UNAVAILABLE as temporary serving overload.
        // At most ONE retry per model call; all other errors (especially 429)
        // fail immediately. Never silently switch models or providers.
        for (int attempt = 1; attempt <= 2; attempt++) {
            HttpResponse<String> response = http.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 200) return outputText(response.body());
            if (response.statusCode() == 503 && attempt == 1) {
                System.err.println("Gemini HTTP 503 [UNAVAILABLE]: one bounded retry (attempt 2/2).");
                // Short jittered backoff avoids immediate synchronized retries.
                Thread.sleep(java.util.concurrent.ThreadLocalRandom.current()
                    .nextLong(700L, 1301L));
                continue;
            }
            throw apiError(response.statusCode(), response.body());
        }
        throw new IllegalStateException("Unreachable Gemini retry state");
    }

    static String requestBody(String instructions, String input) {
        if (instructions == null || input == null)
            throw new IllegalArgumentException("Missing model prompt");
        // Gemini: systemInstruction + contents + generationConfig.
        // No tools/code execution or remote grounding are enabled.
        return "{\"systemInstruction\":{\"parts\":[{\"text\":"
            + SimpleJson.quote(instructions)
            + "}]},\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":"
            + SimpleJson.quote(input)
            + "}]}],\"generationConfig\":{\"candidateCount\":1,"
            + "\"maxOutputTokens\":4096}}";
    }

    static String outputText(String json) throws IOException {
        Object raw;
        try { raw = SimpleJson.parse(json); }
        catch (RuntimeException failure) { throw new IOException("Malformed model JSON"); }
        if (!(raw instanceof Map<?,?> data)
            || !(data.get("candidates") instanceof List<?> candidates)
            || candidates.isEmpty()
            || !(candidates.get(0) instanceof Map<?,?> first))
            throw new IOException("Missing output_text");
        // Do not accept token-truncated, blocked, or otherwise incomplete answers.
        if (!"STOP".equals(first.get("finishReason")))
            throw new IOException("Incomplete model response");
        if (!(first.get("content") instanceof Map<?,?> content)
            || !(content.get("parts") instanceof List<?> parts))
            throw new IOException("Missing output_text");
        StringBuilder result = new StringBuilder();
        for (Object item : parts) {
            if (!(item instanceof Map<?,?> part)) continue;
            if (Boolean.TRUE.equals(part.get("thought"))) continue;
            if (part.get("text") instanceof String text) result.append(text);
        }
        if (result.isEmpty()) throw new IOException("Missing output_text");
        return result.toString();
    }

    /** Error status is allowlisted; never include free-form Google error messages. */
    static IOException apiError(int httpStatus, String body) {
        String category = "";
        try {
            Object parsed = SimpleJson.parse(body);
            if (parsed instanceof Map<?,?> top
                && top.get("error") instanceof Map<?,?> error
                && error.get("status") instanceof String status
                && SAFE_STATUS.contains(status)) category = status;
        } catch (RuntimeException ignored) {
            // Never include raw error responses in logs or returned messages.
        }
        return new IOException("Model endpoint HTTP " + httpStatus
            + (category.isEmpty() ? "" : " [" + category + "]"));
    }
}
