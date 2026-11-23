package com.paymentlens.demo;

import java.nio.file.Path;

/**
 * Independent candidate-evidence retrieval CLI.
 * Unlike RequirementImpactCli, this does NOT generate a business impact finding.
 */
public final class EvidenceRetrievalCli {
    public static void main(String[] args) {
        if (args.length == 0 || String.join(" ", args).isBlank()) {
            System.err.println("Usage: EvidenceRetrievalCli <requirement text>");
            System.exit(2);
        }
        String requirement = String.join(" ", args);
        var facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        var graph = new DependencyGraphBuilder().analyze(Path.of("repositories"));
        var hits = RequirementEvidenceRetriever.retrieve(requirement, facts, graph, 15);
        System.out.print(RequirementEvidenceRetriever.toMarkdown(requirement, hits));
    }
}
