package com.paymentlens.demo;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Full local HTTP transport test: no Gemini/OpenAI key or network usage. */
public final class GeminiGenerateContentClientTest {
    private GeminiGenerateContentClientTest() {}

    public static void main(String[] args) throws Exception {
        providerSelection();
        parsingAndFailures();
        localHttpContract();
        transient503RetryContract();
        System.out.println("PASS Gemini/OpenAI selection, safe Gemini responses, 503 retry and local HTTP request");
    }

    private static void providerSelection() {
        Map<String,String> gemini = Map.of(
            "PAYMENTLENS_LLM_PROVIDER", "gemini",
            "GEMINI_API_KEY", "test-only-key",
            "OPENAI_API_KEY", "unused-test-key",
            "OPENAI_MODEL", "unused-openai-model");
        var selected = ModelProvider.fromEnvironment(gemini);
        check(selected.provider().equals("gemini")
            && selected.model().equals("gemini-3.8-flash")
            && selected.client() instanceof GeminiGenerateContentClient,
            "Gemini provider must take precedence when selected");
        var custom = ModelProvider.fromEnvironment(Map.of(
            "PAYMENTLENS_LLM_PROVIDER", "GeMiNi",
            "GEMINI_API_KEY", "test-key",
            "GEMINI_MODEL", "gemini-custom"));
        check(custom.model().equals("gemini-custom"), "Custom Gemini model ignored");
        var openai = ModelProvider.fromEnvironment(Map.of(
            "OPENAI_API_KEY", "test-key", "OPENAI_MODEL", "gpt-sample"));
        check(openai.provider().equals("openai")
            && openai.client() instanceof LlmEvidenceAssistant.OpenAiResponsesClient,
            "Default OpenAI provider regression");
        check(!ModelProvider.isConfigured(Map.of(
            "PAYMENTLENS_LLM_PROVIDER","gemini","OPENAI_API_KEY","another-key")),
            "Gemini cannot use OpenAI API key");
        check(!ModelProvider.isConfigured(Map.of(
            "PAYMENTLENS_LLM_PROVIDER","invalid","GEMINI_API_KEY","anything")),
            "Unsupported provider must fail closed");
        check(!ModelProvider.isConfigured(Map.of(
            "PAYMENTLENS_LLM_PROVIDER","gemini","GEMINI_API_KEY","k",
            "GEMINI_MODEL","model/name")),
            "Invalid model names cannot alter request URL path");
    }

    private static void parsingAndFailures() throws Exception {
        String payload = GeminiGenerateContentClient.requestBody(
            "Pick one | action\nDon't assume deployment", "Find cityCode \"source\"");
        Object body = SimpleJson.parse(payload);
        check(body instanceof Map<?,?>, "Invalid Gemini request JSON");
        check(payload.contains("systemInstruction") && payload.contains("contents")
            && payload.contains("maxOutputTokens") && !payload.contains("test-only-key")
            && !payload.contains("OPENAI_API_KEY"), "Request contract or secrets leak");
        String success = "{\"candidates\":[{\"finishReason\":\"STOP\","
            + "\"content\":{\"parts\":[{\"thought\":true,\"text\":\"internal\"},"
            + "{\"text\":\"INVESTIGATE_INPUT|E1|Check exact-symbol city provenance\"}]}}]}";
        check(GeminiGenerateContentClient.outputText(success)
            .equals("INVESTIGATE_INPUT|E1|Check exact-symbol city provenance"),
            "Only user-visible Gemini text should be returned");
        expectIOException(() -> GeminiGenerateContentClient.outputText(
            "{\"candidates\":[{\"finishReason\":\"MAX_TOKENS\","
            + "\"content\":{\"parts\":[{\"text\":\"FINISH|-|Untrusted\"}]}}]}"),
            "Truncated output cannot be counted as an agent action");
        expectIOException(() -> GeminiGenerateContentClient.outputText(
            "{\"promptFeedback\":{\"blockReason\":\"SAFETY\"}}"),
            "Blocked responses cannot turn into a verified statement");
        expectIOException(() -> GeminiGenerateContentClient.outputText("bad-json"),
            "Malformed model JSON must be rejected");

        String quota = GeminiGenerateContentClient.apiError(429,
            "{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\","
            + "\"message\":\"SECRET RAW SERVER BODY\"}}").getMessage();
        check(quota.equals("Model endpoint HTTP 429 [RESOURCE_EXHAUSTED]")
            && !quota.contains("SECRET"),
            "Only allowlisted quota category may be reported");
        check(GeminiGenerateContentClient.apiError(403,
            "{\"error\":{\"status\":\"UNEXPECTED_RAW_STATUS\"}}").getMessage()
            .equals("Model endpoint HTTP 403"), "Unknown status must be hidden");
    }

