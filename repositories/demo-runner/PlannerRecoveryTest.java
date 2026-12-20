package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Replays a multi-candidate investigation where model selection degrades late.
 * No external API key, Java payment implementation or payment-field name needed.
 */
public final class PlannerRecoveryTest {
    private PlannerRecoveryTest() {}

    public static void main(String[] args) {
        var modelCalls = new AtomicInteger();
        var retriesAtLateStep = new AtomicInteger();
        ModelInvestigationPlanner planner = new ModelInvestigationPlanner((instructions, context) -> {
            modelCalls.incrementAndGet();
            String history = context.substring(context.indexOf("PREVIOUS INVESTIGATION RESULTS:\n")
                + "PREVIOUS INVESTIGATION RESULTS:\n".length(),
                context.indexOf("OPEN QUESTIONS:\n"));
            int completed = history.isBlank() ? 0 : history.split("\\R").length;
            if (completed == 14) {
                retriesAtLateStep.incrementAndGet();
                return "FINISH|-|Skip outstanding investigations";
            }
            String available = context.substring(context.indexOf(
                "AVAILABLE STEPS (the ONLY allowed ACTION|ID pairs):\n")
                + "AVAILABLE STEPS (the ONLY allowed ACTION|ID pairs):\n".length(),
                context.indexOf("REMAINING ACTION BUDGET:"));
            String[] options = available.lines().filter(s -> !s.isBlank()).toArray(String[]::new);
            if (options.length == 0) throw new AssertionError("No actionable agenda");
            String[] first = options[0].split("\\|", 3);
            return first[0] + "|" + first[1] + "|Inspect first allowed finding";
        });

        Tools tools = (decision, state) -> {
            if (decision.action() == Action.DISCOVER_ENTRIES) {
                List<Evidence> candidates = new ArrayList<>();
                for (int i=0;i<3;i++)
                    candidates.add(new Evidence(null, Level.CONDITIONAL,
                        "Potential code prerequisite for upstream input " + i,
                        "test-revision", "Example.java", i+1, "pkg.Input#arg" + i, true));
                return new ToolResult(Outcome.FOUND, candidates, List.of(),
                    List.of("Source evidence cannot establish production completeness"));
            }
            if (decision.action() == Action.SEEK_COUNTEREVIDENCE)
                return new ToolResult(Outcome.INCONCLUSIVE, List.of(), List.of(),
                    List.of("Source-only counterexample is not evidence of runtime failure"));
            // Every candidate shares an existing code dependency: new action,
            // but often zero new evidence.
            return new ToolResult(Outcome.FOUND,
                List.of(new Evidence(null, Level.CONDITIONAL, "Shared route evidence",
                    "test-revision","Shared.java", 8, "pkg.Shared#route", false)),
                List.of(), List.of());
        };
        Run run = FeatureInvestigationAgent.run("A blind feature scenario",planner,tools,
            new Limits(25,60,3));
        check(run.stop() == Stop.FINISHED,
            "Invalid late model choice should not abort supported source investigation: "+run.stop());
        check(retriesAtLateStep.get() == 2, "Invalid late selection should be tried at most twice");
        check(run.state().history().size() == 16, "Three candidates require 16 read-only actions");
        check(run.state().history().stream().filter(step ->
            step.reason().startsWith("PLANNER_FALLBACK:")).count() == 1,
            "Single explicit deterministic planner fallback must be audited");
        check(run.state().history().stream().filter(step ->
            step.action() == Action.SEEK_COUNTEREVIDENCE
            && step.outcome() == Outcome.INCONCLUSIVE).count() == 3,
            "All three candidate counterchecks should execute");
        check(run.counterchecksOutstanding().isEmpty(),
            "Successful allowed checks should not remain outstanding");
        check(run.state().unknowns().stream().anyMatch(s -> s.contains("Model choice was rejected")),
            "Planner fallback uncertainty must remain explicit");
        check(run.state().unknowns().stream().anyMatch(s -> s.contains("production completeness")),
            "Source-only readiness limits must not vanish");
        check(modelCalls.get() > 14, "Test did not exercise a late failing model call");

        System.out.println("PASS late-model failure bounded recovery; 3 candidates, 16 tool actions");
    }
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
