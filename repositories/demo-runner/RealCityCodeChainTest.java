package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.EvidenceChainBuilder.ChainTrace;
import com.paymentlens.demo.EvidenceChainBuilder.EvidenceChain;

import java.nio.file.Path;
import java.util.List;

/**
 * Integration check against actual analyzer output, not hand-built FlowFacts.
 * Run from the repository root with the JDK compiler module available.
 */
public final class RealCityCodeChainTest {
    public static void main(String[] args) {
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(Path.of("repositories"));

        FlowFact incoming = unique(facts, fact ->
            fact.kind() == EvidenceKind.LOCAL_ORIGIN
                && fact.sourceFile().equals("payment-orchestrator/PaymentOrchestrator.java")
                && fact.status() == FlowStatus.PARTIAL
                && fact.destination() != null
                && fact.destination().contains("#cityCode@")
                && fact.detail().contains("conditional branch")
                && "null".equals(fact.origin()),
            "partial null branch entering processPayment cityCode");

        FlowFact sink = unique(facts, fact ->
            fact.kind() == EvidenceKind.ARGUMENT_BINDING
                && fact.sourceFile().equals("client-management/NameValidationConfig.java")
                && fact.origin() != null
                && fact.origin().contains("#key@")
                && fact.destination() != null
                && fact.destination().contains("java.util.Map#get(")
                && Integer.valueOf(0).equals(fact.argumentIndex()),
            "CMS Map.get(key) argument binding");

        String start = incoming.destination();
        String target = sink.destination();
        ChainTrace trace = EvidenceChainBuilder.trace(facts, start, target);
        check(!trace.chains().isEmpty(), "No cityCode local-to-Map.get chain found");
        EvidenceChain chain = trace.chains().stream()
            .filter(path -> path.hops().size() == 5
                && path.status() == FlowStatus.CONFIRMED
                && path.hops().get(path.hops().size() - 1).equals(sink))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected five-hop confirmed downstream path not found"));

        check(chain.hops().stream().allMatch(f -> f.status() == FlowStatus.CONFIRMED),
            "Downstream path contains a non-confirmed hop");
        check(facts.stream().anyMatch(f -> f.destination() != null
                && f.destination().equals(start)
                && f.status() == FlowStatus.PARTIAL),
            "Expected partial incoming origin evidence was not found");

        FlowFact getter = unique(facts, fact ->
            fact.kind() == EvidenceKind.RETURNS_FIELD
                && fact.sourceFile().equals("payment-api/PaymentRequest.java")
                && fact.origin() != null
                && fact.origin().endsWith("DebtorAgent#cityCode"),
            "DebtorAgent.cityCode getter field evidence");
        ChainTrace fromField = EvidenceChainBuilder.trace(facts, getter.origin(), target);
        check(fromField.chains().isEmpty(),
            "Unexpected full field-to-CMS chain: investigate provenance before claiming confirmation");

        System.out.println("PASS: real downstream cityCode -> CMS Map.get path");
        System.out.println("Start: " + start);
        System.out.println("Target: " + target);
        System.out.println("Downstream status: " + chain.status());
        for (FlowFact hop : chain.hops()) {
            System.out.println("  " + hop.status() + " " + hop.kind()
                + " " + hop.sourceFile() + ":" + hop.line());
            System.out.println("    " + hop.origin() + " -> " + hop.destination());
        }
        System.out.println("PASS: upstream local origin remains PARTIAL");
        System.out.println("PASS: full DebtorAgent.cityCode field provenance is NOT established");
    }

    private static FlowFact unique(List<FlowFact> facts,
                                   java.util.function.Predicate<FlowFact> predicate,
                                   String description) {
        List<FlowFact> matches = facts.stream().filter(predicate).toList();
        if (matches.size() != 1) {
            throw new AssertionError(description + ": expected one fact, found " + matches.size());
        }
        return matches.get(0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
