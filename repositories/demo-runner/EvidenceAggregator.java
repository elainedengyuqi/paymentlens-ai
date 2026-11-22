package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.FieldAccess;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Groups graph and flow records that share a source location.
 * A group does not assert that those records describe the same relationship.
 */
public final class EvidenceAggregator {

    public enum EvidenceSource {
        DEPENDENCY_GRAPH,
        ARGUMENT_FLOW
    }

    public record Evidence(
        EvidenceSource source,
        String sourceFile,
        int line,
        String enclosingClass,
        String enclosingMethod,
        Invocation invocation,
        FieldAccess fieldAccess,
        FlowFact flowFact
    ) {
        public Evidence {
            int payloads = 0;
            if (invocation != null) {
                payloads++;
            }
            if (fieldAccess != null) {
                payloads++;
            }
            if (flowFact != null) {
                payloads++;
            }
            if (payloads != 1) {
                throw new IllegalArgumentException(
                    "Evidence requires exactly one of invocation, fieldAccess, or flowFact"
                );
            }
        }
    }

    public record EvidenceGroup(
        String sourceFile,
        int line,
        String enclosingClass,
        String enclosingMethod,
        List<Evidence> evidence
    ) {
        public EvidenceGroup {
            evidence = List.copyOf(evidence);
        }
    }

    private EvidenceAggregator() {
    }

    public static List<EvidenceGroup> aggregate(GraphAnalysis graph, List<FlowFact> facts) {
        Map<LocationKey, List<Evidence>> grouped = new LinkedHashMap<>();
        if (graph != null) {
            for (Invocation invocation : graph.invocations()) {
                add(grouped, fromInvocation(invocation));
            }
            for (FieldAccess fieldAccess : graph.fieldAccesses()) {
                add(grouped, fromFieldAccess(fieldAccess));
            }
        }
        if (facts != null) {
            for (FlowFact fact : facts) {
                add(grouped, fromFlowFact(fact));
            }
        }
        List<LocationKey> keys = new ArrayList<>(grouped.keySet());
        keys.sort(Comparator
            .comparing(LocationKey::sourceFile, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparingInt(LocationKey::line)
            .thenComparing(LocationKey::enclosingClass, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(LocationKey::enclosingMethod, Comparator.nullsFirst(Comparator.naturalOrder())));
        List<EvidenceGroup> groups = new ArrayList<>();
        for (LocationKey key : keys) {
            groups.add(new EvidenceGroup(
                key.sourceFile,
                key.line,
                key.enclosingClass,
                key.enclosingMethod,
                grouped.get(key)
            ));
        }
        return List.copyOf(groups);
    }

    private static void add(Map<LocationKey, List<Evidence>> grouped, Evidence evidence) {
        LocationKey key = new LocationKey(
            evidence.sourceFile(),
            evidence.line(),
            evidence.enclosingClass(),
            evidence.enclosingMethod()
        );
        grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(evidence);
    }

    private static Evidence fromInvocation(Invocation invocation) {
        return new Evidence(
            EvidenceSource.DEPENDENCY_GRAPH,
            invocation.file(),
            lineNumber(invocation.line()),
            invocation.sourceClass(),
            invocation.sourceMethod(),
            invocation,
            null,
            null
        );
    }

    private static Evidence fromFieldAccess(FieldAccess fieldAccess) {
        return new Evidence(
            EvidenceSource.DEPENDENCY_GRAPH,
            fieldAccess.file(),
            lineNumber(fieldAccess.line()),
            fieldAccess.sourceClass(),
            fieldAccess.sourceMethod(),
            null,
            fieldAccess,
            null
        );
    }

    private static Evidence fromFlowFact(FlowFact fact) {
        return new Evidence(
            EvidenceSource.ARGUMENT_FLOW,
            fact.sourceFile(),
            lineNumber(fact.line()),
            fact.enclosingClass(),
            fact.enclosingMethod(),
            null,
            null,
            fact
        );
    }

    private static int lineNumber(String line) {
        if (line == null) {
            return -1;
        }
        try {
            return Integer.parseInt(line);
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    private record LocationKey(String sourceFile, int line, String enclosingClass, String enclosingMethod) {
    }
}
