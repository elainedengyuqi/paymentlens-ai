package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.FeatureFlowContext.ConnectedPath;
import com.paymentlens.demo.FeatureInvestigationAgent.*;
import com.paymentlens.demo.FeatureReadinessTriage.Finding;
import com.paymentlens.demo.FeatureReadinessTriage.Status;
import java.nio.file.Path;
import java.util.*;

/**
 * Read-only bridge from Agent evidence IDs to typed, exact-symbol analyzer results.
 * The input route is discovered from the requirement; no field/market is hardcoded.
 * Evidence never proves runtime request values or deployment configuration.
 */
public final class FeatureInvestigationTools implements FeatureInvestigationAgent.Tools {
    private final Path root;
    private final String revision;
    private final FeatureRouteApplicability.FeatureContext feature;
    private Loaded loaded;
    private PrerequisiteProvenanceVerifier.Verification provenance;
    private PrerequisiteConfigurationEvidence.Review configuration;
    private final Map<Key, Bound> bindings = new LinkedHashMap<>();

    private record Key(String statement, String file, long line, String symbol) {}
    private record Bound(Finding finding, ConnectedPath path) {}
    private record Loaded(List<FlowFact> facts, FeaturePrerequisiteExplorer.Investigation entries,
                          FeatureFlowContext.Context paths, FeatureReadinessTriage.Review triage,
                          FeatureRouteApplicability.Review routes,
                          FeatureGuardEvidence.Review guards) {}

    public FeatureInvestigationTools(Path sourceRoot, String sourceRevision,
                                    FeatureRouteApplicability.FeatureContext feature) {
        root = Objects.requireNonNull(sourceRoot).toAbsolutePath().normalize();
        revision = sourceRevision == null ? "" : sourceRevision.trim();
        this.feature = Objects.requireNonNull(feature);
    }

    @Override public ToolResult execute(Decision decision, Snapshot state) {
        Objects.requireNonNull(decision);
        Objects.requireNonNull(state);
        if (decision.action() == Action.DISCOVER_ENTRIES) return discover(state.requirement());
        Evidence anchor = state.evidence().get(decision.evidenceId());
        if (anchor == null) return ToolResult.unknown("Unknown evidence ID");
        Bound bound = bindings.get(key(anchor));
        if (bound == null) return ToolResult.unknown(
            "Evidence ID has no exact-symbol prerequisite binding; no name fallback permitted");
        return switch (decision.action()) {
            case EXPLORE_DEPENDENCIES -> explore(bound);
            case CHECK_APPLICABILITY -> applicability(bound);
            case INVESTIGATE_INPUT -> investigateInput(bound);
            case INSPECT_CONFIGURATION -> inspectConfig(bound);
            case SEEK_COUNTEREVIDENCE -> challenge(bound);
            case DISCOVER_ENTRIES, FINISH -> ToolResult.unknown("Unsupported tool action");
        };
    }

    private Loaded load(String requirement) {
        if (loaded != null) return loaded;
        List<FlowFact> facts = ArgumentFlowAnalyzer.analyze(root);
        var graph = new DependencyGraphBuilder().analyze(root);
        var entries = FeaturePrerequisiteExplorer.investigate(requirement, facts, graph);
        var paths = FeatureFlowContext.discover(entries, facts);
        var guards = FeatureGuardEvidence.inspect(root, paths);
        var routes = FeatureRouteApplicability.inspect(root, paths, feature);
        var triage = FeatureReadinessTriage.evaluate(paths, guards, routes);
        loaded = new Loaded(facts, entries, paths, triage, routes, guards);
        return loaded;
    }

