package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.DependencyGraphBuilder.FieldAccess;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;
import com.paymentlens.demo.EvidenceAggregator.Evidence;
import com.paymentlens.demo.EvidenceAggregator.EvidenceGroup;
import com.paymentlens.demo.EvidenceAggregator.EvidenceSource;

import java.util.List;

public class EvidenceAggregatorTest {

    private int passed;
    private int failed;

    public static void main(String[] args) {
        new EvidenceAggregatorTest().runAll();
    }

    private void runAll() {
        run("same location groups a call and a flow fact", this::sameLocationGroupsCallAndFlow);
        run("different lines stay apart", this::differentLinesStayApart);
        run("different files or methods stay apart", this::differentFilesOrMethodsStayApart);
        run("multiple calls at one location are preserved", this::multipleCallsAtOneLocationArePreserved);
        run("flow status is unchanged", this::flowStatusIsUnchanged);
        run("invocation resolved flag is unchanged", this::invocationResolvedFlagIsUnchanged);
        run("field access has no invented confidence", this::fieldAccessHasNoInventedConfidence);
        run("empty input produces an empty result", this::emptyInputProducesEmptyResult);
        run("evidence rejects zero or multiple payloads", this::evidenceRejectsZeroOrMultiplePayloads);

        System.out.println();
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private void run(String name, Runnable test) {
        try {
            test.run();
            passed++;
            System.out.println("PASS " + name);
        } catch (AssertionError failure) {
            failed++;
            System.out.println("FAIL " + name + ": " + failure.getMessage());
        } catch (Throwable unexpected) {
            failed++;
            System.out.println("FAIL " + name + ": " + unexpected);
        }
    }

    private void sameLocationGroupsCallAndFlow() {
        Invocation call = call("payment-orchestrator/PaymentOrchestrator.java", "26", OWNER, PROCESS, true);
        FlowFact fact = fact(FlowStatus.CONFIRMED, "payment-orchestrator/PaymentOrchestrator.java", "26", OWNER, PROCESS);
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(call), List.of()), List.of(fact));
        EvidenceGroup group = only(groups, "same location");
        check(group.evidence().size() == 2, "evidence count=" + group.evidence().size());
        check(group.evidence().get(0).invocation() == call, "call payload was not preserved");
        check(group.evidence().get(1).flowFact() == fact, "flow payload was not preserved");
        check(group.line() == 26, "line was " + group.line());
    }

    private void differentLinesStayApart() {
        Invocation early = call("payment-orchestrator/PaymentOrchestrator.java", "38", OWNER, INVOKE, true);
        Invocation late = call("payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS, true);
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(early, late), List.of()), List.of());
        check(groups.size() == 2, "group count=" + groups.size());
        check(groups.get(0).line() == 21, "first line was " + groups.get(0).line());
        check(groups.get(1).line() == 38, "second line was " + groups.get(1).line());
        check(groups.get(0).evidence().size() == 1, "line 21 was merged");
        check(groups.get(1).evidence().size() == 1, "line 38 was merged");
    }

    private void differentFilesOrMethodsStayApart() {
        String file = "payment-orchestrator/PaymentOrchestrator.java";
        Invocation orchestrator = call(file, "24", OWNER, PROCESS, true);
        Invocation otherFile = call("scpay-core/VietnamIbftPreprocessor.java", "24", PREPROCESSOR, PROCESS, true);
        Invocation otherMethod = call(file, "24", OWNER, INVOKE, true);
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(
            graph(List.of(orchestrator, otherFile, otherMethod), List.of()),
            List.of()
        );
        check(groups.size() == 3, "group count=" + groups.size());
        check(groups.get(0).sourceFile().equals(file) && groups.get(0).enclosingMethod().equals(INVOKE),
            "order was " + groups);
        check(groups.get(1).sourceFile().equals(file) && groups.get(1).enclosingMethod().equals(PROCESS),
            "order was " + groups);
        check(groups.get(2).sourceFile().startsWith("scpay-core/") && groups.get(2).enclosingClass().equals(PREPROCESSOR),
            "order was " + groups);
    }

    private void multipleCallsAtOneLocationArePreserved() {
        Invocation first = unresolvedCall("payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS, "getDebtorAgent()");
        Invocation second = call("payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS, true);
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(first, second), List.of()), List.of());
        EvidenceGroup group = only(groups, "one location");
        check(group.evidence().size() == 2, "evidence count=" + group.evidence().size());
        check(group.evidence().get(0).invocation() == first, "first call was dropped");
        check(group.evidence().get(1).invocation() == second, "second call was dropped");
        check(!group.evidence().get(0).invocation().resolved(), "first call was marked resolved");
        check(group.evidence().get(1).invocation().resolved(), "second call lost resolved");
    }

    private void flowStatusIsUnchanged() {
        FlowFact partial = fact(FlowStatus.PARTIAL, "payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS);
        FlowFact unresolved = fact(FlowStatus.UNRESOLVED, "payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS);
        Invocation call = call("payment-orchestrator/PaymentOrchestrator.java", "21", OWNER, PROCESS, true);
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(call), List.of()), List.of(partial, unresolved));
        EvidenceGroup group = only(groups, "status group");
        check(group.evidence().get(1).flowFact().status() == FlowStatus.PARTIAL, "partial status changed");
        check(group.evidence().get(2).flowFact().status() == FlowStatus.UNRESOLVED, "unresolved status changed");
        check(group.evidence().get(1).flowFact() == partial, "partial fact was copied");
    }

    private void invocationResolvedFlagIsUnchanged() {
        Invocation unresolved = unresolvedCall("Fixture.java", "3", "Fixture", "unresolvedFixture()", "UnknownType.missing(cityCode)");
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(unresolved), List.of()), List.of());
        Invocation preserved = only(groups, "unresolved call").evidence().get(0).invocation();
        check(preserved == unresolved, "invocation was copied");
        check(!preserved.resolved(), "resolved flag changed");
        check(preserved.targetClass() == null, "unresolved call gained a target");
    }

    private void fieldAccessHasNoInventedConfidence() {
        FieldAccess field = new FieldAccess(DEBTOR, "getCityCode()", "payment-api/PaymentRequest.java", "47", DEBTOR, "cityCode");
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(graph(List.of(), List.of(field)), List.of());
        Evidence evidence = only(groups, "field").evidence().get(0);
        check(evidence.source() == EvidenceSource.DEPENDENCY_GRAPH, "source was " + evidence.source());
        check(evidence.fieldAccess() == field, "field payload was copied");
        check(evidence.invocation() == null, "field became a call");
        check(evidence.flowFact() == null, "field gained a flow status");
    }

    private void emptyInputProducesEmptyResult() {
        List<EvidenceGroup> groups = EvidenceAggregator.aggregate(new GraphAnalysis(List.of(), List.of()), List.of());
        check(groups.isEmpty(), "groups were " + groups);
    }

    private void evidenceRejectsZeroOrMultiplePayloads() {
        expectInvalid(() -> new Evidence(EvidenceSource.DEPENDENCY_GRAPH, "a", 1, "c", "m()", null, null, null));
        Invocation call = call("a", "1", "c", "m()", true);
        FieldAccess field = new FieldAccess("c", "m()", "a", "1", "c", "cityCode");
        FlowFact fact = fact(FlowStatus.CONFIRMED, "a", "1", "c", "m()");
        expectInvalid(() -> new Evidence(EvidenceSource.DEPENDENCY_GRAPH, "a", 1, "c", "m()", call, field, null));
        expectInvalid(() -> new Evidence(EvidenceSource.ARGUMENT_FLOW, "a", 1, "c", "m()", call, null, fact));
        expectInvalid(() -> new Evidence(EvidenceSource.DEPENDENCY_GRAPH, "a", 1, "c", "m()", call, field, fact));
    }

    private static void expectInvalid(Runnable construction) {
        try {
            construction.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("invalid evidence was accepted");
    }

    private static GraphAnalysis graph(List<Invocation> invocations, List<FieldAccess> fieldAccesses) {
        return new GraphAnalysis(invocations, fieldAccesses);
    }

    private static Invocation call(String file, String line, String sourceClass, String sourceMethod, boolean resolved) {
        return new Invocation(
            sourceClass,
            sourceMethod,
            file,
            line,
            resolved,
            resolved ? "com.paymentlens.orchestrator.PaymentOrchestrator" : null,
            resolved ? "invokeScpayCore" : null,
            resolved ? "(java.lang.String,java.lang.String,java.lang.String)void" : null,
            "invokeScpayCore(countryCode, cityCode, currencyCode)"
        );
    }

    private static Invocation unresolvedCall(
        String file,
        String line,
        String sourceClass,
        String sourceMethod,
        String expression
    ) {
        return new Invocation(sourceClass, sourceMethod, file, line, false, null, null, null, expression);
    }

    private static FlowFact fact(FlowStatus status, String file, String line, String enclosingClass, String enclosingMethod) {
        return new FlowFact(
            status,
            EvidenceKind.ARGUMENT_BINDING,
            file,
            line,
            enclosingClass,
            enclosingMethod,
            "local cityCode",
            "parameter #1#cityCode",
            1,
            ""
        );
    }

    private static EvidenceGroup only(List<EvidenceGroup> groups, String label) {
        check(groups.size() == 1, label + " count=" + groups.size() + " " + groups);
        return groups.get(0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final String OWNER = "com.paymentlens.orchestrator.PaymentOrchestrator";
    private static final String PREPROCESSOR = "com.paymentlens.scpay.VietnamIbftPreprocessor";
    private static final String DEBTOR = "com.paymentlens.paymentapi.PaymentRequest.DebtorAgent";
    private static final String PROCESS = "processPayment(com.paymentlens.paymentapi.PaymentRequest)";
    private static final String INVOKE = "invokeScpayCore(java.lang.String, java.lang.String, java.lang.String)";
}
