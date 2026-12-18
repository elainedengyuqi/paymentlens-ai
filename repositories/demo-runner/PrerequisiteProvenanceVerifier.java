package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.FeatureFlowContext.ConnectedPath;
import com.paymentlens.demo.FeatureReadinessTriage.Status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Read-only reverse investigation of inputs promoted by feature-aware triage.
 *
 * No field names or payment markets are embedded in the analysis. A branch is
 * only followed if every link is an existing FlowFact with destination equal
 * to the preceding symbol. A syntactic null alternative is a *possible*
 * origin, not proof that production data is null. A missing edge is UNKNOWN.
 */
public final class PrerequisiteProvenanceVerifier {
    private static final int MAX_HOPS = 12;
    private static final int MAX_BRANCHES = 12;
    private static final int MAX_VISITS = 180;

    public enum Boundary {
        POSSIBLE_NULL_ALTERNATIVE,
        PARTIAL_CALL_OR_GETTER,
        KNOWN_LITERAL_OR_FIELD,
        UNTRACED_OR_EXTERNAL_SOURCE,
        SEARCH_LIMIT
    }

    public record OriginBranch(String rootSymbol, List<FlowFact> upstreamToInput,
                               Boundary boundary, FlowStatus confidence) {
        public OriginBranch { upstreamToInput = List.copyOf(upstreamToInput); }
    }

    public record InputVerification(String inputName, String startingSymbol,
                                    List<OriginBranch> branches, boolean truncated) {
        public InputVerification { branches = List.copyOf(branches); }
        public boolean hasPossibleNull() {
            return branches.stream().anyMatch(b ->
                b.boundary() == Boundary.POSSIBLE_NULL_ALTERNATIVE);
        }
    }

    public record Verification(List<InputVerification> inputs, int reviewFindings,
                               boolean truncated) {
        public Verification { inputs = List.copyOf(inputs); }
    }

    private PrerequisiteProvenanceVerifier() {}

    public static Verification verify(FeatureReadinessTriage.Review triage, List<FlowFact> facts) {
        if (triage == null || facts == null)
            throw new IllegalArgumentException("Triage and analyzed FlowFacts are required");
        Map<String, List<FlowFact>> byDestination = new HashMap<>();
        for (FlowFact fact : facts) {
            if (fact != null && fact.destination() != null && !fact.destination().isBlank()
                    && fact.origin() != null && !fact.origin().isBlank()
                    && fact.status() != FlowStatus.UNRESOLVED) {
                byDestination.computeIfAbsent(fact.destination(), ignored -> new ArrayList<>())
                    .add(fact);
            }
        }
        Map<String, ConnectedPath> distinctStarts = new LinkedHashMap<>();
        int reviewCount = 0;
        for (var finding : triage.findings()) {
            if (finding.status() != Status.REVIEW_DECLARED_ROUTE) continue;
            reviewCount++;
            for (ConnectedPath path : finding.inputPaths()) {
                distinctStarts.putIfAbsent(path.inputName() + "\u0001" + path.startingSymbol(), path);
            }
        }
        List<InputVerification> results = new ArrayList<>();
        boolean anyTruncated = false;
        for (ConnectedPath path : distinctStarts.values()) {
            State state = new State();
            String start = path.startingSymbol();
            walk(start, start, byDestination, new ArrayList<>(),
                new HashSet<>(Set.of(start)), state);
            state.branches.sort(Comparator.comparing((OriginBranch b) -> b.boundary().ordinal())
                .thenComparing(OriginBranch::rootSymbol));
            results.add(new InputVerification(path.inputName(), start,
                state.branches, state.truncated));
            anyTruncated |= state.truncated;
        }
        results.sort(Comparator.comparing(InputVerification::inputName)
            .thenComparing(InputVerification::startingSymbol));
        return new Verification(results, reviewCount, anyTruncated);
    }

    private static final class State {
        int visits;
        boolean truncated;
        final List<OriginBranch> branches = new ArrayList<>();
    }

    private static void walk(String start, String current,
                             Map<String, List<FlowFact>> byDestination,
                             List<FlowFact> reverseHops, Set<String> visited, State state) {
        if (state.branches.size() >= MAX_BRANCHES) {
            state.truncated = true;
            return;
        }
        if (reverseHops.size() == MAX_HOPS || state.visits++ >= MAX_VISITS) {
            state.truncated = true;
            addBranch(current, reverseHops, Boundary.SEARCH_LIMIT, state);
            return;
        }
        List<FlowFact> incoming = byDestination.getOrDefault(current, List.of());
        boolean extended = false;
        for (FlowFact fact : incoming) {
            if (state.branches.size() >= MAX_BRANCHES) {
                state.truncated = true;
                break;
            }
            String previous = fact.origin();
            if (visited.contains(previous)) continue;
            extended = true;
            List<FlowFact> expanded = new ArrayList<>(reverseHops);
            expanded.add(fact);
            if ("null".equals(previous)) {
                addBranch(previous, expanded, Boundary.POSSIBLE_NULL_ALTERNATIVE, state);
                continue;
            }
            visited.add(previous);
            walk(start, previous, byDestination, expanded, visited, state);
            visited.remove(previous);
        }
        if (!extended && state.branches.size() < MAX_BRANCHES)
            addBranch(current, reverseHops, boundaryFor(current, reverseHops), state);
    }