    private ToolResult discover(String requirement) {
        Loaded context = load(requirement);
        List<Evidence> result = new ArrayList<>();
        for (Finding finding : context.triage().findings()) {
            if (finding.status() != Status.REVIEW_DECLARED_ROUTE) continue;
            for (ConnectedPath path : finding.inputPaths()) {
                String claim = "Potential prerequisite for selected source guard: input="
                    + path.inputName() + "; guard=" + finding.guard().condition()
                    + "; route=" + finding.route().condition()
                    + "; source flow=" + path.hops().size() + " hops. Runtime availability UNKNOWN.";
                Evidence e = new Evidence(null, Level.CONDITIONAL, claim, revision,
                    finding.guard().file(), finding.guard().line(), path.startingSymbol(), true);
                Key key = key(e);
                Bound existing = bindings.putIfAbsent(key, new Bound(finding, path));
                if (existing != null && (!existing.path().equals(path)
                    || !existing.finding().equals(finding)))
                    throw new IllegalStateException("Ambiguous exact-symbol candidate anchor");
                if (existing == null) result.add(e);
            }
        }
        List<String> unknowns = new ArrayList<>();
        if (context.entries().truncated() || context.paths().truncated()
            || context.triage().incompleteExploration())
            unknowns.add("Bounded feature exploration was truncated");
        if (context.routes().compilerErrors() || context.guards().hasCompilerErrors())
            unknowns.add("Compiler errors limit source evidence");
        if (result.isEmpty()) {
            unknowns.add("No candidate confirmed for selected declared source route; this is NOT proof of readiness");
            return new ToolResult(Outcome.NO_RESULT, result, List.of(), unknowns);
        }
        return new ToolResult(Outcome.FOUND, result,
            List.of("Which selected-route inputs have uncertain origins, configuration or alternative outcomes?"),
            unknowns);
    }

    private ToolResult explore(Bound bound) {
        List<Evidence> results = new ArrayList<>();
        for (FlowFact hop : bound.path().hops()) {
            String claim = "Exact-symbol " + hop.kind() + " link: "
                + hop.origin() + " -> " + hop.destination()
                + " (" + hop.status() + "); not proof of runtime value identity";
            results.add(fact(claim, hop.sourceFile(), line(hop.line()),
                hop.origin() + " -> " + hop.destination(),
                hop.status() == FlowStatus.CONFIRMED));
        }
        return new ToolResult(results.isEmpty() ? Outcome.NO_RESULT : Outcome.FOUND, results,
            List.of(), bound.path().weakestStatus() == FlowStatus.PARTIAL
                ? List.of("Input flow includes partial links") : List.of());
    }

    private ToolResult applicability(Bound bound) {
        var route = bound.finding().route();
        String text = "Selected local source route " + route.condition() + " -> "
            + route.targetMethod() + " (" + route.match()
            + "). Actual deployment dispatch remains UNKNOWN.";
        return new ToolResult(Outcome.FOUND,
            List.of(new Evidence(null, Level.CONDITIONAL, text, revision,
                route.file(), route.line(), route.targetMethod(), false)),
            List.of("Does deployed routing actually select this branch for the feature?"), List.of());
    }

    private PrerequisiteProvenanceVerifier.Verification provenance() {
        if (provenance == null)
            provenance = PrerequisiteProvenanceVerifier.verify(loaded.triage(), loaded.facts());
        return provenance;
    }

    private ToolResult investigateInput(Bound bound) {
        var selected = provenance().inputs().stream()
            .filter(i -> bound.path().startingSymbol().equals(i.startingSymbol())).toList();
        if (selected.isEmpty())
            return ToolResult.unknown("No exact-symbol provenance record for selected input");
        List<Evidence> results = new ArrayList<>();
        List<String> unknowns = new ArrayList<>();
        for (var item : selected) {
            if (item.truncated()) unknowns.add("Provenance search truncated for " + item.startingSymbol());
            for (var branch : item.branches()) {
                FlowFact origin = branch.upstreamToInput().isEmpty() ? null
                    : branch.upstreamToInput().get(0);
                String claim = "Possible upstream branch: " + branch.boundary()
                    + "; originating symbol=" + branch.rootSymbol()
                    + "; status=" + branch.confidence()
                    + ". Source alternatives do not establish actual request values.";
                results.add(new Evidence(null, Level.CONDITIONAL, claim, revision,
                    origin == null ? "" : origin.sourceFile(),
                    origin == null ? -1 : line(origin.line()), branch.rootSymbol(), false));
                if (branch.boundary() == PrerequisiteProvenanceVerifier.Boundary.UNTRACED_OR_EXTERNAL_SOURCE)
                    unknowns.add("Upstream origin untraced or external: " + branch.rootSymbol());
            }
        }
        return new ToolResult(results.isEmpty() ? Outcome.INCONCLUSIVE : Outcome.FOUND,
            results, List.of("Can upstream owners guarantee input population for this feature?"), unknowns);
    }

