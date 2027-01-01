package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Source-only candidate benchmark, deliberately separated from the feature planner.
 * Truth is loaded by this evaluator ONLY, never copied into prompts, the agent state
 * or the analyzer's source root. These labels do not prove deployment defects.
 *
 * Usage:
 *   java --add-modules jdk.compiler -cp out com.paymentlens.demo.BlindEvaluationCli
 *   java --add-modules jdk.compiler -cp out com.paymentlens.demo.BlindEvaluationCli --ai --case refund-positive
 */
public final class BlindEvaluationCli {
    private BlindEvaluationCli() {}
    private static final Path MANIFEST = Path.of("evaluation/benchmark.tsv");

    enum Kind { POSITIVE, OFF_ROUTE, UNKNOWN_ROUTE, UNRELATED }
    record CaseSpec(String id, Path root, String market, String paymentType,
                    String requirement, Set<String> expectedHidden, Kind kind) {
        CaseSpec {
            expectedHidden = Collections.unmodifiableSet(new LinkedHashSet<>(expectedHidden));
        }
    }
    record Score(int tp, int fp, int fn) {}
    record CaseResult(CaseSpec spec, Set<String> predicted, int unparsed,
                      Score score, Set<String> firstVerify, Score firstVerifyScore,
                      int unparsedFirstVerify, SourceCitationAudit.Count citations,
                      Stop stop, int actions, int counterchecks,
                      int counterchecksOutstanding, int modelCalls, long elapsedMs,
                      boolean hasUnknowns) {}
    record Suite(List<CaseResult> cases, boolean ai, String model) {
        Suite { cases = List.copyOf(cases); }
    }

    public static void main(String[] args) throws Exception {
        boolean ai = false;
        String only = "";
        for (int i = 0; i < args.length; i++) {
            if ("--ai".equals(args[i])) ai = true;
            else if ("--case".equals(args[i]) && i+1 < args.length) only = args[++i];
            else throw new IllegalArgumentException("Usage: BlindEvaluationCli [--ai] [--case case-id]");
        }
        Suite suite = evaluate(load(MANIFEST), ai, only);
        System.out.print(report(suite));
    }

