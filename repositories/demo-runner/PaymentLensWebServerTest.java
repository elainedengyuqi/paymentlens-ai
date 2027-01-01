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

            var script = client.send(HttpRequest.newBuilder(URI.create(root + "/report.js")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(script.statusCode() == 200, "report script route");
            check(script.body().contains("PaymentLensReport"), "report formatter missing");
            check(script.headers().firstValue("Content-Type").orElse("").contains("application/javascript"),
                "incorrect JS content type");
            String csp = page.headers().firstValue("Content-Security-Policy").orElse("");
            check(csp.contains("script-src 'self' 'unsafe-inline'"),
                "CSP must permit same-origin /report.js script");

            var health = client.send(HttpRequest.newBuilder(URI.create(root + "/health")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
            check(health.statusCode() == 200 && "ready".equals(health.body()), "health");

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

            System.out.println("PASS local web UI homepage, report formatter and health");
            System.out.println("PASS supported requirement returns evidence-backed finding");
            System.out.println("PASS other requirement returns exploratory candidates only");
            System.out.println("PASS empty, oversized, unsupported method and missing route rejected");
        } finally {
            server.stop(0);
        }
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