    private PrerequisiteConfigurationEvidence.Review configuration() {
        if (configuration == null)
            configuration = PrerequisiteConfigurationEvidence.inspect(root, loaded.triage());
        return configuration;
    }

    private List<PrerequisiteConfigurationEvidence.Lookup> selectedLookups(Bound bound) {
        Set<String> sites = new HashSet<>();
        for (FlowFact hop : bound.path().hops())
            if (hop.destination() != null
                && hop.destination().startsWith("parameter java.util.Map#get("))
                sites.add(hop.sourceFile() + ":" + hop.line());
        return configuration().lookups().stream().filter(l ->
            sites.contains(l.file() + ":" + l.line())).toList();
    }

    private ToolResult inspectConfig(Bound bound) {
        var lookups = selectedLookups(bound);
        if (lookups.isEmpty())
            return new ToolResult(Outcome.INCONCLUSIVE, List.of(), List.of(),
                List.of("No source-resolved configuration lookup on selected exact-symbol path; runtime configuration UNKNOWN"));
        List<Evidence> results = new ArrayList<>();
        for (var lookup : lookups) {
            results.add(fact("Selected Map lookup on exact field " + lookup.mapField()
                + "; not live configuration", lookup.file(), lookup.line(), lookup.mapField(), true));
            for (var write : lookup.observedWrites())
                results.add(fact("Observed literal-key source Map.put key=" + write.key()
                    + "; value expression=" + write.value(), write.file(), write.line(),
                    write.mapField(), true));
        }
        List<String> unknowns = new ArrayList<>(List.of(
            "Source Map.put writes are not a complete or environment-specific runtime configuration inventory"));
        if (configuration().compilerErrors()) unknowns.add("Configuration scanner encountered compiler errors");
        if (configuration().writesTruncated()) unknowns.add("Configuration write examples truncated");
        return new ToolResult(Outcome.FOUND, results,
            List.of("Confirm configuration in the actual target deployment environment"), unknowns);
    }

    private ToolResult challenge(Bound bound) {
        List<String> unknowns = new ArrayList<>();
        var matching = provenance().inputs().stream()
            .filter(i -> bound.path().startingSymbol().equals(i.startingSymbol())).toList();
        if (matching.isEmpty()) unknowns.add("Cannot establish all upstream input alternatives");
        else {
            boolean possibleNull = matching.stream().anyMatch(i -> i.hasPossibleNull());
            if (possibleNull) unknowns.add(
                "Possible null source-code alternative exists; no evidence a real request takes this branch");
            if (matching.stream().anyMatch(i -> i.truncated()))
                unknowns.add("Not all alternative upstream branches were analyzed");
        }
        var lookups = selectedLookups(bound);
        if (lookups.isEmpty()) unknowns.add("No relevant runtime configuration evidence available");
        else unknowns.add("Observed source configuration cannot verify deployed lookup-key completeness");
        unknowns.add("Counterevidence check is a source-only attempt, NOT a proof of feature readiness or defect");
        return new ToolResult(Outcome.INCONCLUSIVE, List.of(),
            List.of("Validate upstream guarantees, deployment configuration and an E2E negative case"),
            unknowns);
    }

    private Evidence fact(String claim, String file, long line, String symbol, boolean codeConfirmed) {
        Level level = codeConfirmed && revision.matches("[0-9a-fA-F]{40}") && file != null
            && !file.isBlank() && line > 0 && symbol != null && !symbol.isBlank()
            ? Level.VERIFIED_CODE_FACT : Level.CONDITIONAL;
        return new Evidence(null, level, claim, revision, file, line, symbol, false);
    }
    private static long line(String value) {
        try { return Long.parseLong(value); } catch (RuntimeException ignored) { return -1; }
    }
    private static Key key(Evidence e) {
        return new Key(e.statement(), e.file(), e.line(), e.exactSymbol());
    }
}
