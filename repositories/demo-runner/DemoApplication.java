package com.paymentlens.demo;

import com.paymentlens.cms.NameValidationConfig;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.FieldAccess;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;
import com.paymentlens.demo.EvidenceAggregator.Evidence;
import com.paymentlens.demo.EvidenceAggregator.EvidenceGroup;
import com.paymentlens.orchestrator.PaymentOrchestrator;
import com.paymentlens.paymentapi.PaymentRequest;
import com.paymentlens.scpay.VietnamIbftPreprocessor;

import java.nio.file.Path;
import java.util.List;

public class DemoApplication {

    public static void main(String[] args) {
        NameValidationConfig config = new NameValidationConfig();
        VietnamIbftPreprocessor preprocessor = new VietnamIbftPreprocessor(config);
        PaymentOrchestrator orchestrator = new PaymentOrchestrator(preprocessor);

        System.out.println("PaymentLens AI demo");
        System.out.println("Bene Enquiry output is the existing simulated preprocessor behavior.");

        runScenario(orchestrator, "Scenario 1: countryCode VN, cityCode HANOI, currencyCode VND", "VN", "HANOI", "VND");
        runScenario(orchestrator, "Scenario 2: countryCode VN, cityCode HCMC, currencyCode VND", "VN", "HCMC", "VND");
        runScenario(orchestrator, "Scenario 3: countryCode VN, cityCode null, currencyCode VND", "VN", null, "VND");

        Path repositories = Path.of("repositories");
        System.out.println();
        System.out.println("Dependency Graph Analysis");
        GraphAnalysis graph = new DependencyGraphBuilder().analyze(repositories);
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(repositories);

        System.out.println();
        System.out.println("Evidence Groups");
        printEvidenceGroups(EvidenceAggregator.aggregate(graph, facts));
    }

    private static void printEvidenceGroups(List<EvidenceGroup> groups) {
        System.out.println("Groups: " + groups.size());
        for (EvidenceGroup group : groups) {
            System.out.println(group.enclosingClass() + " " + group.enclosingMethod());
            System.out.println("  " + group.sourceFile() + ":" + group.line());
            for (Evidence evidence : group.evidence()) {
                System.out.println(evidenceLine(evidence));
            }
        }
    }

    private static String evidenceLine(Evidence evidence) {
        Invocation invocation = evidence.invocation();
        if (invocation != null) {
            if (!invocation.resolved()) {
                return "  DEPENDENCY_GRAPH call resolved=false expression=" + invocation.expression();
            }
            return "  DEPENDENCY_GRAPH call resolved=true target="
                + invocation.targetClass() + "." + invocation.targetMethod()
                + " signature=" + invocation.signature();
        }
        FieldAccess fieldAccess = evidence.fieldAccess();
        if (fieldAccess != null) {
            return "  DEPENDENCY_GRAPH field " + fieldAccess.declaringClass() + "#" + fieldAccess.fieldName();
        }
        FlowFact fact = evidence.flowFact();
        StringBuilder line = new StringBuilder();
        line.append("  ARGUMENT_FLOW ").append(fact.status()).append(' ').append(fact.kind());
        line.append(" origin=").append(fact.origin());
        line.append(" destination=").append(fact.destination());
        if (fact.argumentIndex() != null) {
            line.append(" argument=").append(fact.argumentIndex());
        }
        if (!fact.detail().isEmpty()) {
            line.append(" detail=").append(fact.detail());
        }
        return line.toString();
    }

    private static void runScenario(
        PaymentOrchestrator orchestrator,
        String heading,
        String countryCode,
        String cityCode,
        String currencyCode
    ) {
        System.out.println();
        System.out.println(heading);

        PaymentRequest request = new PaymentRequest();
        request.setCountryCode(countryCode);
        request.setCurrencyCode(currencyCode);

        PaymentRequest.DebtorAgent debtorAgent = new PaymentRequest.DebtorAgent();
        debtorAgent.setCityCode(cityCode);
        request.setDebtorAgent(debtorAgent);

        orchestrator.processPayment(request);
    }
}
