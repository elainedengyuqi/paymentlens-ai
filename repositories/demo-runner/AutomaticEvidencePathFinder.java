package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.RequirementEvidenceRetriever.Hit;
import com.paymentlens.demo.RequirementEvidenceRetriever.Retrieval;
import com.paymentlens.demo.RequirementEvidenceRetriever.Type;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Discovers exact-label FlowFact paths seeded by lexical candidate evidence.
 * A discovered path is NOT a business impact finding and does not establish
 * original API field provenance. Method/field hits never become flow edges.
 */
public final class AutomaticEvidencePathFinder {

    public enum EndReason {
        NO_FURTHER_EVIDENCE, NULL_DESTINATION, CYCLE, DEPTH_LIMIT
    }

    public record CandidatePath(
        String start,
        String lastLabel,
        List<FlowFact> hops,
        FlowStatus weakestStatus,
        EndReason endReason,
        List<String> seedMatchedTerms
    ) {
        public CandidatePath {
            hops = List.copyOf(hops);
            seedMatchedTerms = List.copyOf(seedMatchedTerms);
        }
    }

    public record Discovery(
        List<CandidatePath> paths,
        int acceptedSeeds,
        boolean truncated
    ) {
        public Discovery { paths = List.copyOf(paths); }
    }

    private static final int MAX_DEPTH = 8;
    private static final int MAX_PATHS = 12;
    private static final int MAX_SEEDS = 30;

    private AutomaticEvidencePathFinder() {}

    public static Discovery discover(Retrieval retrieved, List<FlowFact> allFacts) {
        if (retrieved == null || allFacts == null || allFacts.isEmpty()
                || retrieved.terms().isEmpty()) {
            return new Discovery(List.of(), 0, false);
        }

        // Build graph ONLY from original flow facts. Exclude unresolved/no-target
        // edges from connecting nodes; they can terminate a reported prefix.
        Map<String, List<FlowFact>> edges = new LinkedHashMap<>();
        for (FlowFact fact : allFacts) {
            if (fact == null || fact.origin() == null || fact.origin().isBlank()) continue;
            edges.computeIfAbsent(fact.origin(), ignored -> new ArrayList<>()).add(fact);
        }

        Map<String, List<String>> seeds = new LinkedHashMap<>();
        for (Hit hit : retrieved.hits()) {
            if (hit.type() != Type.FLOW_FACT || !(hit.evidence() instanceof FlowFact fact)
                    || fact.origin() == null || fact.origin().isBlank()) continue;
            // Source itself must match the requirement, not merely the containing
            // method/class or the destination; avoids promoting incidental hits.
            Set<String> originTerms = new HashSet<>(RequirementEvidenceRetriever.tokens(fact.origin()));
            List<String> matching = new ArrayList<>();
            for (String term : retrieved.terms()) {
                if (originTerms.contains(term)) matching.add(term);
            }
            if (matching.isEmpty()) continue;
            seeds.putIfAbsent(fact.origin(), matching);
            if (seeds.size() == MAX_SEEDS) break;
        }

        List<CandidatePath> found = new ArrayList<>();
        Set<String> emitted = new LinkedHashSet<>();
        boolean[] truncated = {false};
        for (Map.Entry<String, List<String>> seed : seeds.entrySet()) {
            if (found.size() == MAX_PATHS) { truncated[0] = true; break; }
            Set<String> visited = new LinkedHashSet<>();
            visited.add(seed.getKey());
            walk(seed.getKey(), seed.getKey(), seed.getValue(), edges,
                new ArrayList<>(), visited, found, emitted, truncated);
        }
        return new Discovery(found, seeds.size(), truncated[0]);
    }

