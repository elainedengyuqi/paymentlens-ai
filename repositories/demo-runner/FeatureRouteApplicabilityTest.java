package com.paymentlens.demo;

import com.paymentlens.cms.NameValidationConfig;
import com.paymentlens.orchestrator.PaymentOrchestrator;
import com.paymentlens.paymentapi.PaymentRequest;
import com.paymentlens.scpay.VietnamIbftPreprocessor;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

public final class FeatureRouteApplicabilityTest {
    public static void main(String[] args) {
        Path root = Path.of("repositories");
        var facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        String requirement = "Introduce beneficiary name validation for VN IBFT payments";
        check(!requirement.toLowerCase().contains("city"), "do not hint cityCode");
        var discovery = FeaturePrerequisiteExplorer.investigate(requirement, facts, graph);
        var flow = FeatureFlowContext.discover(discovery, facts);
        check(flow.paths().stream().anyMatch(p -> p.inputName().equals("cityCode")),
            "investigation must independently discover hidden input");

        var positive = FeatureRouteApplicability.inspect(root, flow,
            new FeatureRouteApplicability.FeatureContext("VN", "IBFT"));
        check(!positive.compilerErrors(), "route parser should compile the full source set");
        check(positive.routes().stream().anyMatch(r ->
            r.match() == FeatureRouteApplicability.Match.MATCHED_DECLARED_ROUTE
            && r.targetMethod().contains("PaymentOrchestrator#invokeScpayCore")
            && r.criteria().stream().anyMatch(c ->
                c.selector().equals("market") && c.literal().equals("VN"))
            && r.criteria().stream().anyMatch(c ->
                c.selector().equals("paymentType") && c.literal().equals("IBFT"))),
            "VN IBFT should match guarded call and expose source predicates");
        check(positive.routes().stream().allMatch(r -> r.line() > 0
            && r.file().equals("payment-orchestrator/PaymentOrchestrator.java")),
            "route evidence must have real orchestrator source line");

        var negativeMarket = FeatureRouteApplicability.inspect(root, flow,
            new FeatureRouteApplicability.FeatureContext("PH", "IBFT"));
        check(negativeMarket.routes().stream().anyMatch(r ->
                r.match() == FeatureRouteApplicability.Match.NOT_MATCHED_DECLARED_ROUTE),
            "PH IBFT must not match the VN-only guarded branch");
        var negativeType = FeatureRouteApplicability.inspect(root, flow,
            new FeatureRouteApplicability.FeatureContext("VN", "BATCH"));
        check(negativeType.routes().stream().anyMatch(r ->
                r.match() == FeatureRouteApplicability.Match.NOT_MATCHED_DECLARED_ROUTE),
            "VN non-IBFT must not match the guarded branch");

        var unknown = FeatureRouteApplicability.inspect(root, flow, null);
        check(unknown.routes().stream().allMatch(r ->
                r.match() == FeatureRouteApplicability.Match.UNEVALUATED),
            "no structured feature context must not be guessed from requirement text");
        var ungrounded = FeatureRouteApplicability.inspect(root,
            new FeatureFlowContext.Context(List.of(), 0, false),
            new FeatureRouteApplicability.FeatureContext("VN", "IBFT"));
        check(ungrounded.routes().isEmpty(),
            "without relevant connected code facts no route may be promoted");
        String report = FeatureRouteApplicability.toMarkdown(positive,
            new FeatureRouteApplicability.FeatureContext("VN", "IBFT"));
        check(report.contains("NOT proof") && report.contains("UNKNOWN"),
            "report must not claim production routing completeness");

        check(run("VN", "IBFT", "HANOI").contains("Sending Bene Enquiry"),
            "VN IBFT with configured city should proceed in demo");
        check(run("VN", "IBFT", null).contains("Transaction stuck in Preprocessor"),
            "VN IBFT missing city should reach the config-unavailable demo path");
        check(run("PH", "IBFT", null).contains("route not selected"),
            "PH IBFT must be a negative market example");
        check(!run("PH", "IBFT", null).contains("Transaction stuck in Preprocessor"),
            "PH IBFT must not be mislabeled as VN config failure");
        check(run("VN", "BATCH", null).contains("route not selected"),
            "VN non-IBFT must be a negative type example");
        System.out.println("PASS feature route applicability, negative markets/types, and demo behavior");
    }

    private static String run(String market, String type, String city) {
        PaymentRequest request = new PaymentRequest();
        request.setCountryCode(market);
        request.setPaymentType(type);
        request.setCurrencyCode("VND");
        var agent = new PaymentRequest.DebtorAgent();
        agent.setCityCode(city);
        request.setDebtorAgent(agent);
        var orchestrator = new PaymentOrchestrator(
            new VietnamIbftPreprocessor(new NameValidationConfig()));
        PrintStream previous = System.out;
        var buffer = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
            orchestrator.processPayment(request);
        } finally {
            System.setOut(previous);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
