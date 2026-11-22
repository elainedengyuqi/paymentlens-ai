package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.EvidenceChainBuilder.ChainTrace;
import com.paymentlens.demo.EvidenceChainBuilder.EvidenceChain;
import com.paymentlens.demo.EvidenceChainBuilder.TerminationReason;
import com.paymentlens.demo.EvidenceChainBuilder.TerminatedPath;

import java.util.List;

public class EvidenceChainBuilderTest {

    private static final String METHOD_A = "parameter Owner#m(java.lang.String)#0#cityCode";
    private static final String METHOD_B = "parameter Owner#n(java.lang.String)#1#cityCode";
    private static final String METHOD_C = "parameter Owner#p(java.lang.String)#0#city";
    private static final String METHOD_D = "parameter Owner#q(java.lang.String)#0#key";
    private static final String UNRELATED = "parameter Owner#other(java.lang.String)#0#cityCode";

    private int passed;
    private int failed;

    public static void main(String[] args) {
        new EvidenceChainBuilderTest().runAll();
    }

    private void runAll() {
        run("complete three-hop chain stays confirmed", this::completeChainStaysConfirmed);
        run("same parameter name in another method does not join", this::exactLabelDoesNotJoinUnrelatedMethod);
        run("partial hop keeps the chain partial", this::partialHopKeepsChainPartial);
        run("null destination terminates the path", this::nullDestinationTerminatesPath);
        run("multiple incoming origins stay separate paths", this::multipleIncomingOriginsStaySeparate);
        run("a cycle is not a completed path", this::cycleIsNotACompletedPath);
        run("no path to the target returns no chain", this::noPathReturnsNoChain);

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

    private void completeChainStaysConfirmed() {
        FlowFact first = binding(FlowStatus.CONFIRMED, METHOD_A, METHOD_B);
        FlowFact second = binding(FlowStatus.CONFIRMED, METHOD_B, METHOD_C);
        FlowFact third = binding(FlowStatus.CONFIRMED, METHOD_C, METHOD_D);
        ChainTrace trace = EvidenceChainBuilder.trace(List.of(first, second, third), METHOD_A, METHOD_D);
        EvidenceChain chain = onlyChain(trace, "three hop");
        check(chain.status() == FlowStatus.CONFIRMED, "status was " + chain.status());
        check(chain.hops().size() == 3, "hop count=" + chain.hops().size());
        check(chain.hops().get(0) == first, "first hop was replaced");
        check(chain.hops().get(1) == second, "second hop was replaced");
        check(chain.hops().get(2) == third, "third hop was replaced");
        check(trace.terminated().isEmpty(), "completed chain recorded a termination");
    }

    private void exactLabelDoesNotJoinUnrelatedMethod() {
        FlowFact first = binding(FlowStatus.CONFIRMED, METHOD_A, METHOD_B);
        FlowFact second = binding(FlowStatus.CONFIRMED, METHOD_B, METHOD_C);
        FlowFact unrelated = binding(FlowStatus.CONFIRMED, UNRELATED, METHOD_D);
        ChainTrace trace = EvidenceChainBuilder.trace(
            List.of(first, second, unrelated),
            METHOD_A,
            METHOD_C
        );
        EvidenceChain chain = onlyChain(trace, "exact label");
        check(chain.hops().size() == 2, "hop count=" + chain.hops().size());
        check(chain.hops().get(0) == first, "unrelated hop joined the chain");
        check(chain.hops().get(1) == second, "second hop was replaced");
        check(chain.status() == FlowStatus.CONFIRMED, "status was " + chain.status());

        ChainTrace decoy = EvidenceChainBuilder.trace(List.of(first, second, unrelated), UNRELATED, METHOD_C);
        check(decoy.chains().isEmpty(), "unrelated origin reached the target " + decoy.chains());
    }

    private void partialHopKeepsChainPartial() {
        String local = "local Owner#process()#cityCode@19";
        FlowFact partial = origin(FlowStatus.PARTIAL, METHOD_A, local);
        FlowFact confirmed = binding(FlowStatus.CONFIRMED, local, METHOD_B);
        ChainTrace trace = EvidenceChainBuilder.trace(List.of(partial, confirmed), METHOD_A, METHOD_B);
        EvidenceChain chain = onlyChain(trace, "partial");
        check(chain.status() == FlowStatus.PARTIAL, "status was " + chain.status());
        check(chain.hops().get(0) == partial, "partial fact was replaced");
        check(chain.hops().get(0).status() == FlowStatus.PARTIAL, "hop status changed");
        check(chain.hops().get(1) == confirmed, "confirmed hop was replaced");
    }

    private void nullDestinationTerminatesPath() {
        String mid = "parameter Owner#n(java.lang.String)#1#cityCode";
        FlowFact confirmed = binding(FlowStatus.CONFIRMED, METHOD_A, mid);
        FlowFact unresolved = binding(FlowStatus.UNRESOLVED, mid, null);
        ChainTrace trace = EvidenceChainBuilder.trace(List.of(confirmed, unresolved), METHOD_A, METHOD_D);
        check(trace.chains().isEmpty(), "null destination reached " + trace.chains());
        TerminatedPath stopped = onlyTerminated(trace, "null destination");
        check(stopped.reason() == TerminationReason.NULL_DESTINATION, "reason was " + stopped.reason());
        check(stopped.status() == FlowStatus.UNRESOLVED, "status was " + stopped.status());
        check(stopped.lastLabel().equals(mid), "last label was " + stopped.lastLabel());
        check(stopped.hops().get(0) == confirmed, "first hop was replaced");
        check(stopped.hops().get(1) == unresolved, "unresolved hop was replaced");
    }

    private void multipleIncomingOriginsStaySeparate() {
        String shared = "local Owner#process()#cityCode@19";
        String other = "parameter Owner#b()#0#cityCode";
        FlowFact partial = origin(FlowStatus.PARTIAL, METHOD_A, shared);
        FlowFact confirmedIn = binding(FlowStatus.CONFIRMED, other, shared);
        FlowFact onward = binding(FlowStatus.CONFIRMED, shared, METHOD_C);
        List<FlowFact> facts = List.of(partial, confirmedIn, onward);

        EvidenceChain fromPartial = onlyChain(
            EvidenceChainBuilder.trace(facts, METHOD_A, METHOD_C),
            "partial incoming"
        );
        check(fromPartial.status() == FlowStatus.PARTIAL, "partial path status was " + fromPartial.status());
        check(fromPartial.hops().size() == 2, "partial path hops=" + fromPartial.hops().size());
        check(fromPartial.hops().get(0) == partial, "partial incoming was dropped");
        check(!fromPartial.hops().contains(confirmedIn), "other origin joined the partial path");

        EvidenceChain fromConfirmed = onlyChain(
            EvidenceChainBuilder.trace(facts, other, METHOD_C),
            "confirmed incoming"
        );
        check(fromConfirmed.status() == FlowStatus.CONFIRMED, "confirmed path status was " + fromConfirmed.status());
        check(fromConfirmed.hops().get(0) == confirmedIn, "confirmed incoming was dropped");
        check(!fromConfirmed.hops().contains(partial), "partial origin joined the confirmed path");
    }

    private void cycleIsNotACompletedPath() {
        String again = "parameter Owner#n(java.lang.String)#1#cityCode";
        FlowFact forward = binding(FlowStatus.CONFIRMED, METHOD_A, again);
        FlowFact back = binding(FlowStatus.CONFIRMED, again, METHOD_A);
        FlowFact escape = binding(FlowStatus.CONFIRMED, again, METHOD_C);
        ChainTrace trace = EvidenceChainBuilder.trace(List.of(forward, back, escape), METHOD_A, METHOD_C);

        EvidenceChain chain = onlyChain(trace, "escape from cycle");
        check(chain.status() == FlowStatus.CONFIRMED, "escape status was " + chain.status());
        check(chain.hops().size() == 2, "escape hops=" + chain.hops().size());
        check(chain.hops().get(0) == forward, "forward hop was replaced");
        check(chain.hops().get(1) == escape, "cycle hop was reported as the completed path");

        TerminatedPath cycle = onlyTerminated(trace, "cycle");
        check(cycle.reason() == TerminationReason.CYCLE, "reason was " + cycle.reason());
        check(cycle.hops().get(1) == back, "cycle hop was dropped");
        check(cycle.status() == FlowStatus.CONFIRMED, "cycle status was " + cycle.status());
    }

    private void noPathReturnsNoChain() {
        FlowFact fact = binding(FlowStatus.CONFIRMED, METHOD_A, METHOD_B);
        ChainTrace trace = EvidenceChainBuilder.trace(List.of(fact), METHOD_A, METHOD_D);
        check(trace.chains().isEmpty(), "chains were " + trace.chains());
        check(trace.terminated().isEmpty(), "terminations were " + trace.terminated());
    }

    private static FlowFact binding(FlowStatus status, String origin, String destination) {
        return new FlowFact(
            status,
            EvidenceKind.ARGUMENT_BINDING,
            "Fixture.java",
            "1",
            "Owner",
            "m()",
            origin,
            destination,
            0,
            ""
        );
    }

    private static FlowFact origin(FlowStatus status, String origin, String destination) {
        return new FlowFact(
            status,
            EvidenceKind.LOCAL_ORIGIN,
            "Fixture.java",
            "1",
            "Owner",
            "m()",
            origin,
            destination,
            null,
            ""
        );
    }

    private static EvidenceChain onlyChain(ChainTrace trace, String label) {
        check(trace.chains().size() == 1, label + " chain count=" + trace.chains().size() + " " + trace.chains());
        return trace.chains().get(0);
    }

    private static TerminatedPath onlyTerminated(ChainTrace trace, String label) {
        check(trace.terminated().size() == 1,
            label + " termination count=" + trace.terminated().size() + " " + trace.terminated());
        return trace.terminated().get(0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
