package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;
import com.paymentlens.demo.RequirementEvidenceRetriever.Hit;
import com.paymentlens.demo.RequirementEvidenceRetriever.Type;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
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
 * Adds inspectable, directional call evidence to feature-seeded input candidates.
 * A resolved Java call path is not proof of market-specific execution or missing data.
 */
public final class FeatureEvidenceReview {
    private static final int MAX_HOPS = 6;
    private static final int MAX_VISITED = 200;
    private static final int MAX_EXAMPLES_PER_NAME = 8;

    public enum Relation {
        SEED_METHOD, RESOLVED_FORWARD_CALL_PATH, CONTEXT_NEIGHBORHOOD_ONLY
    }

    public record Anchor(String file, String line, String sourceLine, boolean sourceLocationVerified) {}
    public record Entry(FeaturePrerequisiteExplorer.InputCandidate candidate,
                        Relation relation, List<Invocation> callPath, Anchor anchor) {
        public Entry { callPath = List.copyOf(callPath); }
    }
    public record InputGroup(String name, List<Entry> entries) {
        public InputGroup { entries = List.copyOf(entries); }
    }
    public record Review(List<InputGroup> groups, int verifiedSourceLocations,
                         int totalSourceLocations, boolean callSearchTruncated) {
        public Review { groups = List.copyOf(groups); }
    }

    private FeatureEvidenceReview() {}

    public static Review review(Path sourceRoot, FeaturePrerequisiteExplorer.Investigation investigation,
                                GraphAnalysis graph) {
        if (sourceRoot == null || investigation == null || graph == null)
            throw new IllegalArgumentException("Source root, investigation and graph are required");
        Path root = sourceRoot.toAbsolutePath().normalize();
        Map<String, Set<String>> indexed = new HashMap<>();
        Set<String> knownMethods = new HashSet<>();

        for (Hit hit : investigation.searchEvidence()) {
            String method = methodOf(hit);
            if (method != null) knownMethods.add(method);
        }
        for (var candidate : investigation.inputCandidates()) {
            FlowFact fact = candidate.evidence();
            knownMethods.add(key(fact.enclosingClass(), fact.enclosingMethod()));
        }
        for (Invocation call : graph.invocations()) {
            if (call != null && isSourceFile(call.file())) {
                knownMethods.add(key(call.sourceClass(), call.sourceMethod()));
            }
        }
        for (String name : knownMethods) {
            if (name != null && name.contains("("))
                indexed.computeIfAbsent(name.substring(0, name.indexOf('(')),
                    ignored -> new LinkedHashSet<>()).add(name);
        }

        Map<String, List<Arc>> outgoing = new LinkedHashMap<>();
        for (Invocation call : graph.invocations()) {
            if (call == null || !call.resolved() || !isSourceFile(call.file())
                || call.targetClass() == null || call.targetMethod() == null) continue;
            Set<String> options = indexed.getOrDefault(
                call.targetClass() + "#" + call.targetMethod(), Set.of());
            String target = matchTarget(call, options);
            String from = key(call.sourceClass(), call.sourceMethod());
            if (from == null || target == null || from.equals(target)) continue;
            outgoing.computeIfAbsent(from, ignored -> new ArrayList<>()).add(new Arc(target, call));
        }

        Map<String, List<Invocation>> paths = new LinkedHashMap<>();
        ArrayDeque<String> pending = new ArrayDeque<>();
        for (Hit hit : investigation.searchEvidence()) {
            String seed = methodOf(hit);
            if (seed != null && !paths.containsKey(seed)) {
                paths.put(seed, List.of());
                pending.addLast(seed);
            }
        }
        boolean truncated = false;
        while (!pending.isEmpty()) {
            String current = pending.removeFirst();
            List<Invocation> currentPath = paths.get(current);
            List<Arc> arcs = outgoing.getOrDefault(current, List.of());
            if (currentPath.size() == MAX_HOPS) {
                if (!arcs.isEmpty()) truncated = true;
                continue;
            }
            for (Arc arc : arcs) {
                if (paths.containsKey(arc.target)) continue;
                if (paths.size() >= MAX_VISITED) {
                    truncated = true;
                    break;
                }
                List<Invocation> next = new ArrayList<>(currentPath);
                next.add(arc.evidence);
                paths.put(arc.target, List.copyOf(next));
                pending.addLast(arc.target);
            }
        }

        Map<String, List<Entry>> byName = new LinkedHashMap<>();
        int verified = 0;
        int total = 0;
        for (var candidate : investigation.inputCandidates()) {
            FlowFact fact = candidate.evidence();
            String method = key(fact.enclosingClass(), fact.enclosingMethod());
            List<Invocation> path = paths.get(method);
            Relation relation = path == null ? Relation.CONTEXT_NEIGHBORHOOD_ONLY
                : path.isEmpty() ? Relation.SEED_METHOD : Relation.RESOLVED_FORWARD_CALL_PATH;
            Anchor anchor = resolveAnchor(root, fact.sourceFile(), fact.line());
            if (anchor.sourceLocationVerified()) verified++;
            total++;
            byName.computeIfAbsent(candidate.inputName(), ignored -> new ArrayList<>())
                .add(new Entry(candidate, relation, path == null ? List.of() : path, anchor));
        }
        List<InputGroup> groups = new ArrayList<>();
        for (var item : byName.entrySet()) {
            List<Entry> entries = new ArrayList<>(item.getValue());
            entries.sort(Comparator.comparingInt((Entry e) -> e.relation().ordinal())
                .thenComparingInt(e -> e.callPath().size())
                .thenComparing(e -> e.candidate().evidence().sourceFile())
                .thenComparing(e -> e.candidate().evidence().line()));
            groups.add(new InputGroup(item.getKey(), entries));
        }
        groups.sort(Comparator.comparing(InputGroup::name));
        return new Review(groups, verified, total, truncated);
    }

