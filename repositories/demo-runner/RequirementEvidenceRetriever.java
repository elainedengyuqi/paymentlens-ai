package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.DependencyGraphBuilder.FieldAccess;
import com.paymentlens.demo.DependencyGraphBuilder.GraphAnalysis;
import com.paymentlens.demo.DependencyGraphBuilder.Invocation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Lexical relevance only: a hit is NOT a proven value-flow or business impact. */
public final class RequirementEvidenceRetriever {
    public enum Type { FLOW_FACT, METHOD_CALL, FIELD_ACCESS }

    public record Hit(Type type, String file, String line, String description,
                      List<String> matchedTerms, Object evidence) {
        public Hit { matchedTerms = List.copyOf(matchedTerms); }
        public int score() { return matchedTerms.size(); }
    }
    public record Retrieval(List<String> terms, List<Hit> hits) {
        public Retrieval {
            terms = List.copyOf(terms);
            hits = List.copyOf(hits);
        }
    }

    private static final Set<String> STOP = Set.of(
        "the", "and", "for", "with", "from", "this", "that", "are", "into",
        "our", "new", "please", "identify", "impact", "impacted", "change",
        "changes", "which", "what", "where", "would", "could", "should",
        "code", "system", "systems", "requirement", "requirements", "need",
        "we", "to", "in", "on", "of", "an", "a", "is", "be", "by", "or"
    );

    private RequirementEvidenceRetriever() {}

    public static Retrieval retrieve(String requirement, List<FlowFact> facts, GraphAnalysis graph, int limit) {
        List<String> query = tokens(requirement);
        if (query.isEmpty() || limit <= 0) return new Retrieval(query, List.of());
        List<Hit> matches = new ArrayList<>();
        if (facts != null) for (FlowFact f : facts) {
            if (f == null || !businessFile(f.sourceFile())) continue;
            String semantic = join(f.enclosingClass(), f.enclosingMethod(), f.origin(), f.destination());
            add(matches, query, Type.FLOW_FACT, f.sourceFile(), f.line(),
                f.kind() + " " + f.status() + " " + safe(f.origin()) + " -> " + safe(f.destination()),
                semantic, f);
        }
        if (graph != null) {
            if (graph.invocations() != null) for (Invocation i : graph.invocations()) {
                if (i == null || !businessFile(i.file())) continue;
                add(matches, query, Type.METHOD_CALL, i.file(), i.line(),
                    (i.resolved() ? "RESOLVED" : "UNRESOLVED") + " call "
                        + safe(i.targetClass()) + "#" + safe(i.targetMethod()),
                    join(i.sourceClass(), i.sourceMethod(), i.targetClass(), i.targetMethod()), i);
            }
            if (graph.fieldAccesses() != null) for (FieldAccess f : graph.fieldAccesses()) {
                if (f == null || !businessFile(f.file())) continue;
                add(matches, query, Type.FIELD_ACCESS, f.file(), f.line(),
                    "field " + safe(f.declaringClass()) + "#" + safe(f.fieldName()),
                    join(f.sourceClass(), f.sourceMethod(), f.declaringClass(), f.fieldName()), f);
            }
        }
        Map<String, Hit> unique = new LinkedHashMap<>();
        for (Hit hit : matches) {
            unique.putIfAbsent(hit.type() + "|" + hit.file() + "|" + hit.line() + "|" + hit.description(), hit);
        }
        List<Hit> sorted = new ArrayList<>(unique.values());
        sorted.sort(Comparator.comparingInt(Hit::score).reversed()
            .thenComparing(Hit::file).thenComparing(h -> safe(h.line()))
            .thenComparing(h -> h.type().name()).thenComparing(Hit::description));
        return new Retrieval(query, sorted.subList(0, Math.min(Math.min(limit, 20), sorted.size())));
    }

    private static void add(List<Hit> hits, List<String> query, Type type, String file,
                            String line, String desc, String semantic, Object evidence) {
        Set<String> available = new LinkedHashSet<>(tokens(semantic));
        List<String> matched = new ArrayList<>();
        for (String term : query) if (available.contains(term)) matched.add(term);
        if (!matched.isEmpty()) hits.add(new Hit(type, file, line, desc, matched, evidence));
    }

    private static boolean businessFile(String path) {
        return path != null && path.endsWith(".java")
            && !path.startsWith("demo-runner/") && !path.contains("/demo-runner/");
    }
    private static String safe(String value) { return value == null ? "" : value; }
    private static String join(String... values) { return String.join(" ", java.util.Arrays.stream(values).map(RequirementEvidenceRetriever::safe).toList()); }

    /** Exact normalized word matching, including CamelCase and snake_case splits. */
    public static List<String> tokens(String text) {
        if (text == null || text.isBlank()) return List.of();
        String spaced = text.replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2")
            .replaceAll("([a-z0-9])([A-Z])", "$1 $2");
        String[] pieces = spaced.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String token : pieces) {
            if (token.length() >= 2 && !STOP.contains(token)) out.add(token);
            if (out.size() == 20) break;
        }
        return List.copyOf(out);
    }

    public static String toMarkdown(String requirement, Retrieval result) {
        StringBuilder out = new StringBuilder("# PaymentLens candidate code evidence\n\n");
        out.append("**Requirement:** ").append(requirement == null ? "(empty)" : requirement.replace('\n', ' ')).append("\n");
        out.append("**Matched query terms:** ").append(String.join(", ", result.terms())).append("\n\n");
        out.append("Lexical candidate relevance ONLY. These hits do not establish dependency, impact, or provenance.\n\n");
        if (result.hits().isEmpty()) out.append("No candidate evidence found.\n");
        for (Hit hit : result.hits()) {
            out.append("- ").append(hit.type()).append(" at `").append(hit.file())
                .append(":").append(hit.line()).append("`")
                .append(" score=").append(hit.score()).append(" matched=[")
                .append(String.join(", ", hit.matchedTerms())).append("]: ")
                .append(hit.description()).append("\n");
        }
        return out.toString();
    }
}
