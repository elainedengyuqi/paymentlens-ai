package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.RequirementImpactAnalyzer.Outcome;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Local-only UI. Runs existing Java analysis against the fictional demo
 * repositories. Optional LLM interpretation requires explicit opt-in and a key.\n * This is not a hosted or multi-tenant service.
 */
public final class PaymentLensWebServer {
    private static final int MAX_INPUT_BYTES = 8_192;
    private static final Path HTML = Path.of("web", "index.html");
    private static final Path REPORT_JS = Path.of("web", "report.js");

    private PaymentLensWebServer() {}

    public static void main(String[] args) throws IOException {
        int port = args.length == 0 ? 8080 : Integer.parseInt(args[0]);
        HttpServer server = createServer(port);
        server.start();
        System.out.println("PaymentLens UI available at http://127.0.0.1:" + server.getAddress().getPort());
        System.out.println("Use Ctrl+C to stop the server.");
    }

    /** Package-visible for local HTTP integration tests. */
    static HttpServer createServer(int port) throws IOException {
        if (!Files.isRegularFile(HTML) || !Files.isRegularFile(REPORT_JS)) {
            throw new IOException("Missing web/index.html. Run from the repository root.");
        }
        // Analyze once per server start; requests never alter or execute repository code.
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        GraphAnalysis graph = new DependencyGraphBuilder().analyze(Path.of("repositories"));
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.createContext("/", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain", "Method not allowed");
                return;
            }
            String path = exchange.getRequestURI().getPath();
            if ("/report.js".equals(path)) {
                send(exchange, 200, "application/javascript", Files.readString(REPORT_JS, StandardCharsets.UTF_8));
            } else if ("/".equals(path)) {
                send(exchange, 200, "text/html", Files.readString(HTML, StandardCharsets.UTF_8));
            } else {
                send(exchange, 404, "text/plain", "Not found");
            }
        });
        server.createContext("/health", exchange -> {
            if (!"GET".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain", "Method not allowed");
                return;
            }
            send(exchange, 200, "text/plain", "ready");
        });
        server.createContext("/api/ai-explain", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain", "Method not allowed");
                return;
            }
            // This endpoint is opt-in; a browser click alone never enables transmission.
            if (!"true".equalsIgnoreCase(System.getenv("PAYMENTLENS_LLM_ENABLED"))
                    || System.getenv("OPENAI_API_KEY") == null
                    || System.getenv("OPENAI_API_KEY").isBlank()) {
                send(exchange, 503, "text/plain",
                    "AI interpretation is disabled. Configure the server explicitly before use.");
                return;
            }
            byte[] data = exchange.getRequestBody().readNBytes(MAX_INPUT_BYTES + 1);
            if (data.length > MAX_INPUT_BYTES) {
                send(exchange, 413, "text/plain", "Requirement exceeds 8192 bytes.");
                return;
            }
            String requirement = new String(data, StandardCharsets.UTF_8).trim();
            if (requirement.isBlank() || requirement.length() > 4000) {
                send(exchange, 400, "text/plain", "Enter a requirement of at most 4000 characters.");
                return;
            }
            try {
                var retrieval = RequirementEvidenceRetriever.retrieve(requirement, facts, graph, 20);
                String model = System.getenv().getOrDefault("OPENAI_MODEL", "gpt-6-luna");
                var client = new LlmEvidenceAssistant.OpenAiResponsesClient(
                    System.getenv("OPENAI_API_KEY"), model);
                String report = LlmEvidenceAssistant.explain(requirement, retrieval, client);
                send(exchange, 200, "text/plain", report);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                send(exchange, 503, "text/plain", "AI request interrupted.");
            } catch (IOException | IllegalArgumentException exception) {
                // Only whitelisted diagnostic categories; never reflect raw API text,
                // user prompts, secrets or a model-generated response to the browser.
                send(exchange, 502, "text/plain", aiFailureMessage(exception));
            }
        });
        server.createContext("/api/analyze", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain", "Method not allowed");
                return;
            }
            byte[] data = exchange.getRequestBody().readNBytes(MAX_INPUT_BYTES + 1);
            if (data.length > MAX_INPUT_BYTES) {
                send(exchange, 413, "text/plain", "Requirement exceeds 8192 bytes.");
                return;
            }
            String requirement = new String(data, StandardCharsets.UTF_8).trim();
            if (requirement.isBlank()) {
                send(exchange, 400, "text/plain", "Please enter a requirement.");
                return;
            }
            try {
                var known = RequirementImpactAnalyzer.analyze(requirement, facts);
                if (known.outcome() == Outcome.SUPPORTED) {
                    send(exchange, 200, "text/plain",
                        RequirementImpactAnalyzer.toMarkdown(requirement, known));
                    return;
                }
                var retrieval = RequirementEvidenceRetriever.retrieve(requirement, facts, graph, 20);
                var discovery = AutomaticEvidencePathFinder.discover(retrieval, facts);
                String result = "# Exploratory analysis — no validated business impact finding\n\n"
                    + "No supported impact scenario was recognized. The following results are "
                    + "lexical code candidates and possible static FlowFact paths only.\n\n"
                    + RequirementEvidenceRetriever.toMarkdown(requirement, retrieval)
                    + "\n" + AutomaticEvidencePathFinder.toMarkdown(requirement, discovery);
                send(exchange, 200, "text/plain", result);
            } catch (RuntimeException exception) {
                // Do not leak stack traces or machine paths to UI clients.
                send(exchange, 500, "text/plain", "Analysis failed. Check the server logs.");
                exception.printStackTrace(System.err);
            }
        });
        return server;
    }

    static String aiFailureMessage(Exception error) {
        String reason = error.getMessage() == null ? "" : error.getMessage();
        if (reason.equals("Model endpoint HTTP 401") || reason.equals("Model endpoint HTTP 403"))
            return "OpenAI rejected the API credentials or project permissions (HTTP 401/403). Verify the API key and project access.";
        if (reason.equals("Model endpoint HTTP 429"))
            return "OpenAI rate limit or API quota reached (HTTP 429). Check API billing, quota and rate limits.";
        if (reason.equals("Model endpoint HTTP 400"))
            return "OpenAI rejected the request (HTTP 400). Check the configured model name and its supported request parameters.";
        if (reason.equals("Model endpoint HTTP 404"))
            return "OpenAI model or endpoint not found (HTTP 404). Check OPENAI_MODEL access.";
        if (reason.startsWith("Model endpoint HTTP "))
            return "OpenAI API request failed (" + reason + "). Check API status and project settings.";
        if (reason.equals("Incomplete model response") || reason.equals("Missing output_text"))
            return "OpenAI did not return a completed text answer. The response may have hit the output-token limit.";
        if (error instanceof IOException && (reason.contains("model") || reason.contains("answer") || reason.contains("evidence ID")))
            return "OpenAI responded, but the answer failed PaymentLens formatting or evidence-ID validation. No impact report was generated.";
        if (error instanceof IllegalArgumentException)
            return "Local AI configuration or input is invalid. Check OPENAI_MODEL and requirement length.";
        return "Could not complete the OpenAI request. Check network access, API configuration and server logs.";
    }

    private static void send(HttpExchange exchange, int code, String mime, String body)
        throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", mime + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.getResponseHeaders().set("Content-Security-Policy",
            "default-src 'none'; style-src 'unsafe-inline'; script-src 'self' 'unsafe-inline'; connect-src 'self'");
        exchange.sendResponseHeaders(code, bytes.length);
        try (var output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }
}
