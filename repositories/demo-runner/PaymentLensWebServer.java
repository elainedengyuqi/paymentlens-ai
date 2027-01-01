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
    private static final Path AGENT_JS = Path.of("web", "agent.js");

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
        if (!Files.isRegularFile(HTML) || !Files.isRegularFile(REPORT_JS)
            || !Files.isRegularFile(AGENT_JS)) {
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
            } else if ("/agent.js".equals(path)) {
                send(exchange, 200, "application/javascript", Files.readString(AGENT_JS, StandardCharsets.UTF_8));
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
                    || !ModelProvider.isConfigured(System.getenv())) {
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
                var selected = ModelProvider.fromEnvironment(System.getenv());
                String report = LlmEvidenceAssistant.explain(requirement, retrieval, selected.client());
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
        // Full bounded investigation Agent, separate from the legacy short AI
        // interpretation endpoint. Source roots are fixed demo allowlist values.
        server.createContext("/api/investigate", exchange -> {
            if (!"POST".equals(exchange.getRequestMethod())) {
                send(exchange, 405, "text/plain", "Method not allowed");
                return;
            }
            String mime = exchange.getRequestHeaders().getFirst("Content-Type");
            if (mime == null || !mime.toLowerCase(java.util.Locale.ROOT).startsWith("application/json")) {
                send(exchange, 415, "text/plain", "JSON request required");
                return;
            }
            String origin = exchange.getRequestHeaders().getFirst("Origin");
            String localPort = Integer.toString(server.getAddress().getPort());
            if (origin != null && !origin.equals("http://127.0.0.1:" + localPort)
                && !origin.equals("http://localhost:" + localPort)) {
                send(exchange, 403, "text/plain", "Cross-origin request not allowed");
                return;
            }
            byte[] data = exchange.getRequestBody().readNBytes(MAX_INPUT_BYTES + 1);
            if (data.length > MAX_INPUT_BYTES) {
                send(exchange, 413, "text/plain", "Request exceeds local size limit");
                return;
            }
            Object parsed;
            try { parsed = SimpleJson.parse(new String(data, StandardCharsets.UTF_8)); }
            catch (RuntimeException malformed) {
                send(exchange, 400, "text/plain", "Invalid JSON request");
                return;
            }
            if (!(parsed instanceof java.util.Map<?,?> body)
                || !(body.get("requirement") instanceof String requirement)
                || requirement.isBlank() || requirement.length() > 4000
                || !(body.get("sourceSet") instanceof String sourceSet)
                || !java.util.Set.of("payments", "refunds").contains(sourceSet)
                || !(body.get("useAi") instanceof Boolean useAi)) {
                send(exchange, 400, "text/plain", "Invalid investigation request");
                return;
            }
            String market = limitedSelector(body.get("market"));
            String paymentType = limitedSelector(body.get("paymentType"));
            if (market == null || paymentType == null) {
                send(exchange, 400, "text/plain", "Market and type must be 1-32 alphanumeric characters");
                return;
            }
            if (useAi && (!"true".equalsIgnoreCase(System.getenv("PAYMENTLENS_LLM_ENABLED"))
                || !ModelProvider.isConfigured(System.getenv()))) {
                send(exchange, 503, "text/plain",
                    "Gemini/LLM planning is disabled on this server. Enable it explicitly.");
                return;
            }
            try {
                Path sourceRoot = sourceSet.equals("refunds")
                    ? Path.of("evaluation/fixtures/refunds") : Path.of("repositories");
                FeatureRouteApplicability.SelectorRoles roles = sourceSet.equals("refunds")
                    ? FeatureRouteApplicability.readSelectorRoles(sourceRoot.resolve("route-selectors.tsv"))
                    : FeatureRouteApplicability.SelectorRoles.empty();
                var context = new FeatureRouteApplicability.FeatureContext(
                    market, paymentType, roles);
                String revision = FeatureInvestigationCli.readRevision(sourceRoot);
                FeatureInvestigationAgent.Planner planner;
                String mode;
                if (useAi) {
                    var chosen = ModelProvider.fromEnvironment(System.getenv());
                    planner = new ModelInvestigationPlanner(chosen.client()::complete);
                    mode = "LLM planner [" + chosen.provider() + " / " + chosen.model() + "]";
                } else {
                    planner = new FeatureInvestigationCli.BaselinePlanner();
                    mode = "deterministic baseline";
                }
                var run = FeatureInvestigationAgent.run(requirement, planner,
                    new FeatureInvestigationTools(sourceRoot, revision, context),
                    FeatureInvestigationAgent.Limits.defaults());
                send(exchange, 200, "application/json",
                    InvestigationReportV2.toJson(run, context, revision, mode));
            } catch (IllegalArgumentException badConfiguration) {
                send(exchange, 400, "text/plain", "Local investigation configuration is invalid");
            } catch (IOException io) {
                send(exchange, 500, "text/plain", "Source fixture configuration unavailable");
            } catch (RuntimeException error) {
                // No stack traces, file contents, secrets or raw LLM responses in HTTP output.
                System.err.println("Local investigation failed: " + error.getClass().getSimpleName());
                send(exchange, 500, "text/plain", "Local investigation failed");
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

    private static String limitedSelector(Object value) {
        if (!(value instanceof String text) || !text.matches("[A-Za-z0-9_-]{1,32}"))
            return null;
        return text;
    }

    static String aiFailureMessage(Exception error) {
        String reason = error.getMessage() == null ? "" : error.getMessage();
        if (reason.startsWith("Model endpoint HTTP 401")
            || reason.startsWith("Model endpoint HTTP 403"))
            return "LLM provider rejected API credentials or project permissions (HTTP 401/403). Check key and project access.";
        if (reason.startsWith("Model endpoint HTTP 429"))
            return "LLM provider rate limit or quota reached (HTTP 429). Check the selected provider's billing and usage limits.";
        if (reason.startsWith("Model endpoint HTTP 503"))
            return "LLM provider temporarily unavailable or overloaded (HTTP 503). Gemini retries once; if it persists, try again later or select another available model.";
        if (reason.startsWith("Model endpoint HTTP 400"))
            return "LLM provider rejected the request (HTTP 400). Check model and supported request parameters.";
        if (reason.startsWith("Model endpoint HTTP 404"))
            return "LLM model or endpoint not found (HTTP 404). Check the selected provider and model access.";
        if (reason.matches("Model endpoint HTTP [0-9]{3}( \\[[A-Za-z_]+\\])?"))
            return "LLM provider request failed (" + reason + "). Check provider and project settings.";
        if (reason.equals("Incomplete model response") || reason.equals("Missing output_text"))
            return "The model did not return a completed text answer. The output limit or safety controls may have interrupted generation.";
        if (error instanceof IOException && (reason.contains("model")
                || reason.contains("answer") || reason.contains("evidence ID")))
            return "The model response failed PaymentLens formatting or evidence-ID validation. No impact report was generated.";
        if (error instanceof IllegalArgumentException)
            return "Local AI configuration or input is invalid. Check provider, model, and requirement length.";
        return "Could not complete the LLM request. Check network access, API configuration and server logs.";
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
