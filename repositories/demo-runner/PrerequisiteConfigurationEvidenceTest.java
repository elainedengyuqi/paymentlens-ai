package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class PrerequisiteConfigurationEvidenceTest {
    public static void main(String[] args) throws Exception {
        fictionalDemoSnapshot();
        sameNamedMapsNeverJoin();
        System.out.println("PASS source-only configuration snapshot verification");
    }

    private static void fictionalDemoSnapshot() {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String story = "Introduce beneficiary name validation for VN IBFT payments";
        check(!story.toLowerCase().contains("city"), "no CityCode prompt hint");
        var discovered = FeaturePrerequisiteExplorer.investigate(story, facts, graph);
        var flow = FeatureFlowContext.discover(discovered, facts);
        var guards = FeatureGuardEvidence.inspect(root, flow);

        var vn = FeatureReadinessTriage.evaluate(flow, guards,
            FeatureRouteApplicability.inspect(root, flow,
                new FeatureRouteApplicability.FeatureContext("VN", "IBFT")));
        var config = PrerequisiteConfigurationEvidence.inspect(root, vn);
        check(!config.compilerErrors(), "analyzer should parse the fictional source");
        check(config.lookups().stream().anyMatch(l ->
                l.file().equals("client-management/NameValidationConfig.java")
                && l.mapField().contains("NameValidationConfig#configurations")
                && l.observedWrites().stream().anyMatch(w ->
                    w.key().equals("VN|HANOI|VND") && w.value().equals("true"))
                && l.observedWrites().stream().anyMatch(w ->
                    w.key().equals("VN|HCMC|VND") && w.value().equals("false"))),
            "literal configuration examples must be tied to the observed lookup's Map field");

        String report = PrerequisiteConfigurationEvidence.toMarkdown(config);
        check(report.contains("**NOT** live") && report.contains("UNKNOWN")
            && report.contains("VN|HANOI|VND") && report.contains("VN|HCMC|VND"),
            "do not overstate runtime configuration completeness");

        var ph = FeatureReadinessTriage.evaluate(flow, guards,
            FeatureRouteApplicability.inspect(root, flow,
                new FeatureRouteApplicability.FeatureContext("PH", "IBFT")));
        var excluded = PrerequisiteConfigurationEvidence.inspect(root, ph);
        check(excluded.lookups().isEmpty(),
            "a nonmatching declared feature route should not promote its config snapshot");

        var unknown = FeatureReadinessTriage.evaluate(flow, guards,
            FeatureRouteApplicability.inspect(root, flow, null));
        check(PrerequisiteConfigurationEvidence.inspect(root, unknown).lookups().isEmpty(),
            "unknown feature routing does not establish feature-specific config lookup");
    }

    private static void sameNamedMapsNeverJoin() throws Exception {
        Path root = Files.createTempDirectory("paymentlens-config-fixture");
        Path alpha = root.resolve("Alpha.java");
        Path beta = root.resolve("Beta.java");
        Files.writeString(alpha, """
            import java.util.*;
            public class Alpha {
                private final Map<String, Boolean> settings = new HashMap<>();
                public Alpha() { settings.put("ALPHA_KEY", true); }
                public Boolean lookup(String key) { return settings.get(key); }
            }
            """, StandardCharsets.UTF_8);
        Files.writeString(beta, """
            import java.util.*;
            public class Beta {
                private final Map<String, Boolean> settings = new HashMap<>();
                public Beta() { settings.put("BETA_KEY", false); }
                public Boolean lookup(String key) { return settings.get(key); }
            }
            """, StandardCharsets.UTF_8);

        String argument = "parameter Alpha#lookup(java.lang.String)#0#key";
        String sink = "parameter java.util.Map#get(java.lang.Object)#0#arg0";
        var edge = new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "Alpha.java", "5", "Alpha", "lookup(java.lang.String)",
            argument, sink, 0, "");
        var second = new FlowFact(FlowStatus.CONFIRMED, EvidenceKind.ARGUMENT_BINDING,
            "Alpha.java", "5", "Alpha", "lookup(java.lang.String)",
            "parameter Alpha#lookup(java.lang.String)#0#alias", argument, 0, "");
        var path = new FeatureFlowContext.ConnectedPath(
            "key", second.origin(), sink, List.of(second, edge), FlowStatus.CONFIRMED);
        var guard = new FeatureGuardEvidence.Guard(
            "Alpha.java", 4, "Alpha#lookup(java.lang.String)",
            "key != null", List.of("key"), FeatureGuardEvidence.BranchEffect.RETURN_VALUE,
            "null");
        var route = new FeatureRouteApplicability.RouteEvidence(
            "Alpha.java", 5, "true", "Alpha#lookup(java.lang.String)",
            List.of(), FeatureRouteApplicability.Match.MATCHED_DECLARED_ROUTE);
        var triage = new FeatureReadinessTriage.Review(List.of(
            new FeatureReadinessTriage.Finding(guard, route, List.of(path),
                FeatureReadinessTriage.Status.REVIEW_DECLARED_ROUTE)), false);
        var reviewed = PrerequisiteConfigurationEvidence.inspect(root, triage);
        check(reviewed.lookups().size() == 1, "only one selected Map.get");
        var lookup = reviewed.lookups().get(0);
        check(lookup.observedWrites().stream().anyMatch(w -> w.key().equals("ALPHA_KEY")),
            "must find literal put to same resolved Map field");
        check(lookup.observedWrites().stream().noneMatch(w -> w.key().equals("BETA_KEY")),
            "same field name in a different owner must not be joined");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
