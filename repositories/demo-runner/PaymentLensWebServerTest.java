package com.paymentlens.demo;

import com.sun.net.httpserver.HttpServer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

public final class PaymentLensWebServerTest {
    public static void main(String[] args) throws Exception {
        HttpServer server = PaymentLensWebServer.createServer(0);
        server.start();
        try {
            int port = server.getAddress().getPort();
            String root = "http://127.0.0.1:" + port;
            HttpClient client = HttpClient.newHttpClient();

            var page = client.send(HttpRequest.newBuilder(URI.create(root + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(page.statusCode() == 200 && page.body().contains("PaymentLens AI"), "homepage");
            check(page.body().contains("id=\"requirement\""), "input missing");
            check(page.body().contains("id=\"agentRun\""), "full Agent form missing");

            var script = client.send(HttpRequest.newBuilder(URI.create(root + "/report.js")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(script.statusCode() == 200, "report script route");
            check(script.body().contains("PaymentLensReport"), "report formatter missing");
            check(script.headers().firstValue("Content-Type").orElse("").contains("application/javascript"),
                "incorrect JS content type");
            var agentScript = client.send(HttpRequest.newBuilder(URI.create(root + "/agent.js"))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
            check(agentScript.statusCode() == 200
                && agentScript.body().contains("/api/investigate"),
                "Agent UI script not served");
            String csp = page.headers().firstValue("Content-Security-Policy").orElse("");
            check(csp.contains("script-src 'self' 'unsafe-inline'"),
                "CSP must permit same-origin /report.js script");

            var health = client.send(HttpRequest.newBuilder(URI.create(root + "/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(health.statusCode() == 200 && "ready".equals(health.body()), "health");

            // The full Agent endpoint is a separate, offline-by-default workflow.
            var investigation = agentPost(client, root,
                "{\"requirement\":\"Introduce beneficiary name validation for VN IBFT payments\","
                + "\"sourceSet\":\"payments\",\"market\":\"VN\",\"paymentType\":\"IBFT\",\"useAi\":false}");
            check(investigation.statusCode() == 200, "Agent payment endpoint status");
            java.util.Map<?,?> payDoc = (java.util.Map<?,?>) SimpleJson.parse(investigation.body());
            check("paymentlens.investigation.v2".equals(payDoc.get("schema")),
                "Agent report JSON schema");
            check("FINISHED".equals(payDoc.get("stop"))
                && "NOT_DETERMINED".equals(payDoc.get("readiness")),
                "Agent source-only report must not claim production readiness");
            check(((java.util.List<?>) payDoc.get("findings")).stream()
                .anyMatch(i -> ((java.util.Map<?,?>)i).get("inputName").equals("cityCode")),
                "Payment Agent failed to discover hidden source input");

            var refund = agentPost(client, root,
                "{\"requirement\":\"Introduce manual review for US REFUND submissions\","
                + "\"sourceSet\":\"refunds\",\"market\":\"US\",\"paymentType\":\"REFUND\",\"useAi\":false}");
            check(refund.statusCode() == 200, "Refund Agent endpoint status");
            java.util.Map<?,?> refundDoc = (java.util.Map<?,?>) SimpleJson.parse(refund.body());
            check(((java.util.List<?>) refundDoc.get("findings")).stream()
                .anyMatch(i -> ((java.util.Map<?,?>)i).get("inputName").equals("sellerSegment")),
                "Explicitly mapped cross-domain refund input not discovered");

            var offRoute = agentPost(client, root,
                "{\"requirement\":\"Introduce manual review for US REFUND submissions\","
                + "\"sourceSet\":\"refunds\",\"market\":\"CA\",\"paymentType\":\"REFUND\",\"useAi\":false}");
            check(offRoute.statusCode() == 200, "Off-route Agent status");
            java.util.Map<?,?> offDoc = (java.util.Map<?,?>) SimpleJson.parse(offRoute.body());
            check(((java.util.List<?>) offDoc.get("findings")).isEmpty(),
                "Off-route investigation must suppress non-applicable findings");
            check("NOT_DETERMINED".equals(offDoc.get("readiness")),
                "Negative findings cannot imply deployment readiness");

            var invalidAgent = agentPost(client, root,
                "{\"requirement\":\"Some story\",\"sourceSet\":\"../../\","
                + "\"market\":\"US\",\"paymentType\":\"REFUND\",\"useAi\":false}");
            check(invalidAgent.statusCode() == 400, "Arbitrary source path must be rejected");
            var aiAgentDisabled = agentPost(client, root,
                "{\"requirement\":\"Some story\",\"sourceSet\":\"payments\","
                + "\"market\":\"VN\",\"paymentType\":\"IBFT\",\"useAi\":true}");
            check(aiAgentDisabled.statusCode() == 503, "Remote planning must be disabled by default");
            var csrf = client.send(HttpRequest.newBuilder(URI.create(root + "/api/investigate"))
                .header("Content-Type", "application/json")
                .header("Origin", "https://example.org")
                .POST(HttpRequest.BodyPublishers.ofString(
                    "{\"requirement\":\"hello\",\"sourceSet\":\"payments\","
                    + "\"market\":\"VN\",\"paymentType\":\"IBFT\",\"useAi\":false}"))
                .build(), HttpResponse.BodyHandlers.ofString());
            check(csrf.statusCode() == 403, "Cross-origin Agent requests must fail closed");

            var known = post(client, root, "We are introducing VN IBFT Name Validation. Identify impacts.");
            check(known.statusCode() == 200, "known status");
            check(known.body().contains("**Outcome:** SUPPORTED"), "known scenario finding");
            check(known.body().contains("Original source provenance:** NOT ESTABLISHED"), "source warning");

            var unknown = post(client, root, "Trace cityCode dependency in payment processing");
            check(unknown.statusCode() == 200, "exploration status");
            check(unknown.body().contains("Exploratory analysis"), "must not claim supported finding");
            check(unknown.body().contains("Candidate evidence paths"), "missing path section");

            // In CI there are no AI credentials and the AI feature must fail closed.
            var aiDisabled = client.send(
                HttpRequest.newBuilder(URI.create(root + "/api/ai-explain"))
                    .POST(HttpRequest.BodyPublishers.ofString("Investigate cityCode")).build(),
                HttpResponse.BodyHandlers.ofString());
            check(aiDisabled.statusCode() == 503, "AI should be off by default");
            check(!aiDisabled.body().contains("sk-"), "secret exposed");

            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException("Model endpoint HTTP 401"))
                .contains("API credentials"), "401 diagnostic");
            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException("Model endpoint HTTP 429"))
                .contains("quota"), "429 diagnostic");
            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException(
                "Model endpoint HTTP 429 [RESOURCE_EXHAUSTED]")).contains("quota"),
                "Gemini quota diagnostic");
            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException(
                "Model endpoint HTTP 403 [PERMISSION_DENIED]")).contains("permissions"),
                "Gemini API permission diagnostic");
            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException(
                "Model endpoint HTTP 503 [UNAVAILABLE]")).contains("overloaded"),
                "Gemini temporary overload diagnostic");
            check(PaymentLensWebServer.aiFailureMessage(new java.io.IOException("Invalid model line or unknown evidence ID"))
                .contains("formatting"), "model output diagnostic");
            check(!PaymentLensWebServer.aiFailureMessage(new java.io.IOException("Invalid model line or unknown evidence ID"))
                .contains("sk-test-secret"), "diagnostic leaked secrets");

            var empty = post(client, root, " ");
            check(empty.statusCode() == 400, "empty input accepted");
            var large = post(client, root, "x".repeat(8_193));
            check(large.statusCode() == 413, "oversized request accepted");

            var method = client.send(HttpRequest.newBuilder(URI.create(root + "/api/analyze")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(method.statusCode() == 405, "wrong method");
            var missing = client.send(HttpRequest.newBuilder(URI.create(root + "/missing")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(missing.statusCode() == 404, "unexpected route");

            System.out.println("PASS local Web full Agent payment/refund findings, negative routes and safe API boundaries");
            System.out.println("PASS local web UI homepage, report formatter and health");
            System.out.println("PASS supported requirement returns evidence-backed finding");
            System.out.println("PASS other requirement returns exploratory candidates only");
            System.out.println("PASS empty, oversized, unsupported method and missing route rejected");
        } finally {
            server.stop(0);
        }
    }
    private static HttpResponse<String> agentPost(HttpClient client, String root, String body)
        throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(root + "/api/investigate"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static HttpResponse<String> post(HttpClient client, String root, String body)
        throws Exception {
        return client.send(
            HttpRequest.newBuilder(URI.create(root + "/api/analyze"))
                .header("Content-Type", "text/plain; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build(),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