    private static Boundary boundaryFor(String label, List<FlowFact> hops) {
        if (label.startsWith("call ") && hops.stream().anyMatch(f ->
                f.status() == FlowStatus.PARTIAL))
            return Boundary.PARTIAL_CALL_OR_GETTER;
        if (label.startsWith("field ") || label.startsWith("literal "))
            return Boundary.KNOWN_LITERAL_OR_FIELD;
        return Boundary.UNTRACED_OR_EXTERNAL_SOURCE;
    }

    private static void addBranch(String root, List<FlowFact> reverseHops,
                                  Boundary boundary, State state) {
        if (state.branches.size() >= MAX_BRANCHES) {
            state.truncated = true;
            return;
        }
        List<FlowFact> ordered = new ArrayList<>(reverseHops);
        java.util.Collections.reverse(ordered);
        FlowStatus weakest = FlowStatus.CONFIRMED;
        for (FlowFact hop : ordered) {
            if (hop.status() == FlowStatus.PARTIAL) weakest = FlowStatus.PARTIAL;
        }
        state.branches.add(new OriginBranch(root, ordered, boundary, weakest));
    }

    public static String toMarkdown(Verification result, Path root) {
        StringBuilder out = new StringBuilder("# Prerequisite input provenance — reverse investigation\n\n")
            .append("**Scope:** exact-symbol backward FlowFact traversal for inputs selected ")
            .append("by the declared feature route; no name-based joins. ")
            .append("Possible null branches are source-code alternatives, not proof ")
            .append("that any real request omitted an input.\n\n")
            .append("Selected route findings: ").append(result.reviewFindings())
            .append(" | Input origins investigated: ").append(result.inputs().size())
            .append(" | Search truncated: ").append(result.truncated())
            .append("\n\n");
        if (result.inputs().isEmpty())
            out.append("No origin investigations promoted for this declared route. ")
                .append("Raw code evidence may still exist, but no feature-specific ")
                .append("prerequisite is established.\n\n");
        for (InputVerification input : result.inputs()) {
            out.append("## ").append(input.inputName())
                .append(input.hasPossibleNull() ? " — possible null source found" : " — source not fully proven")
                .append("\n\n- Input symbol: <<T>>")
                .append(input.startingSymbol()).append("<<T>>\n");
            for (OriginBranch branch : input.branches()) {
                out.append("- **").append(branch.boundary()).append("** (")
                    .append(branch.confidence()).append(") origin <<T>>")
                    .append(branch.rootSymbol()).append("<<T>>\n");
                for (FlowFact hop : branch.upstreamToInput()) {
                    out.append("  - ").append(hop.status()).append(' ').append(hop.kind())
                        .append(" <<T>>").append(hop.sourceFile()).append(':')
                        .append(hop.line()).append("<<T>>: <<T>>")
                        .append(hop.origin()).append("<<T>> → <<T>>")
                        .append(hop.destination()).append("<<T>>");
                    String snippet = validatedLine(root, hop.sourceFile(), hop.line());
                    if (snippet != null) out.append(" (source: <<T>>")
                        .append(snippet.replace("<<T>>", "'")).append("<<T>>)");
                    else out.append(" (source anchor not validated)");
                    out.append('\n');
                }
            }
            if (input.truncated())
                out.append("- Some branches omitted due to the inspection budget.\n");
            out.append("- **Next check:** identify the real upstream producer/contract ")
                .append("and test missing, blank, and valid input cases for this feature.\n\n");
        }
        out.append("## Still unknown\n\n")
            .append("- Full request-field provenance is **not** established by a partial ")
            .append("getter/call origin or by stopping at a parameter symbol.\n")
            .append("- No claim of a mandatory field, absent runtime value, configuration ")
            .append("availability, production failure or feature completeness is made.\n")
            .append("- Dynamic mappings, inaccessible repositories and deployment state ")
            .append("require independent evidence.\n");
        return out.toString().replace("<<T>>", "\u0060");
    }

    private static String validatedLine(Path root, String sourceFile, String lineText) {
        if (root == null || sourceFile == null || lineText == null) return null;
        try {
            int line = Integer.parseInt(lineText);
            if (line <= 0) return null;
            Path base = root.toRealPath();
            Path file = base.resolve(sourceFile).normalize();
            if (!file.startsWith(base) || !Files.isRegularFile(file)
                || !file.toRealPath().startsWith(base)) return null;
            try (var lines = Files.lines(file)) {
                return lines.skip(line - 1L).findFirst().map(String::strip).orElse(null);
            }
        } catch (IOException | NumberFormatException | SecurityException ignored) {
            return null;
        }
    }
}
