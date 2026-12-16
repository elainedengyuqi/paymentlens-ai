package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;
import com.paymentlens.demo.RequirementEvidenceRetriever.Hit;
import com.paymentlens.demo.RequirementEvidenceRetriever.Retrieval;
import com.paymentlens.demo.RequirementEvidenceRetriever.Type;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only, feature-seeded investigation of code-level input dependencies.
 * A candidate is NOT a required runtime prerequisite or a business defect.
 * Traversal is over resolved, in-source methods and is deliberately bounded.
 */
public final class FeaturePrerequisiteExplorer {
    private static final int MAX_SEEDS = 8;
    private static final int MAX_METHODS = 80;
    private static final int MAX_DEPTH = 5;
    private static final int MAX_INPUTS = 30;

    public record InputCandidate(FlowFact evidence, String inputName, int distance,
                                 boolean mentionedInRequirement) {}
    public record Investigation(List<Hit> searchEvidence, List<String> exploredMethods,
                                List<InputCandidate> inputCandidates, boolean truncated) {
        public Investigation {
            searchEvidence = List.copyOf(searchEvidence);
            exploredMethods = List.copyOf(exploredMethods);
            inputCandidates = List.copyOf(inputCandidates);
        }
    }

    private FeaturePrerequisiteExplorer() {}

    public static Investigation investigate(String requirement, List<FlowFact> facts, GraphAnalysis graph) {
        List<FlowFact> availableFacts = facts == null ? List.of() : facts;
        GraphAnalysis availableGraph = graph == null ? new GraphAnalysis(List.of(), List.of()) : graph;
        Retrieval retrieval = RequirementEvidenceRetriever.retrieve(
            requirement, availableFacts, availableGraph, 20);
        if (retrieval.hits().isEmpty()) {
            return new Investigation(List.of(), List.of(), List.of(), false);
        }

        // Only methods observed in the analyzed sources are eligible for traversal.
        Map<String, Set<String>> methodsByName = new HashMap<>();
        for (FlowFact fact : availableFacts) {
            if (fact != null && businessFile(fact.sourceFile())) {
                index(methodsByName, methodKey(fact.enclosingClass(), fact.enclosingMethod()));
            }
        }
        for (Invocation call : availableGraph.invocations()) {
            if (call != null && businessFile(call.file())) {
                index(methodsByName, methodKey(call.sourceClass(), call.sourceMethod()));
            }
        }
        availableGraph.fieldAccesses().stream()
            .filter(f -> f != null && businessFile(f.file()))
            .forEach(f -> index(methodsByName, methodKey(f.sourceClass(), f.sourceMethod())));

        Map<String, Set<String>> neighbors = new HashMap<>();
        for (Invocation call : availableGraph.invocations()) {
            if (call == null || !call.resolved() || !businessFile(call.file())
                    || call.targetClass() == null || call.targetMethod() == null) continue;
            String from = methodKey(call.sourceClass(), call.sourceMethod());
            Set<String> options = methodsByName.getOrDefault(
                call.targetClass() + "#" + call.targetMethod(), Set.of());
            String to = chooseTarget(call, options);
            if (to == null || from == null || from.equals(to)) continue;
            // Both directions reveal shared callers and callees; this is a candidate neighborhood,
            // not proof that an individual feature takes a particular runtime branch.
            neighbors.computeIfAbsent(from, ignored -> new LinkedHashSet<>()).add(to);
            neighbors.computeIfAbsent(to, ignored -> new LinkedHashSet<>()).add(from);
        }

        LinkedHashMap<String, Integer> reached = new LinkedHashMap<>();
        ArrayDeque<String> queue = new ArrayDeque<>();
        for (Hit hit : retrieval.hits()) {
            String seed = seedMethod(hit);
            if (seed != null && reached.size() < MAX_SEEDS && !reached.containsKey(seed)) {
                reached.put(seed, 0);
                queue.add(seed);
            }
        }
        boolean truncated = false;
        while (!queue.isEmpty()) {
            String current = queue.removeFirst();
            int depth = reached.get(current);
            if (depth == MAX_DEPTH) {
                if (!neighbors.getOrDefault(current, Set.of()).isEmpty()) truncated = true;
                continue;
            }
            for (String next : neighbors.getOrDefault(current, Set.of())) {
                if (reached.containsKey(next)) continue;
                if (reached.size() == MAX_METHODS) {
                    truncated = true;
                    break;
                }
                reached.put(next, depth + 1);
                queue.add(next);
            }
        }

        Set<String> requirementTerms = new LinkedHashSet<>(RequirementEvidenceRetriever.tokens(requirement));
        List<InputCandidate> candidates = new ArrayList<>();
        Set<String> dedupe = new LinkedHashSet<>();
        for (FlowFact fact : availableFacts) {
            if (fact == null || !businessFile(fact.sourceFile()) || fact.origin() == null) continue;
            Integer distance = reached.get(methodKey(fact.enclosingClass(), fact.enclosingMethod()));
            if (distance == null) continue;
            boolean interesting = fact.kind() == EvidenceKind.LOCAL_ORIGIN
                && fact.origin().startsWith("parameter ")
                && fact.destination() != null && fact.destination().startsWith("local ");
            interesting |= fact.kind() == EvidenceKind.ARGUMENT_BINDING
                && (fact.origin().startsWith("parameter ") || fact.origin().startsWith("field "))
                && fact.destination() != null;
            if (!interesting) continue;
            String name = symbolName(fact.origin());
            if (name.isBlank() || !dedupe.add(fact.sourceFile() + ":" + fact.line()
                    + "|" + fact.origin() + "|" + fact.destination())) continue;
            boolean mentioned = RequirementEvidenceRetriever.tokens(name).stream()
                .anyMatch(requirementTerms::contains);
            candidates.add(new InputCandidate(fact, name, distance, mentioned));
        }
        candidates.sort(Comparator.comparing(InputCandidate::mentionedInRequirement)
            .thenComparingInt(InputCandidate::distance)
            .thenComparing(c -> c.evidence().sourceFile())
            .thenComparing(c -> c.evidence().line()));
        if (candidates.size() > MAX_INPUTS) {
            truncated = true;
            candidates = new ArrayList<>(candidates.subList(0, MAX_INPUTS));
        }
        return new Investigation(retrieval.hits(), List.copyOf(reached.keySet()), candidates, truncated);
    }

