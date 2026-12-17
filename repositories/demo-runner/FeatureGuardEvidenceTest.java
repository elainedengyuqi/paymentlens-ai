package com.paymentlens.demo;

import java.nio.file.Path;
import java.util.List;

/**
 * Real analyzer integration; the requirement deliberately never names city.
 * These are guard facts, NOT a missing-city or VN-routing conclusion.
 */
public final class FeatureGuardEvidenceTest {
    public static void main(String[] args) {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String story = "Introduce beneficiary name validation for VN IBFT payments";
        if (story.toLowerCase().contains("city"))
            throw new AssertionError("Story must not supply hidden input");
        var investigation = FeaturePrerequisiteExplorer.investigate(story, facts, graph);
        var flow = FeatureFlowContext.discover(investigation, facts);
        var review = FeatureGuardEvidence.inspect(root, flow);

        check(review.guards().stream().anyMatch(g ->
                g.file().equals("client-management/NameValidationConfig.java")
                && g.condition().contains("isBlank(city)")
                && g.referencedParameters().contains("city")
                && g.thenBranchEffect() == FeatureGuardEvidence.BranchEffect.RETURN_VALUE
                && g.expression().contains("Optional.empty")),
            "must find conditional config lookup guard on discovered city flow");
        check(review.guards().stream().anyMatch(g ->
                g.file().equals("scpay-core/VietnamIbftPreprocessor.java")
                && g.condition().contains("nameValidationEnabled.isEmpty()")
                && g.thenBranchEffect() == FeatureGuardEvidence.BranchEffect.RETURN_VOID),
            "must find explicit downstream stop guard");
        check(!review.hasCompilerErrors(), "must resolve the demo source set");

        var empty = FeatureGuardEvidence.inspect(root, new FeatureFlowContext.Context(
            List.of(), 0, false));
        check(empty.guards().isEmpty(), "without any source-connected path there is no guard finding");

        String report = FeatureGuardEvidence.toMarkdown(review);
        check(report.contains("UNVERIFIED") && report.contains("UNKNOWN")
            && !report.contains("cityCode is missing")
            && !report.contains("Feature is broken"),
            "report must not claim a verified runtime problem");
        System.out.println("PASS generic guard and conditional-exit evidence from unhinted VN story");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
