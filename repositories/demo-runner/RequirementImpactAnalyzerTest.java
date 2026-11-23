package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.RequirementImpactAnalyzer.Outcome;
import java.nio.file.Path;
import java.util.List;

public final class RequirementImpactAnalyzerTest {
    private int passed;
    private int failed;

    public static void main(String[] args) {
        new RequirementImpactAnalyzerTest().run();
    }

    private void run() {
        // Only one real static analysis per test run.
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        check("VN IBFT Name Validation", facts, Outcome.SUPPORTED);
        check("We are introducing Vietnam IBFT Name Validation. Identify impacts.", facts, Outcome.SUPPORTED);
        check("Investigate VN IBFT CityCode dependency", facts, Outcome.SUPPORTED);
        check("We want a new Singapore payment routing flow", facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check("Please add payment transparency", facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check("CityCode is missing", facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check("We need name validation for every market", facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check("", facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check(null, facts, Outcome.UNSUPPORTED_REQUIREMENT);
        check("Vietnam name validation", List.of(), Outcome.MISSING_EVIDENCE);
        check("Vietnam name validation", null, Outcome.MISSING_EVIDENCE);

        reportAndScope(facts);
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed != 0) {
            System.exit(1);
        }
    }

    private void check(String requirement, List<FlowFact> facts, Outcome expected) {
        String label = String.valueOf(requirement) + " -> " + expected;
        try {
            var result = RequirementImpactAnalyzer.analyze(requirement, facts);
            assertThat(result.outcome() == expected, "outcome=" + result.outcome());
            if (expected == Outcome.SUPPORTED) {
                assertThat(result.findings().size() == 1, "finding count=" + result.findings().size());
                var finding = result.findings().get(0);
                assertThat(finding.pathEvidence().size() == 5, "path length");
                assertThat(finding.downstreamPathStatus() == ArgumentFlowAnalyzer.FlowStatus.CONFIRMED,
                    "downstream status");
                assertThat(finding.sourceProvenance() == ImpactFindingBuilder.SourceProvenance.PARTIAL_UPSTREAM,
                    "upstream status");
            } else {
                assertThat(result.findings().isEmpty(), "nonempty findings for unsupported/missing");
            }
            passed++;
            System.out.println("PASS " + label);
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL " + label + ": " + t);
        }
    }

    private void reportAndScope(List<FlowFact> facts) {
        try {
            String requirement = "We are introducing VN IBFT Name Validation.";
            var result = RequirementImpactAnalyzer.analyze(requirement, facts);
            var markdown = RequirementImpactAnalyzer.toMarkdown(requirement, result);
            assertThat(markdown.contains("Original source provenance:** NOT ESTABLISHED"),
                "provenance caveat missing");
            assertThat(markdown.contains("Analyst hypothesis:"), "analyst context missing");
            assertThat(markdown.contains("payment-orchestrator/PaymentOrchestrator.java:"),
                "code location missing");
            assertThat(markdown.contains("client-management/NameValidationConfig.java:"),
                "sink evidence missing");
            assertThat(!markdown.contains("Source provenance: CONFIRMED"), "overstated provenance");
            passed++;
            System.out.println("PASS rendered report keeps evidence and analyst context separate");
        } catch (Throwable t) {
            failed++;
            System.out.println("FAIL rendered report: " + t);
        }
    }

    private static void assertThat(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
