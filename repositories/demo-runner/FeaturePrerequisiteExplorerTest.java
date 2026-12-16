package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;
import java.nio.file.Path;
import java.util.List;

/** Regression: no feature, field, or market names are hardcoded in the explorer. */
public final class FeaturePrerequisiteExplorerTest {
    public static void main(String[] args) {
        syntheticSharedLogicTest();
        fictionalVnInvestigationTest();
        System.out.println("PASS feature-seeded prerequisite candidate exploration");
    }

    private static void syntheticSharedLogicTest() {
        FlowFact entry = new FlowFact(
            FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN,
            "order/OrderWorkflow.java", "10",
            "test.OrderWorkflow", "placeOrder(java.lang.String)",
            "parameter test.OrderWorkflow#placeOrder(java.lang.String)#0#orderId",
            "local test.OrderWorkflow#placeOrder(java.lang.String)#ref@10", null, "");
        FlowFact shared = new FlowFact(
            FlowStatus.CONFIRMED, EvidenceKind.LOCAL_ORIGIN,
            "common/SharedValidator.java", "20",
            "test.SharedValidator", "check(int)",
            "parameter test.SharedValidator#check(int)#0#limit",
            "local test.SharedValidator#check(int)#tmp@20", null, "");
        Invocation call = new Invocation(
            "test.OrderWorkflow", "placeOrder(java.lang.String)",
            "order/OrderWorkflow.java", "12", true,
            "test.SharedValidator", "check", "(int)void", "validator.check");
        var discovered = FeaturePrerequisiteExplorer.investigate(
            "Investigate the order workflow", List.of(entry, shared),
            new GraphAnalysis(List.of(call), List.of()));
        check(discovered.inputCandidates().stream().anyMatch(
            c -> c.inputName().equals("limit") && !c.mentionedInRequirement()),
            "must reach a shared class with no matching story terms");

        Invocation unresolved = new Invocation(
            "test.OrderWorkflow", "placeOrder(java.lang.String)",
            "order/OrderWorkflow.java", "12", false,
            "test.SharedValidator", "check", "(int)void", "validator.check");
        var stopped = FeaturePrerequisiteExplorer.investigate(
            "Investigate the order workflow", List.of(entry, shared),
            new GraphAnalysis(List.of(unresolved), List.of()));
        check(stopped.inputCandidates().stream().noneMatch(c -> c.inputName().equals("limit")),
            "unresolved calls must not create dependency links");

        var unrelated = FeaturePrerequisiteExplorer.investigate(
            "A quasar heliosphere feature", List.of(entry, shared),
            new GraphAnalysis(List.of(call), List.of()));
        check(unrelated.inputCandidates().isEmpty(), "unrelated requirement must not create findings");
    }

    private static void fictionalVnInvestigationTest() {
        Path root = Path.of("repositories");
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(root);
        GraphAnalysis graph = new DependencyGraphBuilder().analyze(root);
        String requirement = "Introduce beneficiary name validation for VN IBFT payments";
        check(!requirement.toLowerCase().contains("city"), "test must not reveal target field");
        var result = FeaturePrerequisiteExplorer.investigate(requirement, facts, graph);
        check(result.inputCandidates().stream().anyMatch(c ->
                c.evidence().sourceFile().equals("client-management/NameValidationConfig.java")
                && c.inputName().equals("city")),
            "must discover an unmentioned city configuration input from source evidence");
        check(result.inputCandidates().stream().anyMatch(c -> !c.mentionedInRequirement()),
            "must surface at least one input absent from the story");
        String rendered = FeaturePrerequisiteExplorer.toMarkdown(requirement, result);
        check(rendered.contains("not automatically required")
            && rendered.contains("Missing upstream evidence")
            && !rendered.contains("CityCode is missing"),
            "must not claim a required input or absent source without proof");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