    private static void index(Map<String, Set<String>> index, String method) {
        if (method == null || !method.contains("(")) return;
        index.computeIfAbsent(method.substring(0, method.indexOf('(')), ignored -> new LinkedHashSet<>())
            .add(method);
    }

    private static String chooseTarget(Invocation call, Set<String> options) {
        if (options.isEmpty()) return null;
        String signature = call.signature();
        if (signature != null && signature.contains(")")) {
            String expected = signature.substring(0, signature.indexOf(')') + 1).replaceAll("\\s+", "");
            for (String candidate : options) {
                String suffix = candidate.substring(candidate.indexOf('(')).replaceAll("\\s+", "");
                if (suffix.equals(expected)) return candidate;
            }
        }
        // Never guess among overloads when a resolved parameter signature cannot be matched.
        return options.size() == 1 ? options.iterator().next() : null;
    }

    private static String seedMethod(Hit hit) {
        if (hit.type() == Type.FLOW_FACT && hit.evidence() instanceof FlowFact fact)
            return methodKey(fact.enclosingClass(), fact.enclosingMethod());
        if (hit.type() == Type.METHOD_CALL && hit.evidence() instanceof Invocation call)
            return methodKey(call.sourceClass(), call.sourceMethod());
        if (hit.type() == Type.FIELD_ACCESS
                && hit.evidence() instanceof com.paymentlens.demo.DependencyGraphBuilder.FieldAccess field)
            return methodKey(field.sourceClass(), field.sourceMethod());
        return null;
    }

    private static String methodKey(String owner, String method) {
        return owner == null || method == null ? null : owner + "#" + method;
    }

    private static boolean businessFile(String path) {
        return path != null && path.endsWith(".java")
            && !path.startsWith("demo-runner/") && !path.contains("/demo-runner/");
    }

    private static String symbolName(String label) {
        int hash = label.lastIndexOf('#');
        return hash < 0 ? label : label.substring(hash + 1).replaceAll("@\\d+$", "");
    }

    public static String toMarkdown(String requirement, Investigation result) {
        StringBuilder out = new StringBuilder("# Feature-seeded prerequisite investigation (exploratory)\n\n")
            .append("**Requirement:** ").append(requirement).append("\n\n")
            .append("**Boundary:** candidates come from lexical entry hints and a bounded, ")
            .append("bidirectional neighborhood of resolved Java calls. This does NOT prove ")
            .append("feature-specific execution, mandatory inputs, missing configuration or a defect.\n\n")
            .append("Search hits: ").append(result.searchEvidence().size())
            .append(" | Explored methods: ").append(result.exploredMethods().size())
            .append(" | Input candidates: ").append(result.inputCandidates().size())
            .append(" | Truncated: ").append(result.truncated()).append("\n\n")
            .append("## Inputs worth checking (not automatically required)\n\n");
        if (result.inputCandidates().isEmpty()) out.append("No input candidates identified in the analyzed scope.\n");
        for (InputCandidate candidate : result.inputCandidates()) {
            FlowFact fact = candidate.evidence();
            out.append("- **").append(candidate.inputName()).append("**")
                .append(candidate.mentionedInRequirement() ? " (mentioned in story)" : " (not named in story)")
                .append(" | ").append(fact.status()).append(' ').append(fact.kind())
                .append(" | `").append(fact.sourceFile()).append(':').append(fact.line()).append("`\n")
                .append("  - Code fact: `").append(fact.origin()).append("` → `")
                .append(fact.destination()).append("`\n");
        }
        out.append("\n## Investigation limits\n\n")
            .append("- All discovered inputs require a feature-applicability check before claiming impact.\n")
            .append("- Missing upstream evidence is **unknown**, not proof that an input is absent.\n")
            .append("- Unavailable repositories, dynamic routing and runtime configuration are not verified.\n");
        return out.toString();
    }
}