    private static void walk(
        String start, String current, List<String> terms,
        Map<String, List<FlowFact>> edges, List<FlowFact> hops,
        Set<String> visited, List<CandidatePath> found,
        Set<String> emitted, boolean[] truncated
    ) {
        if (found.size() >= MAX_PATHS) { truncated[0] = true; return; }
        if (hops.size() >= MAX_DEPTH) {
            emit(start, current, terms, hops, EndReason.DEPTH_LIMIT, found, emitted);
            truncated[0] = true;
            return;
        }
        List<FlowFact> outgoing = edges.get(current);
        if (outgoing == null || outgoing.isEmpty()) {
            emit(start, current, terms, hops, EndReason.NO_FURTHER_EVIDENCE, found, emitted);
            return;
        }
        for (FlowFact edge : outgoing) {
            if (found.size() >= MAX_PATHS) { truncated[0] = true; return; }
            List<FlowFact> nextHops = new ArrayList<>(hops);
            nextHops.add(edge);
            String dest = edge.destination();
            if (dest == null || dest.isBlank()) {
                emit(start, current, terms, nextHops, EndReason.NULL_DESTINATION, found, emitted);
            } else if (visited.contains(dest)) {
                emit(start, current, terms, nextHops, EndReason.CYCLE, found, emitted);
            } else {
                visited.add(dest);
                walk(start, dest, terms, edges, nextHops, visited, found, emitted, truncated);
                visited.remove(dest);
            }
        }
    }

    private static void emit(
        String start, String last, List<String> terms,
        List<FlowFact> hops, EndReason reason,
        List<CandidatePath> found, Set<String> emitted
    ) {
        // Single isolated facts are not presented as multi-hop evidence paths.
        if (hops.size() < 2) return;
        StringBuilder signature = new StringBuilder(start).append('|').append(reason);
        for (FlowFact hop : hops) {
            signature.append('|').append(hop.sourceFile()).append(':').append(hop.line())
                .append(':').append(hop.kind()).append(':').append(hop.origin())
                .append("->").append(hop.destination()).append(':').append(hop.status());
        }
        if (!emitted.add(signature.toString())) return;
        if (found.size() >= MAX_PATHS) return;
        FlowStatus weakest = FlowStatus.CONFIRMED;
        for (FlowFact hop : hops) {
            if (hop.status() == FlowStatus.UNRESOLVED) { weakest = FlowStatus.UNRESOLVED; break; }
            if (hop.status() == FlowStatus.PARTIAL) weakest = FlowStatus.PARTIAL;
        }
        found.add(new CandidatePath(start, last, hops, weakest, reason, terms));
    }

    public static String toMarkdown(String requirement, Discovery discovery) {
        StringBuilder out = new StringBuilder("# Candidate evidence paths\n\n");
        out.append("**Requirement:** ").append(requirement == null ? "(none)" : requirement.replace('\n', ' ')).append("\n\n");
        out.append("**Scope:** exact-label links between existing FlowFacts. These are path candidates, NOT confirmed business impacts, runtime behavior, or complete API-source provenance.\n");
        out.append("**Seeds:** ").append(discovery.acceptedSeeds())
            .append(" | **Reported paths:** ").append(discovery.paths().size())
            .append(" | **Truncated:** ").append(discovery.truncated()).append("\n\n");
        if (discovery.paths().isEmpty()) {
            out.append("No multi-hop flow paths discovered from matching source labels. No impact finding generated.\n");
        }
        int index = 0;
        for (CandidatePath path : discovery.paths()) {
            out.append("## Candidate ").append(++index).append("\n\n");
            out.append("Source label: `").append(path.start()).append("`\n\n");
            out.append("Last reachable label: `").append(path.lastLabel()).append("`\n\n");
            out.append("Path evidence status: ").append(path.weakestStatus())
                .append(" | Stop: ").append(path.endReason())
                .append(" | Matched source terms: ").append(String.join(", ", path.seedMatchedTerms())).append("\n\n");
            for (FlowFact hop : path.hops()) {
                out.append("- ").append(hop.status()).append(" ").append(hop.kind())
                    .append(" at `").append(hop.sourceFile()).append(':').append(hop.line())
                    .append("`: `").append(hop.origin()).append("` → `")
                    .append(hop.destination()).append("`\n");
            }
            out.append("\n");
        }
        return out.toString();
    }
}
