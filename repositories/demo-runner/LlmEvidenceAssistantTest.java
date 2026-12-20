package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.RequirementEvidenceRetriever.Retrieval;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class LlmEvidenceAssistantTest {
    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    private static void rejects(String response, Retrieval retrieval) throws Exception {
        try {
            LlmEvidenceAssistant.explain("Review cityCode", retrieval, (system,input)->response);
            throw new AssertionError("Accepted invalid model reply: "+response);
        } catch (IOException expected) { /* fail closed */ }
    }

    public static void main(String[] args) throws Exception {
        String escaped = "a\nb \"quoted\" \\ slash";
        check(SimpleJson.parse(SimpleJson.quote(escaped)).equals(escaped), "JSON string roundtrip");
        check(((java.util.Map<?,?>) SimpleJson.parse("{\"x\":[true,null,\"hi\"]}"))
            .get("x") instanceof List, "JSON array");
        try { SimpleJson.parse("{\"x\":"); throw new AssertionError("bad JSON"); }
        catch (IllegalArgumentException ok) { }

        FlowFact f = new FlowFact(FlowStatus.PARTIAL, EvidenceKind.LOCAL_ORIGIN,
            "payment-orchestrator/PaymentOrchestrator.java", "20", "Owner",
            "m()", "local X#cityCode", "local Y#cityCode", null, "conditional branch");
        Retrieval retrieved = RequirementEvidenceRetriever.retrieve("cityCode", List.of(f), null, 5);
        check(retrieved.hits().size()==1, "fixture evidence");
        AtomicInteger calls = new AtomicInteger();
        String report = LlmEvidenceAssistant.explain("Investigate cityCode",retrieved,(system,input)-> {
            calls.incrementAndGet();
            check(input.contains("E1 | FLOW_FACT"), "missing evidence anchor");
            check(!input.contains("OPENAI_API_KEY"), "sensitive key leaked");
            check(system.contains("not proven business impacts"), "missing boundaries");
            return "SUMMARY|Investigate how cityCode is used\n"
                +"OBSERVATION|E1|This candidate may require review\n"
                +"HYPOTHESIS|Missing values could affect lookup\n"
                +"QUESTION|Which mapping populates the field?";
        });
        check(calls.get()==1, "model not invoked");
        check(report.contains("[E1]"), "validated citation missing");
        check(report.contains("payment-orchestrator/PaymentOrchestrator.java:20"), "provenance missing");
        check(report.contains("unverified"), "uncertainty label missing");
        rejects("SUMMARY|City\nOBSERVATION|E404|Invented dependency",retrieved);
        rejects("SUMMARY|City\nCONFIRMED|E1|All payments fail",retrieved);
        rejects("OBSERVATION|E1|No summary",retrieved);
        rejects("SUMMARY|City\nOBSERVATION|E1|".concat("x".repeat(601)),retrieved);
        check(LlmEvidenceAssistant.outputText(
          "{\"status\":\"completed\",\"output\":[{\"type\":\"reasoning\"},{\"type\":\"message\","
          +"\"content\":[{\"type\":\"output_text\",\"text\":\"SUMMARY|City\\nQUESTION|Why?\"}]}]}")
          .contains("QUESTION|Why?"),"response extraction");
        try {
            LlmEvidenceAssistant.outputText("{\"status\":\"incomplete\",\"output\":[]}");
            throw new AssertionError("accepted incomplete");
        } catch (IOException ok) {}
        check(LlmEvidenceAssistant.apiError(429,
            "{\"error\":{\"type\":\"insufficient_quota\",\"code\":\"credit_balance_exhausted\","
            + "\"message\":\"secret raw response must not appear\"}}").getMessage()
            .equals("Model endpoint HTTP 429 [credit_balance_exhausted]"),
            "Exhausted prepaid credit must be distinguished from rate limiting");
        check(LlmEvidenceAssistant.apiError(429,
            "{\"error\":{\"code\":\"rate_limit_exceeded\",\"type\":\"rate_limit_error\"}}")
            .getMessage().equals("Model endpoint HTTP 429 [rate_limit_exceeded]"),
            "Temporary rate limit category missing");
        check(LlmEvidenceAssistant.apiError(429,
            "{\"error\":{\"code\":\"project_spend_limit_exceeded\"}}")
            .getMessage().contains("project_spend_limit_exceeded"),
            "Configured project limit category missing");
        check(LlmEvidenceAssistant.apiError(429,
            "{\"error\":{\"type\":\"insufficient_quota\",\"code\":null}}")
            .getMessage().equals("Model endpoint HTTP 429 [insufficient_quota]"),
            "Broad quota category missing");
        check(LlmEvidenceAssistant.apiError(429,
            "{\"error\":{\"code\":\"malicious_raw_text\",\"message\":\"sensitive content\"}}")
            .getMessage().equals("Model endpoint HTTP 429 [unclassified_429]"),
            "Untrusted or unknown API error codes must not be printed");
        check(LlmEvidenceAssistant.apiError(429, "bad-json")
            .getMessage().equals("Model endpoint HTTP 429 [unclassified_429]"),
            "Malformed response must remain safe");
        check(LlmEvidenceAssistant.apiError(401, "{\"error\":{\"message\":\"secret\"}}")
            .getMessage().equals("Model endpoint HTTP 401"),
            "Non-429 failures must not echo raw server responses");
        check(LlmEvidenceAssistant.explain("Unknown requirement",
            new Retrieval(List.of(),List.of()),(a,b)->{throw new AssertionError("unexpected call");})
            .contains("No relevant code evidence"),"no evidence fail closed");
        System.out.println("PASS optional LLM evidence isolation, citation validation, API parsing and failure modes");
    }
}