    static List<CaseSpec> load(Path file) throws IOException {
        if (!Files.isRegularFile(file)) throw new IllegalArgumentException("Benchmark manifest missing: " + file);
        List<CaseSpec> cases = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] fields = line.split("\t", -1);
            if (fields.length != 7) throw new IllegalArgumentException("Expected 7 TSV fields in benchmark manifest");
            String id = fields[0].trim();
            if (!id.matches("[a-z0-9-]{3,60}") || !ids.add(id))
                throw new IllegalArgumentException("Invalid or duplicate benchmark ID");
            Path root = Path.of(fields[1]).normalize();
            if (root.isAbsolute() || root.startsWith("..") || !Files.isDirectory(root))
                throw new IllegalArgumentException("Missing or unsafe fixture source root: " + id);
            String market = dashToNull(fields[2]);
            String paymentType = dashToNull(fields[3]);
            String requirement = fields[4].trim();
            if (requirement.isBlank()) throw new IllegalArgumentException("Missing requirement");
            Set<String> hidden = new LinkedHashSet<>();
            if (!fields[5].equals("-")) for (String label : fields[5].split(",")) {
                String value = label.trim();
                if (!value.matches("[a-zA-Z][a-zA-Z0-9]{1,79}")
                    || !hidden.add(value))
                    throw new IllegalArgumentException("Invalid hidden-input label");
                if (requirement.toLowerCase(Locale.ROOT).contains(value.toLowerCase(Locale.ROOT)))
                    throw new IllegalArgumentException("Answer leaked verbatim into requirement: " + id);
            }
            Kind kind = Kind.valueOf(fields[6].trim());
            if ((kind == Kind.POSITIVE) != !hidden.isEmpty())
                throw new IllegalArgumentException("Positive case requires hidden labels; negatives require none");
            cases.add(new CaseSpec(id, root, market, paymentType, requirement, hidden, kind));
        }
        if (cases.isEmpty()) throw new IllegalArgumentException("No benchmark cases");
        return List.copyOf(cases);
    }

    static Suite evaluate(List<CaseSpec> cases, boolean ai, String only) {
        ModelProvider.Selected provider = ai ? ModelProvider.fromEnvironment(System.getenv()) : null;
        List<CaseResult> results = new ArrayList<>();
        for (CaseSpec item : cases) {
            if (!only.isEmpty() && !only.equals(item.id())) continue;
            long started = System.nanoTime();
            AtomicInteger calls = new AtomicInteger();
            Planner planner = ai
                ? new ModelInvestigationPlanner((instructions, input) -> {
                    calls.incrementAndGet();
                    return provider.client().complete(instructions, input);
                })
                : new FeatureInvestigationCli.BaselinePlanner();

            // The entire investigation sees ONLY the requirement, route selectors and source
            // fixture. No label, case kind, answer set or benchmark metadata enters its state.
            // Route-selector roles are explicit domain semantics, NOT answer labels.
            // The manifest's expectedHidden/case kind are never sent to the model/tools.
            var routeRolesFile = item.root().resolve("route-selectors.tsv");
            FeatureRouteApplicability.SelectorRoles roles =
                FeatureRouteApplicability.SelectorRoles.empty();
            if (Files.isRegularFile(routeRolesFile)) {
                try {
                    roles = FeatureRouteApplicability.readSelectorRoles(routeRolesFile);
                } catch (IOException error) {
                    throw new IllegalStateException("Cannot read explicit route roles", error);
                }
            }
            var tools = new FeatureInvestigationTools(item.root(), "",
                new FeatureRouteApplicability.FeatureContext(item.market(), item.paymentType(), roles));
            Run run = FeatureInvestigationAgent.run(item.requirement(), planner,
                tools, Limits.defaults());

            LinkedHashSet<String> predicted = new LinkedHashSet<>();
            int unparsed = 0;
            for (Evidence evidence : run.state().evidence().values()) {
                if (!evidence.candidate()) continue;
                String name = candidateName(evidence.statement());
                if (name == null) unparsed++;
                else predicted.add(name);
            }
            // Evaluate what a human actually sees in the FIRST VERIFY section,
            // using the same source-derived JSON contract as the browser.
            // The independent expectedHidden labels are read only AFTER inference.
            var context = new FeatureRouteApplicability.FeatureContext(
                item.market(), item.paymentType(), roles);
            var firstTier = firstVerifyFromReport(
                InvestigationReportV2.toJson(run, context, "", "blind evaluation"));
            int counterchecks = (int) run.state().history().stream()
                .filter(h -> h.action() == Action.SEEK_COUNTEREVIDENCE
                    && h.outcome() != Outcome.UNKNOWN).count();
            results.add(new CaseResult(item, Collections.unmodifiableSet(predicted),
                unparsed, score(predicted, item.expectedHidden()),
                firstTier.names(), score(firstTier.names(), item.expectedHidden()),
                firstTier.unparsed(), SourceCitationAudit.check(item.root(), run),
                run.stop(), run.state().history().size(), counterchecks,
                run.counterchecksOutstanding().size(), calls.get(),
                (System.nanoTime()-started)/1_000_000L,
                !run.state().unknowns().isEmpty()));
        }
        if (results.isEmpty()) throw new IllegalArgumentException("Unknown benchmark case: " + only);
        return new Suite(results, ai, ai ? provider.provider() + "/" + provider.model() : "deterministic baseline");
    }

    record Tier(Set<String> names, int unparsed) {}

    /** Reuses actual report schema, never asks the LLM to assign arbitrary severity. */
    static Tier firstVerifyFromReport(String json) {
        Object raw = SimpleJson.parse(json);
        if (!(raw instanceof java.util.Map<?,?> doc)
            || !InvestigationReportV2.SCHEMA.equals(doc.get("schema"))
            || !(doc.get("findings") instanceof List<?> findings))
            throw new IllegalArgumentException("Invalid Agent report contract");
        LinkedHashSet<String> names = new LinkedHashSet<>();
        int unparsed = 0;
        for (Object value : findings) {
            if (!(value instanceof java.util.Map<?,?> item))
                throw new IllegalArgumentException("Invalid finding");
            if (!"FIRST_VERIFY".equals(item.get("reviewTier"))) continue;
            Object name = item.get("inputName");
            if (name instanceof String n && n.matches("[a-zA-Z][a-zA-Z0-9]{1,79}"))
                names.add(n);
            else unparsed++;
        }
        return new Tier(Collections.unmodifiableSet(names), unparsed);
    }

    /** This is a CANDIDATE scoring proxy, not measured incident/defect precision. */
    static Score score(Set<String> predicted, Set<String> expected) {
        Objects.requireNonNull(predicted);
        Objects.requireNonNull(expected);
        int tp = 0;
        for (String x : predicted) if (expected.contains(x)) tp++;
        return new Score(tp, predicted.size()-tp, expected.size()-tp);
    }

    /**
     * Deliberately fail-closed for future schema changes. The current evidence type
     * stores input= in the source-generated statement rather than a typed field.
     * Unparsed candidates are surfaced, NOT silently counted as true negatives.
     */
    static String candidateName(String statement) {
        String marker = "Potential prerequisite for selected source guard: input=";
        if (statement == null || !statement.startsWith(marker)) return null;
        int end = statement.indexOf(';', marker.length());
        if (end < 0) return null;
        String name = statement.substring(marker.length(), end).trim();
        return name.matches("[a-zA-Z][a-zA-Z0-9]{1,79}") ? name : null;
    }

    static String report(Suite suite) {
        StringBuilder out = new StringBuilder("# Blind Evaluation — v0.1 candidate benchmark\n\n")
            .append("Mode: ").append(suite.model())
            .append(" | cases: ").append(suite.cases().size()).append("\n\n")
            .append("**Scope:** Java source-only candidate discovery. Labels are isolated from ")
            .append("model prompts and analyzed source fixtures. These scores do NOT establish ")
            .append("a runtime defect rate, business impact, or production readiness.\n\n")
            .append("| Case | Kind | All candidates | First verify | Priority labels | Candidate TP/FP/FN | First-verify TP/FP/FN | Anchors V/M/I | Stop | Actions | LLM calls |\n")
            .append("|---|---|---|---|---|---|---|---|---:|---:|\n");
        int tp=0, fp=0, fn=0, ptp=0, pfp=0, pfn=0;
        int unparsed=0, unparsedFirst=0, incomplete=0, actions=0, modelCalls=0;
        int validAnchors=0, missingAnchors=0, invalidAnchors=0;
        long ms=0;
        for (CaseResult item : suite.cases()) {
            tp += item.score().tp();
            fp += item.score().fp();
            fn += item.score().fn();
            ptp += item.firstVerifyScore().tp();
            pfp += item.firstVerifyScore().fp();
            pfn += item.firstVerifyScore().fn();
            unparsed += item.unparsed();
            unparsedFirst += item.unparsedFirstVerify();
            validAnchors += item.citations().addressable();
            missingAnchors += item.citations().missing();
            invalidAnchors += item.citations().invalid();
            actions += item.actions();
            modelCalls += item.modelCalls();
            ms += item.elapsedMs();
            if (item.stop() != Stop.FINISHED || item.counterchecksOutstanding() > 0
                || item.unparsed() > 0 || item.unparsedFirstVerify() > 0
                || item.citations().invalid() > 0) incomplete++;
            out.append('|').append(item.spec().id()).append('|').append(item.spec().kind())
                .append('|').append(join(item.predicted()))
                .append('|').append(join(item.firstVerify()))
                .append('|').append(join(item.spec().expectedHidden()))
                .append('|').append(item.score().tp()).append('/').append(item.score().fp())
                .append('/').append(item.score().fn())
                .append('|').append(item.firstVerifyScore().tp()).append('/')
                .append(item.firstVerifyScore().fp()).append('/')
                .append(item.firstVerifyScore().fn())
                .append('|').append(item.citations().addressable()).append('/')
                .append(item.citations().missing()).append('/')
                .append(item.citations().invalid())
                .append('|').append(item.stop())
                .append('|').append(item.actions())
                .append('|').append(item.modelCalls()).append("|\n");
        }
        out.append("\n**Micro precision (priority hidden labels):** ")
            .append(ratio(tp, tp+fp)).append(" | **Micro recall:** ")
            .append(ratio(tp, tp+fn)).append(" | **TP/FP/FN:** ")
            .append(tp).append('/').append(fp).append('/').append(fn)
            .append(" | **Unparsed candidates:** ").append(unparsed)
            .append(" | **Incomplete investigations:** ").append(incomplete)
            .append("\n\n**First-verify tier (same report shown in UI):** micro precision ")
            .append(ratio(ptp, ptp+pfp))
            .append(" | micro recall ").append(ratio(ptp, ptp+pfn))
            .append(" | TP/FP/FN ").append(ptp).append('/').append(pfp).append('/').append(pfn)
            .append(" | unparsed first-verify labels ").append(unparsedFirst)
            .append(". These are source-only **review-order** scores, not confirmed ")
            .append("defect severity or a guarantee of prioritization quality.")
            .append("\n\n**Source anchor location audit:** ")
            .append(validAnchors).append(" addressable / ")
            .append(missingAnchors).append(" unanchored / ")
            .append(invalidAnchors).append(" invalid file-or-line references. ")
            .append("This checks whether a source location exists, NOT whether ")
            .append("the cited code logically supports the business claim.")
            .append("\n\n**Operations:** ").append(actions).append(" actions, ")
            .append(modelCalls).append(" logical LLM calls, ")
            .append(ms).append(" ms cumulative wall time (includes analysis; not API billing).\n\n")
            .append("**Interpretation:** Other discovered inputs are counted as false positives ")
            .append("for the *priority hidden-dependency label*, not proven incorrect code facts. ")
            .append("First-verify scoring uses the unchanged frozen labels; routine ")
            .append("source inputs remain in the candidate denominator even when folded ")
            .append("into the UI watch list. No predictions in an off-route case are ")
            .append("an appropriate abstention, not proof that the feature is ready. ")
            .append("FINISHED only certifies the bounded investigation procedure.\n")
            .append("\n**Limitations:** This first benchmark has one familiar payment domain and ")
            .append("one small isolated refund-review domain; it is NOT yet a representative ")
            .append("cross-domain blind sample. Exact-symbol citation accuracy, robustness ")
            .append("and comparison with coding agents remain separately unmeasured.\n");
        return out.toString();
    }

    private static String join(Set<String> values) {
        return values.isEmpty() ? "—" : String.join(", ", values);
    }
    private static String ratio(int numerator, int denominator) {
        return denominator == 0 ? "N/A" :
            String.format(Locale.ROOT, "%.2f", numerator/(double)denominator);
    }
    private static String dashToNull(String value) {
        return value.isBlank() || value.equals("-") ? null : value;
    }
}
