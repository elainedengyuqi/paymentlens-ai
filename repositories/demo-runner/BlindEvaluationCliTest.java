package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.Stop;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Offline harness contracts; no API key. This tests isolation and arithmetic,
 * NOT a passing blind-recall threshold (which would hide benchmark regressions).
 */
public final class BlindEvaluationCliTest {
    private BlindEvaluationCliTest() {}

    public static void main(String[] args) throws Exception {
        var expected = Set.of("sellerSegment");
        var score = BlindEvaluationCli.score(Set.of("sellerSegment", "regionCode"), expected);
        check(score.tp() == 1 && score.fp() == 1 && score.fn() == 0,
            "Hidden-label scoring must penalize ordinary input overreporting");
        var misses = BlindEvaluationCli.score(Set.of(), expected);
        check(misses.tp() == 0 && misses.fp() == 0 && misses.fn() == 1,
            "Missing hidden input must be counted as false negative");
        var negative = BlindEvaluationCli.score(Set.of(), Set.of());
        check(negative.tp() == 0 && negative.fp() == 0 && negative.fn() == 0,
            "Abstention in a negative control must not be miscounted");
        check("sellerSegment".equals(BlindEvaluationCli.candidateName(
            "Potential prerequisite for selected source guard: input=sellerSegment; guard=someGuard")),
            "Evaluator needs to parse current source-generated candidate names");
        check(BlindEvaluationCli.candidateName("Untrusted freeform AI text") == null,
            "Model claims must never count as source-backed predictions");

        List<BlindEvaluationCli.CaseSpec> specs = BlindEvaluationCli.load(
            Path.of("evaluation/benchmark.tsv"));
        check(specs.size() >= 6, "Benchmark must include varied route and domain controls");
        check(specs.stream().filter(s -> s.kind() == BlindEvaluationCli.Kind.POSITIVE)
            .count() >= 2, "At least two positive domains required");
        check(specs.stream().anyMatch(s -> s.kind() == BlindEvaluationCli.Kind.UNKNOWN_ROUTE),
            "Unknown-route abstention must be evaluated");
        check(specs.stream().noneMatch(s -> s.root().resolve("benchmark.tsv").toFile().exists()),
            "Source fixture must not include evaluator ground truth");

        var tier = BlindEvaluationCli.firstVerifyFromReport(
            "{\"schema\":\"paymentlens.investigation.v2\",\"findings\":["
            + "{\"inputName\":\"sellerSegment\",\"reviewTier\":\"FIRST_VERIFY\"},"
            + "{\"inputName\":\"regionCode\",\"reviewTier\":\"WATCH\"}]}");
        check(tier.names().equals(Set.of("sellerSegment"))
            && tier.unparsed() == 0,
            "First-verify scorer must ignore ordinary watched inputs");
        var tierMiss = BlindEvaluationCli.score(Set.of(), expected);
        check(tierMiss.fn() == 1, "Empty first-verify section is a missed priority label");

        var caseResult = BlindEvaluationCli.evaluate(specs, false, "refund-positive").cases().get(0);
        check(caseResult.stop() != Stop.TOOL_ERROR && caseResult.stop() != Stop.PLANNER_ERROR,
            "Held-out Java fixture cannot be analyzed");
        check(caseResult.score().tp()+caseResult.score().fn()
            == caseResult.spec().expectedHidden().size(),
            "Recall denominator must be the frozen hidden-label set");
        check(caseResult.score().tp()+caseResult.score().fp()
            == caseResult.predicted().size(),
            "Precision denominator must be actual candidate predictions");
        check(caseResult.firstVerifyScore().tp()+caseResult.firstVerifyScore().fn()
            == caseResult.spec().expectedHidden().size(),
            "First-verify recall denominator must retain all frozen hidden labels");
        check(caseResult.firstVerifyScore().tp()+caseResult.firstVerifyScore().fp()
            == caseResult.firstVerify().size(),
            "First-verify precision denominator must reflect only UI-promoted input names");
        check(caseResult.firstVerify().stream().allMatch(caseResult.predicted()::contains),
            "No UI-promoted name can appear without an original source-backed candidate");
        check(caseResult.citations().total() > 0,
            "Real refund investigation must produce at least one source citation");
        check(caseResult.citations().invalid() == 0,
            "Held-out refund source facts must not carry fabricated file/line locations");
        check(caseResult.firstVerify().contains("sellerSegment"),
            "Refund actionable input should be prioritized from possible-null source evidence");
        check(caseResult.predicted().contains("regionCode")
            && !caseResult.firstVerify().contains("regionCode"),
            "Routine route input remains visible as a candidate but not the highest-priority risk");
        System.out.println("PASS isolated blind benchmark labels, scoring and refund fixture smoke analysis");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
