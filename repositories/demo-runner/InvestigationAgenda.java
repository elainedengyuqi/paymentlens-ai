package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.util.*;

/**
 * Current, evidence-grounded tool choices for a bounded investigation.
 * This is a capability gate, not a risk verdict or an LLM-generated dependency.
 * No payment-field, market or scenario names appear here.
 */
public final class InvestigationAgenda {
    private InvestigationAgenda() {}

    public record NextStep(Action action, String evidenceId, String question) {
        public NextStep {
            Objects.requireNonNull(action);
            Objects.requireNonNull(evidenceId);
            Objects.requireNonNull(question);
        }
        public boolean matches(Decision decision) {
            return action == decision.action() && evidenceId.equals(decision.evidenceId());
        }
    }

    private static final List<Action> ANALYSIS = List.of(
        Action.EXPLORE_DEPENDENCIES, Action.CHECK_APPLICABILITY,
        Action.INVESTIGATE_INPUT, Action.INSPECT_CONFIGURATION);

    public static List<NextStep> available(Snapshot state) {
        Objects.requireNonNull(state);
        if (state.history().isEmpty()) {
            return List.of(new NextStep(Action.DISCOVER_ENTRIES, "",
                "Which source-backed feature entry paths and guarded prerequisites warrant investigation?"));
        }
        Set<String> completed = new HashSet<>();
        for (ActionRecord action : state.history())
            completed.add(key(action.action(), action.evidenceId()));

        List<NextStep> options = new ArrayList<>();
        for (var entry : state.evidence().entrySet()) {
            String id = entry.getKey();
            Evidence finding = entry.getValue();
            // Derived evidence is not an independent investigation target:
            // it has no bound exact-symbol path in the tool adapter.
            if (!finding.candidate()) continue;
            for (Action action : ANALYSIS) {
                if (!completed.contains(key(action, id)))
                    options.add(new NextStep(action, id, question(action, id, finding)));
            }
            // Challenge only after all four distinct evidence checks have been attempted.
            if (ANALYSIS.stream().allMatch(a -> completed.contains(key(a, id)))
                && !completed.contains(key(Action.SEEK_COUNTEREVIDENCE, id)))
                options.add(new NextStep(Action.SEEK_COUNTEREVIDENCE, id,
                    "For " + id + ", which upstream alternatives, route guards or source configuration "
                    + "could weaken this prerequisite hypothesis? What remains unverified?"));
        }
        if (options.isEmpty())
            options.add(new NextStep(Action.FINISH, "",
                "Conclude bounded investigation; preserve unresolved coverage and readiness questions."));
        return List.copyOf(options);
    }

    private static String question(Action action, String id, Evidence evidence) {
        String location = evidence.file() + ":" + evidence.line();
        return switch (action) {
            case EXPLORE_DEPENDENCIES ->
                "Which exact-symbol dataflow hops support " + id + " at " + location + "?";
            case CHECK_APPLICABILITY ->
                "Is the observed guarded route for " + id + " locally applicable, and what dispatch remains unknown?";
            case INVESTIGATE_INPUT ->
                "What exact-symbol upstream branches supply " + id + " (" + evidence.exactSymbol()
                + "), including possible null alternatives and unresolved sources?";
            case INSPECT_CONFIGURATION ->
                "Which source-resolved configuration reads and literal-key writes are connected to " + id
                + ", and what deployment evidence is missing?";
            default -> throw new IllegalArgumentException("Not a candidate analysis action");
        };
    }
    private static String key(Action action, String id) { return action + "\u001f" + id; }
}