    private static void localHttpContract() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
            InetAddress.getLoopbackAddress(), 0), 0);
        AtomicInteger count = new AtomicInteger();
        server.createContext("/models/gemini-test:generateContent", exchange -> {
            int number = count.incrementAndGet();
            byte[] request = exchange.getRequestBody().readAllBytes();
            String content = new String(request, StandardCharsets.UTF_8);
            check("POST".equals(exchange.getRequestMethod()), "Must use POST");
            check("test-key".equals(exchange.getRequestHeaders().getFirst("x-goog-api-key")),
                "Gemini key must be in server-side header");
            check(content.contains("systemInstruction") && content.contains("contents"),
                "Expected Gemini request structure missing");
            String response = number == 1
                ? "{\"candidates\":[{\"finishReason\":\"STOP\","
                    + "\"content\":{\"parts\":[{\"text\":\"DISCOVER_ENTRIES|-|Start\"}]}}]}"
                : "{\"error\":{\"status\":\"RESOURCE_EXHAUSTED\","
                    + "\"message\":\"private server error\"}}";
            byte[] data = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type","application/json");
            exchange.sendResponseHeaders(number == 1 ? 200 : 429, data.length);
            try (var out = exchange.getResponseBody()) { out.write(data); }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort()
                + "/models/gemini-test:generateContent";
            var client = new GeminiGenerateContentClient("test-key",
                "gemini-test", URI.create(url));
            check(client.complete("Choose action", "Source requirement")
                .equals("DISCOVER_ENTRIES|-|Start"),
                "Gemini transport did not extract a valid completion");
            expectIOException(() -> client.complete("Choose action", "Source requirement"),
                "HTTP 429 must stop without automatic paid requests");
            check(count.get() == 2, "Unexpected network retries");
        } finally {
            server.stop(0);
        }
    }

    /** 503 is retried at most once; two repeated 503s fail without a third request. */
    private static void transient503RetryContract() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(
            InetAddress.getLoopbackAddress(), 0), 0);
        AtomicInteger recoveredCalls = new AtomicInteger();
        AtomicInteger failedCalls = new AtomicInteger();
        server.createContext("/recover", exchange -> {
            int count = recoveredCalls.incrementAndGet();
            String body = count == 1
                ? "{\"error\":{\"status\":\"UNAVAILABLE\",\"message\":\"do not expose\"}}"
                : "{\"candidates\":[{\"finishReason\":\"STOP\","
                    + "\"content\":{\"parts\":[{\"text\":\"DISCOVER_ENTRIES|-|Start\"}]}}]}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(count == 1 ? 503 : 200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.createContext("/fail", exchange -> {
            failedCalls.incrementAndGet();
            byte[] bytes = "{\"error\":{\"status\":\"UNAVAILABLE\"}}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(503, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            var recovered = new GeminiGenerateContentClient("test-key",
                "gemini-test", URI.create(base + "/recover"));
            check(recovered.complete("Choose action", "source facts")
                .equals("DISCOVER_ENTRIES|-|Start"),
                "One bounded 503 retry should recover when capacity returns");
            check(recoveredCalls.get() == 2, "Expected exactly two requests on 503 recovery");
            var failed = new GeminiGenerateContentClient("test-key",
                "gemini-test", URI.create(base + "/fail"));
            try {
                failed.complete("Choose action", "source facts");
                throw new AssertionError("Repeated 503 must not be treated as successful");
            } catch (IOException expected) {
                check("Model endpoint HTTP 503 [UNAVAILABLE]".equals(expected.getMessage()),
                    "Safe 503 category must be preserved");
            }
            check(failedCalls.get() == 2, "Repeated 503 must stop after one retry");
        } finally {
            server.stop(0);
        }
    }

    @FunctionalInterface interface Fallible { void run() throws Exception; }
    private static void expectIOException(Fallible action, String message) throws Exception {
        try { action.run(); throw new AssertionError(message); }
        catch (IOException expected) { /* caller checks exact class only */ }
    }
    private static void check(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