    private record Arc(String target, Invocation evidence) {}

    private static String matchTarget(Invocation call, Set<String> options) {
        if (options.isEmpty()) return null;
        String signature = call.signature();
        if (signature != null && signature.contains(")")) {
            String params = signature.substring(0, signature.indexOf(')') + 1)
                .replaceAll("\\s+", "");
            for (String option : options) {
                String suffix = option.substring(option.indexOf('(')).replaceAll("\\s+", "");
                if (suffix.equals(params)) return option;
            }
        }
        return options.size() == 1 ? options.iterator().next() : null;
    }

    private static String methodOf(Hit hit) {
        if (hit.type() == Type.FLOW_FACT && hit.evidence() instanceof FlowFact fact)
            return key(fact.enclosingClass(), fact.enclosingMethod());
        if (hit.type() == Type.METHOD_CALL && hit.evidence() instanceof Invocation call)
            return key(call.sourceClass(), call.sourceMethod());
        if (hit.type() == Type.FIELD_ACCESS
            && hit.evidence() instanceof com.paymentlens.demo.DependencyGraphBuilder.FieldAccess field)
            return key(field.sourceClass(), field.sourceMethod());
        return null;
    }

    private static String key(String owner, String method) {
        return owner == null || method == null ? null : owner + "#" + method;
    }

    private static boolean isSourceFile(String path) {
        return path != null && path.endsWith(".java")
            && !path.startsWith("demo-runner/") && !path.contains("/demo-runner/");
    }

    private static Anchor resolveAnchor(Path root, String file, String line) {
        Anchor unverified = new Anchor(file, line, "", false);
        if (!isSourceFile(file)) return unverified;
        try {
            int number = Integer.parseInt(line);
            if (number < 1) return unverified;
            Path candidate = root.resolve(file).normalize();
            if (!candidate.startsWith(root) || !Files.isRegularFile(candidate)
                || !candidate.toRealPath().startsWith(root.toRealPath())) return unverified;
            try (var lines = Files.lines(candidate)) {
                String source = lines.skip(number - 1L).findFirst().orElse(null);
                if (source == null) return unverified;
                return new Anchor(file, line, source.strip().replace("\t", " "), true);
            }
        } catch (IOException | NumberFormatException | SecurityException error) {
            return unverified;
        }
    }

    public static String toMarkdown(Review review) {
        StringBuilder out = new StringBuilder("# Evidence review — code input candidates\n\n")
            .append("**Scope:** groups are by exact input name only; similar names are NOT assumed to ")
            .append("carry the same value. A resolved Java call path does NOT prove that the ")
            .append("feature executes it under the target market/configuration.\n\n")
            .append("Distinct input names: ").append(review.groups().size())
            .append(" | Source locations checked: ").append(review.verifiedSourceLocations())
            .append("/").append(review.totalSourceLocations())
            .append(" | Forward call exploration truncated: ").append(review.callSearchTruncated())
            .append("\n\n");

        for (InputGroup group : review.groups()) {
            out.append("## ").append(group.name()).append(" (")
                .append(group.entries().size()).append(" code facts)\n\n");
            int rendered = 0;
            for (Entry entry : group.entries()) {
                if (rendered++ == MAX_EXAMPLES_PER_NAME) {
                    out.append("- Additional occurrences omitted from display.\n");
                    break;
                }
                FlowFact fact = entry.candidate().evidence();
                out.append("- ").append(entry.relation())
                    .append(" | ").append(fact.status()).append(' ').append(fact.kind())
                    .append(" | `").append(fact.sourceFile()).append(':').append(fact.line()).append("`\n");
                if (entry.anchor().sourceLocationVerified())
                    out.append("  - Source at anchor: `")
                        .append(entry.anchor().sourceLine().replace("`", "'")).append("`\n");
                else out.append("  - Source location NOT verified against local file.\n");
                if (!entry.callPath().isEmpty()) {
                    out.append("  - Static call path from a search seed:\n");
                    for (Invocation call : entry.callPath()) {
                        out.append("    - `").append(call.file()).append(':').append(call.line())
                            .append("` → `").append(call.targetClass()).append('#')
                            .append(call.targetMethod()).append("`\n");
                    }
                }
            }
            out.append('\n');
        }
        out.append("## Unverified feature conditions\n\n")
            .append("- A requirement-matched code search is a candidate seed, NOT a validated feature entry.\n")
            .append("- Java call reachability does not prove target-market routing, branch execution or runtime configuration.\n")
            .append("- Source-line existence validates location only, NOT the semantic meaning of a finding.\n")
            .append("- Absent upstream facts or inaccessible repositories mean UNKNOWN, not a missing input or blocker.\n")
            .append("- The limit of 20 lexical hits can omit entry points; these counts are not coverage percentages.\n");
        return out.toString();
    }
}
