package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import java.nio.file.Path;
import java.util.List;

public final class PrerequisiteProvenanceVerifierTest {
    public static void main(String[] args) {
        fictionalVnPositiveAndPhExcluded();
        strictSymbolsAndPartialBranches();
        System.out.println("PASS route-gated upstream prerequisite provenance");
    }

    private static void fictionalVnPositiveAndPhExcluded() {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String story = "Introduce beneficiary name validation for VN IBFT payments";
        check(!story.toLowerCase().contains("city"), "no hidden input hint in story");
        var discovered = FeaturePrerequisiteExplorer.investigate(story, facts, graph);
        var connected = FeatureFlowContext.discover(discovered, facts);
        var guards = FeatureGuardEvidence.inspect(root, connected);

        var vn = new FeatureRouteApplicability.FeatureContext("VN", "IBFT");
        var vnRoutes = FeatureRouteApplicability.inspect(root, connected, vn);
        var vnTriage = FeatureReadinessTriage.evaluate(connected, guards, vnRoutes);
        var checked = PrerequisiteProvenanceVerifier.verify(vnTriage, facts);
        check(checked.reviewFindings() > 0, "VN has selected input checks");
        var cityCode = checked.inputs().stream()
            .filter(input -> input.inputName().equals("cityCode"))
            .findFirst().orElseThrow(() -> new AssertionError("must discover cityCode without hint"));
        check(cityCode.hasPossibleNull(), "upstream conditional null origin should be surfaced");
        check(cityCode.branches().stream().anyMatch(b ->
            b.boundary() == PrerequisiteProvenanceVerifier.Boundary.POSSIBLE_NULL_ALTERNATIVE
            && b.confidence() == FlowStatus.PARTIAL
            && b.upstreamToInput().stream().anyMatch(h ->
                h.sourceFile().equals("payment-orchestrator/PaymentOrchestrator.java")
                && "null".equals(h.origin())
                && h.detail().contains("conditional"))),
            "null origin must be real analyzer evidence and retain PARTIAL");
        check(cityCode.branches().stream().noneMatch(b ->
            b.rootSymbol().equals("field com.paymentlens.paymentapi.PaymentRequest.DebtorAgent#cityCode")
            && b.confidence() == FlowStatus.CONFIRMED),
            "must not invent complete request field provenance");
        String vnReport = PrerequisiteProvenanceVerifier.toMarkdown(checked, root);
        check(vnReport.contains("possible null source found")
            && vnReport.contains("source:")
            && vnReport.contains("Full request-field provenance"),
            "report should contain code anchors and explicit unknowns");

        var ph = new FeatureRouteApplicability.FeatureContext("PH", "IBFT");
        var phTriage = FeatureReadinessTriage.evaluate(connected, guards,
            FeatureRouteApplicability.inspect(root, connected, ph));
        var excluded = PrerequisiteProvenanceVerifier.verify(phTriage, facts);
        check(excluded.inputs().isEmpty() && excluded.reviewFindings() == 0,
            "do not promote VN upstream potential-null finding for PH route");
        var unknown = FeatureReadinessTriage.evaluate(connected, guards,
            FeatureRouteApplicability.inspect(root, connected, null));
        check(PrerequisiteProvenanceVerifier.verify(unknown, facts).inputs().isEmpty(),
            "unverified route should not be promoted");
    }

    private static void strictSymbolsAndPartialBranches() {
        String parent = "local example.Svc#work()#token@3";
        String target = "parameter example.Svc#sink(java.lang.String)#0#token";
        String unrelated = "local other.Svc#work()#token@3";
        FlowFact link = fact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "example/Svc.java", "4", parent, target);
        FlowFact branch = fact(FlowStatus.PARTIAL, EvidenceKind.LOCAL_ORIGIN,
            "example/Svc.java", "3", "null", parent);
        FlowFact unrelatedFact = fact(FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN,
            "other/Svc.java", "3", "literal proven", unrelated);
        var path = new FeatureFlowContext.ConnectedPath(
            "token", target, "parameter java.util.Map#get(java.lang.Object)#0#arg0",
            List.of(link,
                fact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
                    "example/Svc.java", "5", target,
                    "parameter java.util.Map#get(java.lang.Object)#0#arg0")),
            FlowStatus.CONFIRMED);
        var guard = new FeatureGuardEvidence.Guard(
            "example/Svc.java", 10, "example.Svc#sink(java.lang.String)",
            "token == null", List.of("token"),
            FeatureGuardEvidence.BranchEffect.RETURN_VALUE, "null");
        var route = new FeatureRouteApplicability.RouteEvidence(
            "example/Router.java", 2, "example", "example.Svc#sink(java.lang.String)",
            List.of(), FeatureRouteApplicability.Match.MATCHED_DECLARED_ROUTE);
        var triage = new FeatureReadinessTriage.Review(List.of(
            new FeatureReadinessTriage.Finding(guard, route, List.of(path),
                FeatureReadinessTriage.Status.REVIEW_DECLARED_ROUTE)), false);
        var result = PrerequisiteProvenanceVerifier.verify(triage,
            List.of(link, branch, unrelatedFact));
        check(result.inputs().size() == 1, "only selected input");
        var input = result.inputs().get(0);
        check(input.branches().size() == 1 && input.hasPossibleNull(),
            "a real null alternative must be traced through exact symbols");
        check(input.branches().get(0).upstreamToInput().size() == 2,
            "must use actual two-hop source chain");
        check(input.branches().get(0).upstreamToInput().stream().noneMatch(unrelatedFact::equals),
            "similar field name in another method cannot join");
        check(input.branches().get(0).confidence() == FlowStatus.PARTIAL,
            "partial flow status cannot become confirmed");
        var missing = PrerequisiteProvenanceVerifier.verify(triage, List.of());
        check(missing.inputs().size() == 1
            && !missing.inputs().get(0).hasPossibleNull()
            && missing.inputs().get(0).branches().get(0).boundary()
                == PrerequisiteProvenanceVerifier.Boundary.UNTRACED_OR_EXTERNAL_SOURCE,
            "absence of evidence must stay UNKNOWN, not a missing-value defect");
    }

    private static FlowFact fact(FlowStatus status, EvidenceKind kind,
                                 String file, String line, String origin, String dest) {
        return new FlowFact(status, kind, file, line, "example.Svc", "work()",
            origin, dest, null, "");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
