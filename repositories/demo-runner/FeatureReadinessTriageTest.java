package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import java.nio.file.Path;
import java.util.List;

public final class FeatureReadinessTriageTest {
    public static void main(String[] args) {
        vnPositiveAndPhNegative();
        noFalseJoinAcrossSimilarNames();
        System.out.println("PASS feature-gated prerequisite triage");
    }

    private static void vnPositiveAndPhNegative() {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String requirement = "Introduce beneficiary name validation for VN IBFT payments";
        check(!requirement.toLowerCase().contains("city"), "story must not leak hidden parameter");
        var investigation = FeaturePrerequisiteExplorer.investigate(requirement, facts, graph);
        var flow = FeatureFlowContext.discover(investigation, facts);
        var guards = FeatureGuardEvidence.inspect(root, flow);

        var vnContext = new FeatureRouteApplicability.FeatureContext("VN", "IBFT");
        var vnRoutes = FeatureRouteApplicability.inspect(root, flow, vnContext);
        var positive = FeatureReadinessTriage.evaluate(flow, guards, vnRoutes);
        check(positive.reviewCount() > 0, "VN IBFT should have a guarded input review candidate");
        check(positive.findings().stream().filter(f ->
            f.status() == FeatureReadinessTriage.Status.REVIEW_DECLARED_ROUTE)
            .anyMatch(f -> f.inputNames().contains("cityCode")
                && f.guard().file().equals("client-management/NameValidationConfig.java")
                && f.guard().condition().contains("isBlank(city)")
                && f.route().targetMethod().contains("invokeScpayCore(")),
            "review must be joined through actual route, symbol path and guard evidence");
        String positiveText = FeatureReadinessTriage.toMarkdown(positive, vnContext);
        check(positiveText.contains("cityCode") && positiveText.contains("Review required")
            && positiveText.contains("not a confirmed defect"),
            "VN report needs a grounded human review, never a confirmed bug");

        // Reuse the exact same recovered code evidence. Only feature selectors change.
        var phContext = new FeatureRouteApplicability.FeatureContext("PH", "IBFT");
        var phRoutes = FeatureRouteApplicability.inspect(root, flow, phContext);
        var negative = FeatureReadinessTriage.evaluate(flow, guards, phRoutes);
        check(negative.reviewCount() == 0 && negative.suppressedCount() > 0,
            "PH must not be offered a VN-specific prerequisite review");
        String phText = FeatureReadinessTriage.toMarkdown(negative, phContext);
        check(!phText.contains("## Review required")
            && phText.contains("Excluded from this declared route")
            && phText.contains("does not exclude other routes"),
            "PH must retain raw evidence without claiming VN prerequisite applies");

        var unknownContext = new FeatureRouteApplicability.FeatureContext(null, null);
        var unknown = FeatureReadinessTriage.evaluate(flow, guards,
            FeatureRouteApplicability.inspect(root, flow, unknownContext));
        check(unknown.reviewCount() == 0 && unknown.unverifiedCount() > 0,
            "missing feature selectors remain unverified, not promoted");
        var nothing = FeatureReadinessTriage.evaluate(flow, guards,
            new FeatureRouteApplicability.Review(List.of(), false, 0));
        check(nothing.reviewCount() == 0 && nothing.findings().isEmpty(),
            "missing route evidence must not manufacture a finding");
    }

    private static void noFalseJoinAcrossSimilarNames() {
        String source = "parameter sample.Entry#process(java.lang.String)#0#token";
        String shared = "parameter sample.Shared#check(java.lang.String)#0#value";
        String sink = "local sample.Shared#check(java.lang.String)#key@2";
        var a = new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "src/Entry.java", "8", "sample.Entry", "process(java.lang.String)",
            source, shared, 0, "");
        var b = new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN,
            "src/Shared.java", "2", "sample.Shared", "check(java.lang.String)",
            shared, sink, null, "");
        var path = new FeatureFlowContext.ConnectedPath(
            "token", source, sink, List.of(a, b), FlowStatus.CONFIRMED);
        var flow = new FeatureFlowContext.Context(List.of(path), 1, false);
        var unrelatedGuard = new FeatureGuardEvidence.Guard(
            "src/Unrelated.java", 10, "sample.Unrelated#check(java.lang.String)",
            "value == null", List.of("value"),
            FeatureGuardEvidence.BranchEffect.RETURN_VALUE, "null");
        var guards = new FeatureGuardEvidence.Review(List.of(unrelatedGuard), 1, 3, false);
        var route = new FeatureRouteApplicability.RouteEvidence(
            "src/Entry.java", 1, "true", "sample.Entry#process(java.lang.String)",
            List.of(), FeatureRouteApplicability.Match.MATCHED_DECLARED_ROUTE);
        var routes = new FeatureRouteApplicability.Review(List.of(route), false, 3);
        var result = FeatureReadinessTriage.evaluate(flow, guards, routes);
        check(result.findings().isEmpty(),
            "same-named parameters in unrelated methods must not become a prerequisite");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
