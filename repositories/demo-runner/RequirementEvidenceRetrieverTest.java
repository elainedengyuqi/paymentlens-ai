package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.RequirementEvidenceRetriever.Type;
import java.nio.file.Path;
import java.util.List;

public final class RequirementEvidenceRetrieverTest {
    private int passed;
    private int failed;
    public static void main(String[] args) { new RequirementEvidenceRetrieverTest().run(); }
    private void run() {
        runTest("camel case and snake case tokenize", () -> {
            List<String> tokens = RequirementEvidenceRetriever.tokens("CityCode city_code getNameValidationStatus");
            check(tokens.containsAll(List.of("city", "validation", "status", "name")), "missing normalized tokens");
            check(!tokens.contains("citycode"), "camelCase not split");
        });
        runTest("exact words prevent substring false positives", () -> {
            FlowFact f = fact("city", "key", "payment-api/PaymentRequest.java");
            var result = RequirementEvidenceRetriever.retrieve("citywide", List.of(f), null, 10);
            check(result.hits().isEmpty(), "substring matched");
        });
        runTest("candidate evidence retains original payload", () -> {
            FlowFact f = fact("parameter X#cityCode", "parameter Y#city", "payment-api/PaymentRequest.java");
            var result = RequirementEvidenceRetriever.retrieve("city code", List.of(f), null, 10);
            check(result.hits().size() == 1, "expected one flow fact");
            check(result.hits().get(0).evidence() == f, "evidence was replaced");
            check(result.hits().get(0).type() == Type.FLOW_FACT, "wrong evidence type");
        });
        runTest("no query, no facts, or zero limit returns no hits", () -> {
            FlowFact f = fact("city", "key", "payment-api/PaymentRequest.java");
            check(RequirementEvidenceRetriever.retrieve("", List.of(f), null, 10).hits().isEmpty(), "empty requirement");
            check(RequirementEvidenceRetriever.retrieve("city", List.of(), null, 10).hits().isEmpty(), "empty facts");
            check(RequirementEvidenceRetriever.retrieve("city", List.of(f), null, 0).hits().isEmpty(), "zero limit");
        });
        runTest("test and analyzer source files excluded", () -> {
            FlowFact f = fact("city", "key", "demo-runner/FakeTest.java");
            check(RequirementEvidenceRetriever.retrieve("city", List.of(f), null, 10).hits().isEmpty(),
                "analyzer code leaked into business evidence");
        });
        runTest("sorted by overlap and bounded", () -> {
            FlowFact one = fact("city", "key", "payment-api/PaymentRequest.java");
            FlowFact two = fact("city", "currency", "scpay-core/VietnamIbftPreprocessor.java");
            var result = RequirementEvidenceRetriever.retrieve("city currency", List.of(one, two), null, 1);
            check(result.hits().size() == 1, "limit ignored");
            check(result.hits().get(0).evidence() == two, "ranking ignored overlap");
        });
        runTest("actual graph and flow sources are retrieved for name validation", () -> {
            List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
            GraphAnalysis graph = new DependencyGraphBuilder().analyze(Path.of("repositories"));
            var result = RequirementEvidenceRetriever.retrieve("cityCode name validation configuration",
                facts, graph, 20);
            check(!result.hits().isEmpty(), "no business evidence");
            check(result.hits().stream().allMatch(h -> !h.file().contains("demo-runner")),
                "demo analyzer sources included");
            check(result.hits().stream().anyMatch(h -> h.file().contains("client-management/")
                || h.file().contains("payment-orchestrator/") || h.file().contains("payment-api/")),
                "expected business repositories missing");
            check(result.hits().stream().anyMatch(h -> h.type() == Type.FLOW_FACT),
                "no flow evidence");
            String report = RequirementEvidenceRetriever.toMarkdown("cityCode name validation", result);
            check(report.contains("do not establish dependency"), "evidence caveat missing");
        });
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed != 0) System.exit(1);
    }
    private void runTest(String name, Runnable test) {
        try { test.run(); passed++; System.out.println("PASS " + name); }
        catch (Throwable t) { failed++; System.out.println("FAIL " + name + ": " + t); }
    }
    private static FlowFact fact(String from, String to, String file) {
        return new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            file, "12", "X", "method()", from, to, 0, "");
    }
    private static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
}
