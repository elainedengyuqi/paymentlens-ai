package com.paymentlens.demo;

import java.nio.file.Path;

/**
 * Searches real Java evidence and reports candidate multi-hop exact-label
 * paths. This does NOT generate a business impact finding.
 */
public final class AutomaticEvidencePathCli {
    public static void main(String[] args) {
        if (args.length == 0 || String.join(" ", args).isBlank()) {
            System.err.println("Usage: AutomaticEvidencePathCli <BA requirement>");
            System.exit(2);
        }
        String requirement = String.join(" ", args);
        var facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        var graph = new DependencyGraphBuilder().analyze(Path.of("repositories"));
        var retrieved = RequirementEvidenceRetriever.retrieve(requirement, facts, graph, 20);
        var discovery = AutomaticEvidencePathFinder.discover(retrieved, facts);
        System.out.print(AutomaticEvidencePathFinder.toMarkdown(requirement, discovery));
    }
}
