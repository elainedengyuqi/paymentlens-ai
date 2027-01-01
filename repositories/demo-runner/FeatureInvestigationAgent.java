package com.paymentlens.demo;

import java.util.*;

/** Bounded read-only investigation. Model decisions cannot create code facts. */
public final class FeatureInvestigationAgent {
    private FeatureInvestigationAgent() {}

    public enum Action { DISCOVER_ENTRIES, EXPLORE_DEPENDENCIES, CHECK_APPLICABILITY,
        INVESTIGATE_INPUT, INSPECT_CONFIGURATION, SEEK_COUNTEREVIDENCE, FINISH }
    public enum Level { VERIFIED_CODE_FACT, CONDITIONAL, UNKNOWN }
    /** UNKNOWN is unavailable/unsupported tool coverage; INCONCLUSIVE is a completed investigation without a verdict. */
    public enum Outcome { FOUND, NO_RESULT, INCONCLUSIVE, UNKNOWN }
    public enum Stop { FINISHED, REVIEW_REQUIRED, BUDGET_EXHAUSTED, INVALID_ACTION,
        REPEATED_ACTION, TOOL_ERROR, PLANNER_ERROR, STALLED }

    /** IDs are assigned here; tool adapters return unnumbered evidence. */
    public record Evidence(String id, Level level, String statement, String revision,
                           String file, long line, String exactSymbol, boolean candidate) {
        public Evidence {
            Objects.requireNonNull(level);
            if (statement == null || statement.isBlank()) throw new IllegalArgumentException("Empty evidence");
            if (level == Level.VERIFIED_CODE_FACT && (blank(revision) || blank(file)
                || line < 1 || blank(exactSymbol)))
                throw new IllegalArgumentException("Verified facts require revision/file/line/symbol");
        }
        public Evidence numbered(String id) {
            return new Evidence(id, level, statement, revision, file, line, exactSymbol, candidate);
        }
    }
    public record Decision(Action action, String evidenceId, String reason) {
        public Decision {
            Objects.requireNonNull(action);
            evidenceId = evidenceId == null ? "" : evidenceId.trim();
            reason = reason == null ? "" : reason.trim();
            if (reason.length() > 400 || reason.contains("\n") || reason.contains("\r"))
                throw new IllegalArgumentException("Invalid decision reason");
        }
    }
    public record ToolResult(Outcome outcome, List<Evidence> evidence, List<String> questions,
                             List<String> unknowns) {
        public ToolResult {
            Objects.requireNonNull(outcome);
            evidence = List.copyOf(evidence);
            questions = List.copyOf(questions);
            unknowns = List.copyOf(unknowns);
        }
        public static ToolResult unknown(String reason) {
            return new ToolResult(Outcome.UNKNOWN, List.of(), List.of(), List.of(reason));
        }
    }
    /** Keeps the selected reason with each tool result for a reviewable investigation trail. */
    public record ActionRecord(Action action, String evidenceId, Outcome outcome, int added,
                               String reason) {
        public ActionRecord(Action action, String evidenceId, Outcome outcome, int added) {
            this(action, evidenceId, outcome, added, "");
        }
    }
    public record Snapshot(String requirement, Map<String,Evidence> evidence,
                           List<String> questions, List<String> unknowns,
                           List<ActionRecord> history, int remaining) {
        public Snapshot {
            evidence = Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
            questions = List.copyOf(questions);
            unknowns = List.copyOf(unknowns);
            history = List.copyOf(history);
        }
    }
    public record Run(Snapshot state, Stop stop, List<String> counterchecksOutstanding) {
        public Run { counterchecksOutstanding = List.copyOf(counterchecksOutstanding); }
    }
    @FunctionalInterface public interface Planner { Decision choose(Snapshot state) throws Exception; }
    @FunctionalInterface public interface Tools {
        ToolResult execute(Decision decision, Snapshot state) throws Exception;
    }
    public record Limits(int actions, int evidence, int stalls) {
        public Limits {
            if (actions < 1 || actions > 40 || evidence < 1 || evidence > 500
                || stalls < 1 || stalls > actions) throw new IllegalArgumentException("Invalid limits");
        }
        public static Limits defaults() { return new Limits(40, 200, 3); }
    }

