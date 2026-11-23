package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.ImpactFindingBuilder.BusinessContext;
import com.paymentlens.demo.ImpactFindingBuilder.ImpactFinding;
import com.paymentlens.demo.ImpactFindingBuilder.SourceProvenance;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;

/**
 * A BA-facing report for the fictional VN cityCode demo, grounded in actual
 * analyzer output. Business risk and questions below are example analyst
 * context, not automatically inferred from the source code.
 */
public final class ImpactFindingDemo {
    public static void main(String[] args) {
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));
        FlowFact branch = only(facts, fact ->
            fact.kind() == EvidenceKind.LOCAL_ORIGIN
                && fact.status() == FlowStatus.PARTIAL
                && "payment-orchestrator/PaymentOrchestrator.java".equals(fact.sourceFile())
                && "null".equals(fact.origin())
                && fact.destination() != null
                && fact.destination().contains("#cityCode@"),
            "cityCode conditional null branch");
        FlowFact sink = only(facts, fact ->
            fact.kind() == EvidenceKind.ARGUMENT_BINDING
                && "client-management/NameValidationConfig.java".equals(fact.sourceFile())
                && Integer.valueOf(0).equals(fact.argumentIndex())
                && fact.origin() != null && fact.origin().contains("#key@")
                && fact.destination() != null && fact.destination().contains("java.util.Map#get("),
            "CMS configuration Map.get binding");

        var trace = EvidenceChainBuilder.trace(facts, branch.destination(), sink.destination());
        BusinessContext context = new BusinessContext(
            "Vietnam IBFT — Name Validation lookup depends on CityCode",
            "SCPAY Core preprocessor / Client Management configuration lookup",
            "If CityCode is unavailable, the fictional demo lookup has no configuration "
                + "key and the preprocessor returns without sending the simulated NAPAS "
                + "Bene Enquiry. Production behavior and severity require independent confirmation.",
            List.of(
                "Where is the internal CityCode populated for a newly supported country?",
                "Why does the existing CMS configuration lookup require CityCode?",
                "Which test cases cover missing or unmapped CityCode and the expected error handling?"
            )
        );
        List<ImpactFinding> findings = ImpactFindingBuilder.fromTrace(trace, facts, context);
        if (findings.isEmpty()) {
            throw new AssertionError("No completed real cityCode downstream chain");
        }
        boolean verified = false;
        for (ImpactFinding finding : findings) {
            if (finding.pathEvidence().size() == 5
                && finding.downstreamPathStatus() == FlowStatus.CONFIRMED
                && finding.sourceProvenance() == SourceProvenance.PARTIAL_UPSTREAM) {
                System.out.println(ImpactFindingBuilder.toMarkdown(finding));
                verified = true;
                break;
            }
        }
        if (!verified) {
            throw new AssertionError("Expected five-hop confirmed downstream chain with partial upstream");
        }
        System.out.println("PASS: generated BA-facing finding from real analyzer output");
    }

    private static FlowFact only(List<FlowFact> facts, Predicate<FlowFact> predicate, String description) {
        List<FlowFact> matches = facts.stream().filter(predicate).toList();
        if (matches.size() != 1) {
            throw new AssertionError(description + ": expected one FlowFact, found " + matches.size());
        }
        return matches.get(0);
    }
}
