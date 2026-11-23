package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import java.nio.file.Path;
import java.util.List;

/**
 * Run from the repository root:
 * java --add-modules jdk.compiler -cp out com.paymentlens.demo.RequirementImpactCli
 *     "We are introducing VN IBFT Name Validation. What could be impacted?"
 */
public final class RequirementImpactCli {
    public static void main(String[] args) {
        if (args.length == 0 || String.join(" ", args).isBlank()) {
            System.err.println("Usage: RequirementImpactCli <requirement text>");
            System.exit(2);
        }
        String requirement = String.join(" ", args);
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        var analysis = RequirementImpactAnalyzer.analyze(requirement, facts);
        System.out.print(RequirementImpactAnalyzer.toMarkdown(requirement, analysis));
        if (analysis.outcome() != RequirementImpactAnalyzer.Outcome.SUPPORTED) {
            System.exit(3);
        }
    }
}
