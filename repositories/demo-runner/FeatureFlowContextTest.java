package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import java.nio.file.Path;
import java.util.List;

/** Regression: exact-symbol connectivity, no named-business-rule shortcuts. */
public final class FeatureFlowContextTest {
    public static void main(String[] args) {
        syntheticStrictSymbolAndWeakestStatus();
        realVnFlowFromUnhintedRequirement();
        System.out.println("PASS connected feature input-flow evidence");
    }

    private static void syntheticStrictSymbolAndWeakestStatus() {
        String token = "parameter test.Order#submit(java.lang.String)#0#token";
        String alias = "parameter test.Shared#validate(java.lang.String)#0#merchant";
        String local = "local test.Shared#validate(java.lang.String)#lookup@8";
        String sink = "parameter java.util.Map#get(java.lang.Object)#0#key";
        FlowFact start = fact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "order/Order.java", "10", token, alias);
        FlowFact middle = fact(FlowStatus.PARTIAL, EvidenceKind.LOCAL_ORIGIN,
            "shared/Shared.java", "8", alias, local);
        FlowFact last = fact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "shared/Shared.java", "11", local, sink);
        // A different declaration with an identical last token MUST NOT join this chain.
        FlowFact unrelated = fact(FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN,
            "other/Other.java", "5",
            "parameter test.Other#process(java.lang.String)#0#merchant",
            "local test.Other#process(java.lang.String)#unrelated@5");

        var candidate = new FeaturePrerequisiteExplorer.InputCandidate(
            start, "token", 0, false);
        var investigation = new FeaturePrerequisiteExplorer.Investigation(
            List.of(), List.of(), List.of(candidate), false);
        var context = FeatureFlowContext.discover(investigation,
            List.of(start, middle, last, unrelated));
        check(context.paths().size() == 1, "one connected input path");
        var path = context.paths().get(0);
        check(path.hops().size() == 3, "chain must include three exact flow edges");
        check(path.weakestStatus() == FlowStatus.PARTIAL, "weakest status must propagate");
        check(path.lastSymbol().equals(sink), "chain should reach actual sink");
        check(path.hops().stream().noneMatch(x -> x.equals(unrelated)), "no name-based alias");
        check(FeatureFlowContext.toMarkdown(context).contains("not value equality"),
            "contribution must not be mistaken for value identity");

        var broken = FeatureFlowContext.discover(investigation, List.of(start, unrelated));
        check(broken.paths().isEmpty(), "cannot manufacture an absent intermediate link");
    }

    private static FlowFact fact(FlowStatus status, EvidenceKind kind, String file,
                                 String line, String origin, String destination) {
        return new FlowFact(status, kind, file, line, "test.Order", "submit(java.lang.String)",
            origin, destination, 0, "");
    }

    private static void realVnFlowFromUnhintedRequirement() {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String story = "Introduce beneficiary name validation for VN IBFT payments";
        check(!story.toLowerCase().contains("city"), "story must not reveal hidden input");
        var discovery = FeaturePrerequisiteExplorer.investigate(story, facts, graph);
        var result = FeatureFlowContext.discover(discovery, facts);
        var path = result.paths().stream().filter(p -> p.inputName().equals("cityCode"))
            .findFirst().orElseThrow(() -> new AssertionError("cityCode chain missing"));
        check(path.hops().size() >= 3, "cityCode should connect through renamed parameters");
        check(path.hops().stream().anyMatch(f ->
                f.sourceFile().equals("scpay-core/VietnamIbftPreprocessor.java")
                && f.destination().contains("NameValidationConfig#getNameValidationStatus")),
            "must include exact call-argument binding to CMS city");
        check(path.hops().stream().anyMatch(f ->
                f.sourceFile().equals("client-management/NameValidationConfig.java")
                && f.destination().contains("java.util.Map#get(")),
            "must reach map lookup using real analyzer facts");
        check(path.weakestStatus() == FlowStatus.CONFIRMED,
            "downstream symbol chain must remain confirmed");
        String report = FeatureFlowContext.toMarkdown(result);
        check(report.contains("not prove original API-field provenance")
            && report.contains("UNKNOWN"),
            "must explicitly preserve missing upstream provenance");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
