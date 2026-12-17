package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Finds short, strictly symbol-connected evidence chains from feature-seeded input
 * candidates. Links come ONLY from original analyzer FlowFacts; names, source
 * proximity and resolved call-graph adjacency never create flow edges.
 *
 * A chain is code-level dependency evidence, not feature applicability or
 * proof that an input is absent. LOCAL_ORIGIN may mean a CONTRIBUTION to an
 * expression (e.g. string concatenation), not identity of runtime values.
 */
public final class FeatureFlowContext {
    private static final int MAX_HOPS = 8;
    private static final int MAX_VISITS_PER_INPUT = 300;
    private static final int MAX_INPUT_SYMBOLS_PER_NAME = 12;

    public record ConnectedPath(String inputName, String startingSymbol, String lastSymbol,
                                List<FlowFact> hops, FlowStatus weakestStatus) {
        public ConnectedPath { hops = List.copyOf(hops); }
    }
    public record Context(List<ConnectedPath> paths, int distinctInputNames,
                          boolean truncated) {
        public Context { paths = List.copyOf(paths); }
    }

    private FeatureFlowContext() {}

    public static Context discover(FeaturePrerequisiteExplorer.Investigation investigation,
                                   List<FlowFact> facts) {
        if (investigation == null || facts == null)
            throw new IllegalArgumentException("Investigation and facts required");
        Map<String, List<FlowFact>> byOrigin = new LinkedHashMap<>();
        for (FlowFact fact : facts) {
            if (fact == null || fact.origin() == null || fact.origin().isBlank()
                || fact.destination() == null || fact.destination().isBlank()
                || fact.status() == FlowStatus.UNRESOLVED) continue;
            byOrigin.computeIfAbsent(fact.origin(), ignored -> new ArrayList<>()).add(fact);
        }

        Map<String, Set<String>> inputs = new LinkedHashMap<>();
        for (var candidate : investigation.inputCandidates()) {
            String symbol = candidate.evidence().origin();
            if (symbol == null || symbol.isBlank()) continue;
            inputs.computeIfAbsent(candidate.inputName(), ignored -> new java.util.LinkedHashSet<>())
                .add(symbol);
        }
        List<ConnectedPath> paths = new ArrayList<>();
        boolean truncated = false;
        for (var entry : inputs.entrySet()) {
            ConnectedPath best = null;
            int seen = 0;
            for (String start : entry.getValue()) {
                if (seen++ == MAX_INPUT_SYMBOLS_PER_NAME) {
                    truncated = true;
                    break;
                }
                SearchState state = new SearchState();
                walk(entry.getKey(), start, start, byOrigin, new ArrayList<>(),
                     new HashSet<>(Set.of(start)), state);
                if (state.truncated) truncated = true;
                if (state.best != null && (best == null
                    || state.best.hops().size() > best.hops().size()
                    || (state.best.hops().size() == best.hops().size()
                        && state.best.startingSymbol().compareTo(best.startingSymbol()) < 0))) {
                    best = state.best;
                }
            }
            if (best != null) paths.add(best);
        }
        paths.sort(Comparator.comparing(ConnectedPath::inputName));
        return new Context(paths, inputs.size(), truncated);
    }

    private static final class SearchState {
        private int explored;
        private boolean truncated;
        private ConnectedPath best;
    }

    private static void walk(String inputName, String start, String current,
                             Map<String, List<FlowFact>> byOrigin, List<FlowFact> path,
                             Set<String> visited, SearchState state) {
        if (state.explored++ >= MAX_VISITS_PER_INPUT) {
            state.truncated = true;
            consider(inputName, start, current, path, state);
            return;
        }
        if (path.size() >= MAX_HOPS) {
            if (!byOrigin.getOrDefault(current, List.of()).isEmpty()) state.truncated = true;
            consider(inputName, start, current, path, state);
            return;
        }
        boolean expanded = false;
        for (FlowFact fact : byOrigin.getOrDefault(current, List.of())) {
            String next = fact.destination();
            if (visited.contains(next)) continue;
            expanded = true;
            List<FlowFact> extended = new ArrayList<>(path);
            extended.add(fact);
            visited.add(next);
            walk(inputName, start, next, byOrigin, extended, visited, state);
            visited.remove(next);
        }
        if (!expanded) consider(inputName, start, current, path, state);
    }

    private static void consider(String inputName, String start, String last,
                                 List<FlowFact> hops, SearchState state) {
        // An isolated FlowFact is already in the earlier evidence review.
        if (hops.size() < 2) return;
        FlowStatus weakest = FlowStatus.CONFIRMED;
        for (FlowFact hop : hops) {
            if (hop.status() == FlowStatus.PARTIAL) weakest = FlowStatus.PARTIAL;
        }
        ConnectedPath candidate = new ConnectedPath(inputName, start, last, hops, weakest);
        if (state.best == null || candidate.hops().size() > state.best.hops().size()
            || (candidate.hops().size() == state.best.hops().size()
                && candidate.lastSymbol().compareTo(state.best.lastSymbol()) < 0)) {
            state.best = candidate;
        }
    }

    public static String toMarkdown(Context context) {
        StringBuilder out = new StringBuilder("# Connected input-flow context (exploratory)\n\n")
            .append("**Scope:** links are exact-symbol FlowFacts from the Java analyzer, NOT ")
            .append("name matching or LLM-invented aliases. A LOCAL_ORIGIN into a composed ")
            .append("expression records a dependency contribution, not value equality.\n\n")
            .append("Input names considered: ").append(context.distinctInputNames())
            .append(" | Multi-hop examples: ").append(context.paths().size())
            .append(" | Truncated: ").append(context.truncated()).append("\n\n");
        if (context.paths().isEmpty()) out.append("No multi-hop paths found in analyzed facts.\n\n");
        for (ConnectedPath path : context.paths()) {
            out.append("## ").append(path.inputName()).append(" — ")
                .append(path.hops().size()).append(" evidence hops (")
                .append(path.weakestStatus()).append(")\n\n");
            out.append("Starting symbol: `").append(path.startingSymbol()).append("`\n\n");
            for (FlowFact hop : path.hops()) {
                out.append("- ").append(hop.status()).append(' ').append(hop.kind())
                    .append(" at `").append(hop.sourceFile()).append(':').append(hop.line())
                    .append("`: `").append(hop.origin())
                    .append("` → `").append(hop.destination()).append("`\n");
            }
            out.append("\n");
        }
        out.append("## What this does NOT establish\n\n")
            .append("- The lexical search seed is not a validated feature-specific entry point.\n")
            .append("- Shared code may be inapplicable under target market or payment-type routing.\n")
            .append("- A multi-hop code dependency does not prove original API-field provenance, ")
            .append("a mandatory input, a runtime failure or an implementation defect.\n")
            .append("- Missing or inaccessible upstream code and configuration are UNKNOWN.\n");
        return out.toString();
    }
}
