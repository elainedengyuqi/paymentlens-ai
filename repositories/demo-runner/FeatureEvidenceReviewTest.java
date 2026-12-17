package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Tests that shared callers are not mislabeled as forward-reachable feature code. */
public final class FeatureEvidenceReviewTest {
    public static void main(String[] args) throws Exception {
        syntheticDirectionAndAnchorTest();
        realVnSourceEvidenceTest();
        System.out.println("PASS source-anchored directional feature evidence review");
    }

    private static void syntheticDirectionAndAnchorTest() throws Exception {
        Path root = Files.createTempDirectory("paymentlens-feature-review");
        Files.createDirectories(root.resolve("entry"));
        Files.createDirectories(root.resolve("shared"));
        Files.createDirectories(root.resolve("other"));
        Files.writeString(root.resolve("entry/Entry.java"), "// entry\nString invoice = \"test\";\n");
        Files.writeString(root.resolve("shared/Shared.java"), "// shared\nint limit = threshold;\n");
        Files.writeString(root.resolve("other/Other.java"), "// other\nint unrelated = userInput;\n");

        FlowFact entry = fact("entry/Entry.java", "test.InvoiceEntry", "invoice()", "invoice");
        FlowFact shared = fact("shared/Shared.java", "test.Shared", "check(int)", "limit");
        FlowFact other = fact("other/Other.java", "test.Other", "process(int)", "unrelated");
        Invocation entryToShared = new Invocation(
            "test.InvoiceEntry", "invoice()", "entry/Entry.java", "4", true,
            "test.Shared", "check", "(int)void", "check");
        Invocation otherToShared = new Invocation(
            "test.Other", "process(int)", "other/Other.java", "4", true,
            "test.Shared", "check", "(int)void", "check");
        GraphAnalysis graph = new GraphAnalysis(List.of(entryToShared, otherToShared), List.of());
        var investigation = FeaturePrerequisiteExplorer.investigate(
            "Review invoice feature", List.of(entry, shared, other), graph);
        var review = FeatureEvidenceReview.review(root, investigation, graph);

        var sharedEntry = review.groups().stream().filter(g -> g.name().equals("limit"))
            .findFirst().orElseThrow().entries().get(0);
        check(sharedEntry.relation() == FeatureEvidenceReview.Relation.RESOLVED_FORWARD_CALL_PATH,
            "shared callee must be forward-reachable from the invoice entry");
        check(sharedEntry.callPath().size() == 1, "call path must contain the real edge");
        check(sharedEntry.callPath().get(0).file().equals("entry/Entry.java"),
            "call path must retain source file evidence");
        check(sharedEntry.anchor().sourceLocationVerified(), "existing source line must verify");
        check(sharedEntry.anchor().sourceLine().contains("threshold"), "show actual source line");

        var otherEntry = review.groups().stream().filter(g -> g.name().equals("unrelated"))
            .findFirst().orElseThrow().entries().get(0);
        check(otherEntry.relation() == FeatureEvidenceReview.Relation.CONTEXT_NEIGHBORHOOD_ONLY,
            "sibling caller through shared service cannot be labeled as a forward feature path");
        check(otherEntry.callPath().isEmpty(), "unrelated method cannot acquire fabricated call path");
        check(FeatureEvidenceReview.toMarkdown(review).contains("NOT prove"),
            "report must preserve explicit limitations");
    }

    private static FlowFact fact(String file, String owner, String method, String input) {
        return new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN, file, "2",
            owner, method, "parameter " + owner + "#" + method + "#0#" + input,
            "local " + owner + "#" + method + "#copy@2", null, "");
    }

    private static void realVnSourceEvidenceTest() {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        var investigation = FeaturePrerequisiteExplorer.investigate(
            "Introduce beneficiary name validation for VN IBFT payments", facts, graph);
        var review = FeatureEvidenceReview.review(root, investigation, graph);
        var cityGroup = review.groups().stream().filter(g -> g.name().equals("city"))
            .findFirst().orElseThrow(() -> new AssertionError("city must be surfaced without hint"));
        check(cityGroup.entries().stream().anyMatch(e ->
                e.anchor().sourceLocationVerified() &&
                e.anchor().sourceLine().contains("isBlank(city)")),
            "city's cited source line must match the actual validation call");
        check(review.groups().stream().anyMatch(g -> g.name().equals("cityCode")),
            "cityCode should be preserved as a distinct symbol name, not guessed as an alias");
        check(review.verifiedSourceLocations() > 0, "source anchor verification must run");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
