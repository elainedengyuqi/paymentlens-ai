package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Walks existing flow facts from one full symbol label to another.
 * A hop is used only when its origin is exactly the previous destination.
 */
public final class EvidenceChainBuilder {

    public enum TerminationReason {
        CYCLE,
        NULL_DESTINATION
    }

    public record EvidenceChain(
        String start,
        String target,
        FlowStatus status,
        List<FlowFact> hops
    ) {
        public EvidenceChain {
            hops = List.copyOf(hops);
        }
    }

    public record TerminatedPath(
        String start,
        String lastLabel,
        TerminationReason reason,
        FlowStatus status,
        List<FlowFact> hops
    ) {
        public TerminatedPath {
            hops = List.copyOf(hops);
        }
    }

    public record ChainTrace(
        List<EvidenceChain> chains,
        List<TerminatedPath> terminated
    ) {
        public ChainTrace {
            chains = List.copyOf(chains);
            terminated = List.copyOf(terminated);
        }
    }

    private EvidenceChainBuilder() {
    }

    public static ChainTrace trace(List<FlowFact> facts, String start, String target) {
        if (facts == null || facts.isEmpty() || start == null || target == null) {
            return new ChainTrace(List.of(), List.of());
        }
        Map<String, List<FlowFact>> byOrigin = new LinkedHashMap<>();
        for (FlowFact fact : facts) {
            if (fact == null || fact.origin() == null) {
                continue;
            }
            byOrigin.computeIfAbsent(fact.origin(), key -> new ArrayList<>()).add(fact);
        }
        List<EvidenceChain> chains = new ArrayList<>();
        List<TerminatedPath> terminated = new ArrayList<>();
        Set<String> visited = new LinkedHashSet<>();
        visited.add(start);
        walk(start, start, target, new ArrayList<>(), visited, byOrigin, chains, terminated);
        return new ChainTrace(chains, terminated);
    }

    private static void walk(
        String start,
        String current,
        String target,
        List<FlowFact> hops,
        Set<String> visited,
        Map<String, List<FlowFact>> byOrigin,
        List<EvidenceChain> chains,
        List<TerminatedPath> terminated
    ) {
        List<FlowFact> outgoing = byOrigin.get(current);
        if (outgoing == null) {
            return;
        }
        for (FlowFact fact : outgoing) {
            List<FlowFact> nextHops = new ArrayList<>(hops);
            nextHops.add(fact);
            String next = fact.destination();
            if (next == null) {
                terminated.add(new TerminatedPath(
                    start,
                    current,
                    TerminationReason.NULL_DESTINATION,
                    weakest(nextHops),
                    nextHops
                ));
                continue;
            }
            if (visited.contains(next)) {
                terminated.add(new TerminatedPath(
                    start,
                    current,
                    TerminationReason.CYCLE,
                    weakest(nextHops),
                    nextHops
                ));
                continue;
            }
            if (next.equals(target)) {
                chains.add(new EvidenceChain(start, target, weakest(nextHops), nextHops));
                continue;
            }
            visited.add(next);
            walk(start, next, target, nextHops, visited, byOrigin, chains, terminated);
            visited.remove(next);
        }
    }

    private static FlowStatus weakest(List<FlowFact> hops) {
        FlowStatus status = FlowStatus.CONFIRMED;
        for (FlowFact hop : hops) {
            if (hop.status() == FlowStatus.UNRESOLVED) {
                return FlowStatus.UNRESOLVED;
            }
            if (hop.status() == FlowStatus.PARTIAL) {
                status = FlowStatus.PARTIAL;
            }
        }
        return status;
    }
}
