package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.AutomaticEvidencePathFinder.EndReason;
import java.nio.file.Path;
import java.util.List;

public final class AutomaticEvidencePathFinderTest {
    private int passed;
    private int failed;

    public static void main(String[] args) {
        new AutomaticEvidencePathFinderTest().run();
    }

    private void run() {
        test("follows exact symbol labels and retains all evidence", () -> {
            FlowFact a = flow("parameter X#cityCode", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact b = flow("parameter Y#cityCode", "parameter Z#key", FlowStatus.PARTIAL);
            FlowFact c = flow("parameter Z#key", "parameter Map#get", FlowStatus.CONFIRMED);
            var d = discover("city code", List.of(a, b, c));
            check(d.paths().stream().anyMatch(p -> p.start().equals(a.origin())
                && p.hops().equals(List.of(a, b, c))
                && p.weakestStatus() == FlowStatus.PARTIAL
                && p.endReason() == EndReason.NO_FURTHER_EVIDENCE), "missing full partial chain");
        });
        test("does not bridge similar names across methods", () -> {
            FlowFact a = flow("parameter X#cityCode", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact unrelated = flow("parameter Other#cityCode", "parameter CMS#lookup", FlowStatus.CONFIRMED);
            var d = discover("city code", List.of(a, unrelated));
            check(d.paths().isEmpty(), "false chain connected by name similarity");
        });
        test("null destination terminates, never connects", () -> {
            FlowFact a = flow("parameter X#cityCode", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact b = flow("parameter Y#cityCode", null, FlowStatus.UNRESOLVED);
            var d = discover("city code", List.of(a, b));
            check(d.paths().stream().anyMatch(p -> p.endReason() == EndReason.NULL_DESTINATION
                && p.weakestStatus() == FlowStatus.UNRESOLVED
                && p.hops().size() == 2), "unresolved termination missing");
        });
        test("cycle terminates without infinite recursion", () -> {
            FlowFact a = flow("parameter X#cityCode", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact b = flow("parameter Y#cityCode", "parameter X#cityCode", FlowStatus.CONFIRMED);
            var d = discover("city code", List.of(a,b));
            check(d.paths().stream().anyMatch(p -> p.endReason() == EndReason.CYCLE), "cycle not recorded");
        });
        test("requires retrieved evidence and source term match", () -> {
            FlowFact a = flow("parameter X#alpha", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact b = flow("parameter Y#cityCode", "parameter Z#key", FlowStatus.CONFIRMED);
            var d = discover("city code", List.of(a,b));
            check(d.paths().isEmpty(), "retrieved destination incorrectly used as source");
        });
        test("no evidence produces no paths", () -> {
            var d = discover("city code", List.of());
            check(d.paths().isEmpty() && d.acceptedSeeds() == 0, "invented an evidence path");
        });
        test("report warns about candidate-only status", () -> {
            FlowFact a = flow("parameter X#cityCode", "parameter Y#cityCode", FlowStatus.CONFIRMED);
            FlowFact b = flow("parameter Y#cityCode", "parameter Z#key", FlowStatus.CONFIRMED);
            String md = AutomaticEvidencePathFinder.toMarkdown("city code", discover("city code", List.of(a,b)));
            check(md.contains("NOT confirmed business impacts"), "missing distinction");
            check(md.contains("Fixture.java:12"), "missing source location");
        });
        test("real business sources yield multi-hop candidate paths", () -> {
            var facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
            var graph = new DependencyGraphBuilder().analyze(Path.of("repositories"));
            var retrieval = RequirementEvidenceRetriever.retrieve(
                "PaymentOrchestrator cityCode", facts, graph, 20);
            var discovered = AutomaticEvidencePathFinder.discover(retrieval, facts);
            check(!discovered.paths().isEmpty(), "no real evidence paths");
            check(discovered.paths().stream().allMatch(p -> p.hops().size() >= 2), "single hop promoted");
            check(discovered.paths().stream().flatMap(p -> p.hops().stream())
                .anyMatch(f -> f.sourceFile().contains("payment-orchestrator/")), "orchestrator absent");
            check(discovered.paths().stream().allMatch(p -> p.hops().size() <= 8), "depth bound ignored");
        });
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static FlowFact flow(String source, String dest, FlowStatus status) {
        return new FlowFact(status, EvidenceKind.ARGUMENT_BINDING, "payment-api/Fixture.java",
            "12", "Owner", "process()", source, dest, 0, "");
    }

    private static AutomaticEvidencePathFinder.Discovery discover(String query, List<FlowFact> facts) {
        var retrieval = RequirementEvidenceRetriever.retrieve(query, facts, null, 20);
        return AutomaticEvidencePathFinder.discover(retrieval, facts);
    }

    private void test(String name, Runnable action) {
        try {
            action.run(); passed++; System.out.println("PASS " + name);
        } catch (Throwable error) {
            failed++; System.out.println("FAIL " + name + ": " + error);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
