package com.paymentlens.demo;

import java.nio.file.Path;
import java.util.Arrays;

/**
 * Read-only first slice of feature-first investigation.
 *
 * Usage: FeaturePrerequisiteCli [--root source-directory] [--market market] [--payment-type type] requirement text
 */
public final class FeaturePrerequisiteCli {
    private FeaturePrerequisiteCli() {}

    public static void main(String[] args) {
        int start = 0;
        Path root = Path.of("repositories");
        String market = null;
        String paymentType = null;
        while (start < args.length) {
            if (start + 1 >= args.length) break;
            if ("--root".equals(args[start])) {
                root = Path.of(args[start + 1]);
            } else if ("--market".equals(args[start])) {
                market = args[start + 1];
            } else if ("--payment-type".equals(args[start])) {
                paymentType = args[start + 1];
            } else {
                break;
            }
            start += 2;
        }
        if (args.length <= start) {
            System.err.println("Usage: FeaturePrerequisiteCli [--root source-directory] [--market market] [--payment-type type] requirement text");
            System.exit(2);
            return;
        }
        String requirement = String.join(" ", Arrays.copyOfRange(args, start, args.length)).trim();
        if (requirement.isBlank()) {
            System.err.println("Enter a nonempty feature requirement.");
            System.exit(2);
            return;
        }
        var facts = ArgumentFlowAnalyzer.analyze(root);
        // The existing dependency builder also prints its raw graph; no source is executed.
        var graph = new DependencyGraphBuilder().analyze(root);
        var result = FeaturePrerequisiteExplorer.investigate(requirement, facts, graph);
        System.out.println(FeaturePrerequisiteExplorer.toMarkdown(requirement, result));
        var review = FeatureEvidenceReview.review(root, result, graph);
        System.out.println(FeatureEvidenceReview.toMarkdown(review));
        var connected = FeatureFlowContext.discover(result, facts);
        System.out.println(FeatureFlowContext.toMarkdown(connected));
        var guards = FeatureGuardEvidence.inspect(root, connected);
        System.out.println(FeatureGuardEvidence.toMarkdown(guards));
        var feature = new FeatureRouteApplicability.FeatureContext(market, paymentType);
        var routes = FeatureRouteApplicability.inspect(root, connected, feature);
        System.out.println(FeatureRouteApplicability.toMarkdown(routes, feature));
        var triage = FeatureReadinessTriage.evaluate(connected, guards, routes);
        System.out.println(FeatureReadinessTriage.toMarkdown(triage, feature));
        var upstream = PrerequisiteProvenanceVerifier.verify(triage, facts);
        System.out.println(PrerequisiteProvenanceVerifier.toMarkdown(upstream, root));
        var configEvidence = PrerequisiteConfigurationEvidence.inspect(root, triage);
        System.out.println(PrerequisiteConfigurationEvidence.toMarkdown(configEvidence));
    }
}