    public static Run run(String requirement, Planner planner, Tools tools, Limits limits) {
        if (blank(requirement) || requirement.length() > 4000)
            throw new IllegalArgumentException("Requirement must be 1-4000 chars");
        Objects.requireNonNull(planner); Objects.requireNonNull(tools); Objects.requireNonNull(limits);
        Map<String,Evidence> ledger = new LinkedHashMap<>();
        Set<String> questions = new LinkedHashSet<>(), unknowns = new LinkedHashSet<>();
        List<ActionRecord> history = new ArrayList<>();
        Set<String> actionsDone = new HashSet<>(), challenged = new HashSet<>(), fingerprints = new HashSet<>();
        int stalled = 0;
        for (int step = 0; step < limits.actions(); step++) {
            Snapshot state = snap(requirement, ledger, questions, unknowns, history, limits.actions()-step);
            Decision decision;
            try { decision = Objects.requireNonNull(planner.choose(state)); }
            catch (Exception failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                unknowns.add("Planner error: " + failure.getClass().getSimpleName()
                    + safePlannerFailure(failure));
                return end(requirement, ledger, questions, unknowns, history,
                    Stop.PLANNER_ERROR, limits.actions()-step, challenged);
            }
            boolean untargeted = decision.action() == Action.DISCOVER_ENTRIES
                || decision.action() == Action.FINISH;
            if (untargeted ? !decision.evidenceId().isBlank()
                : !ledger.containsKey(decision.evidenceId())
                    || !ledger.get(decision.evidenceId()).candidate()) {
                unknowns.add("Unknown or invalid evidence target: " + decision.evidenceId());
                return end(requirement, ledger, questions, unknowns, history,
                    Stop.INVALID_ACTION, limits.actions()-step, challenged);
            }
            if (decision.action() == Action.FINISH)
                return end(requirement, ledger, questions, unknowns, history,
                    outstanding(ledger, challenged).isEmpty() ? Stop.FINISHED : Stop.REVIEW_REQUIRED,
                    limits.actions()-step, challenged);
            if (!actionsDone.add(decision.action() + "\u001f" + decision.evidenceId())) {
                unknowns.add("Repeated investigation action rejected");
                return end(requirement, ledger, questions, unknowns, history,
                    Stop.REPEATED_ACTION, limits.actions()-step, challenged);
            }
            ToolResult result;
            try { result = Objects.requireNonNull(tools.execute(decision, state)); }
            catch (Exception failure) {
                unknowns.add("Tool failed: " + decision.action() + " / " + failure.getClass().getSimpleName());
                return end(requirement, ledger, questions, unknowns, history,
                    Stop.TOOL_ERROR, limits.actions()-step-1, challenged);
            }
            int before = ledger.size();
            for (Evidence e : result.evidence()) {
                String key = e.level() + "|" + e.revision() + "|" + e.file() + "|"
                    + e.line() + "|" + e.exactSymbol() + "|" + e.statement() + "|" + e.candidate();
                if (fingerprints.contains(key)) continue;
                if (ledger.size() >= limits.evidence()) {
                    unknowns.add("Evidence limit reached; remaining evidence unexamined");
                    return end(requirement, ledger, questions, unknowns, history,
                        Stop.BUDGET_EXHAUSTED, limits.actions()-step-1, challenged);
                }
                String id = "E" + (ledger.size()+1);
                ledger.put(id, e.numbered(id));
                fingerprints.add(key);
            }
            // A blocked or unsupported countercheck must not count as an attempted verification.
            // Do not mark a check complete until its evidence has been successfully recorded.
            if (decision.action() == Action.SEEK_COUNTEREVIDENCE
                && result.outcome() != Outcome.UNKNOWN) challenged.add(decision.evidenceId());
            questions.addAll(result.questions());
            unknowns.addAll(result.unknowns());
            history.add(new ActionRecord(decision.action(), decision.evidenceId(), result.outcome(),
                ledger.size()-before, decision.reason()));
            if (decision.reason().startsWith("PLANNER_FALLBACK:"))
                unknowns.add("Model choice was rejected; allowlisted deterministic fallback used for "
                    + decision.action() + " " + decision.evidenceId());
            if (result.outcome() == Outcome.UNKNOWN)
                unknowns.add("Tool coverage unavailable or unsupported: " + decision.action());
            // A new, supported investigation step is progress even if its evidence
            // duplicates another finding's source facts. Shared routes and config
            // lookups commonly yield zero NEW ledger entries for distinct inputs.
            // Count only unavailable/unsupported tools toward the stall guard;
            // unique actions and the overall action budget already bound the loop.
            stalled = result.outcome() == Outcome.UNKNOWN ? stalled+1 : 0;
            if (stalled >= limits.stalls()) {
                unknowns.add("Investigation stalled");
                return end(requirement, ledger, questions, unknowns, history,
                    Stop.STALLED, limits.actions()-step-1, challenged);
            }
        }
        unknowns.add("Action budget reached; exploration incomplete");
        return end(requirement, ledger, questions, unknowns, history, Stop.BUDGET_EXHAUSTED, 0, challenged);
    }

    private static Snapshot snap(String req, Map<String,Evidence> e, Set<String> q,
                                 Set<String> u, List<ActionRecord> h, int left) {
        return new Snapshot(req, e, new ArrayList<>(q), new ArrayList<>(u), h, left);
    }
    private static List<String> outstanding(Map<String,Evidence> e, Set<String> checked) {
        List<String> result = new ArrayList<>();
        e.forEach((id, item) -> { if (item.candidate() && !checked.contains(id)) result.add(id); });
        return result;
    }
    private static Run end(String req, Map<String,Evidence> e, Set<String> q,
                           Set<String> u, List<ActionRecord> h, Stop reason, int left,
                           Set<String> checked) {
        List<String> remaining = outstanding(e, checked);
        if (!remaining.isEmpty()) u.add("Counterevidence not investigated for " + remaining);
        return new Run(snap(req, e, q, u, h, left), reason, remaining);
    }
    /** Include only known-safe transport failure categories; never echo raw API output. */
    private static String safePlannerFailure(Exception error) {
        if (!(error instanceof java.io.IOException)) return "";
        String message = error.getMessage();
        if (message == null) return "";
        if (message.matches("Model endpoint HTTP [0-9]{3}( \\[(?:rate_limit_exceeded|insufficient_quota|credit_balance_exhausted|organization_usage_limit_exceeded|organization_spend_limit_exceeded|project_spend_limit_exceeded|api_key_spend_limit_exceeded|unclassified_429|RESOURCE_EXHAUSTED|UNAUTHENTICATED|PERMISSION_DENIED|INVALID_ARGUMENT|NOT_FOUND|FAILED_PRECONDITION|INTERNAL|UNAVAILABLE|DEADLINE_EXCEEDED)\\])?"))
            return " (" + message + ")";
        if (java.util.Set.of("Incomplete model response", "Missing output_text",
                "Malformed model JSON").contains(message))
            return " (" + message + ")";
        return " (model transport I/O failure; see local network configuration)";
    }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
