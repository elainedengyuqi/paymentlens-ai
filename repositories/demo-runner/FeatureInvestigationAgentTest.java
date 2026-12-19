package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline contracts for the read-only evidence-led investigation boundary. */
public final class FeatureInvestigationAgentTest {
    private FeatureInvestigationAgentTest() {}
    public static void main(String[] args) throws Exception {
        completesAfterCountercheck();
        refusesPrematureReadiness();
        unavailableCountercheckDoesNotCount();
        refusesInventedTarget();
        refusesRepeatedAction();
        respectsActionBudget();
        keepsDistinctSymbols();
        checksFactAnchors();
        validatesModelProtocol();
        System.out.println("PASS bounded investigation safety and planning contracts (9 groups)");
    }
    private static Evidence evidence(String symbol, boolean candidate) {
        return new Evidence(null, Level.CONDITIONAL, "Candidate " + symbol, "",
            "src/Demo.java", 10, symbol, candidate);
    }
    private static ToolResult discovery() {
        return new ToolResult(Outcome.FOUND,
            List.of(evidence("sample.One#value", true)), List.of("Find upstream guarantees"), List.of());
    }
    private static void completesAfterCountercheck() {
        AtomicInteger round = new AtomicInteger();
        Planner planner = state -> switch (round.getAndIncrement()) {
            case 0 -> new Decision(Action.DISCOVER_ENTRIES, "", "Begin");
            case 1 -> new Decision(Action.SEEK_COUNTEREVIDENCE, "E1", "Challenge");
            default -> new Decision(Action.FINISH, "", "End");
        };
        Tools tools = (decision, state) -> decision.action() == Action.DISCOVER_ENTRIES
            ? discovery() : new ToolResult(Outcome.INCONCLUSIVE, List.of(), List.of(),
                List.of("Runtime config not independently checked"));
        Run run = FeatureInvestigationAgent.run("A feature", planner, tools, new Limits(5, 20, 3));
        check(run.stop() == Stop.FINISHED, "Should finish only after challenge");
        check(run.counterchecksOutstanding().isEmpty(), "Challenge not tracked");
        check(run.state().history().size() == 2, "Action audit missing");
        check(run.state().unknowns().stream().anyMatch(x -> x.contains("Runtime config")),
            "Unknown must remain");
        check(run.state().history().get(1).outcome() == Outcome.INCONCLUSIVE,
            "Completed but inconclusive challenge should be recorded");
        check(run.state().unknowns().stream().noneMatch(x -> x.contains("Tool coverage unavailable")),
            "An inconclusive result must not imply missing tool coverage");
    }
    private static void unavailableCountercheckDoesNotCount() {
        Planner planner = s -> s.history().isEmpty()
            ? new Decision(Action.DISCOVER_ENTRIES, "", "Discover")
            : s.history().size() == 1
                ? new Decision(Action.SEEK_COUNTEREVIDENCE, "E1", "Challenge")
                : new Decision(Action.FINISH, "", "Stop");
        Tools tools = (d,s) -> d.action() == Action.DISCOVER_ENTRIES
            ? discovery() : ToolResult.unknown("Countercheck implementation unavailable");
        Run run = FeatureInvestigationAgent.run("Feature", planner, tools, new Limits(4,20,3));
        check(run.stop() == Stop.REVIEW_REQUIRED, "Unavailable countercheck cannot complete review");
        check(run.counterchecksOutstanding().equals(List.of("E1")), "Missing countercheck must stay outstanding");
        check(run.state().unknowns().stream().anyMatch(u -> u.contains("Tool coverage unavailable")),
            "Missing tool coverage must be reported");
    }
    private static void refusesPrematureReadiness() {
        Planner planner = s -> s.history().isEmpty()
            ? new Decision(Action.DISCOVER_ENTRIES, "", "")
            : new Decision(Action.FINISH, "", "");
        Run run = FeatureInvestigationAgent.run("Feature",planner,(d,s)-> discovery(),
            new Limits(4,20,2));
        check(run.stop() == Stop.REVIEW_REQUIRED, "Premature finish accepted");
        check(run.counterchecksOutstanding().equals(List.of("E1")), "Missing challenge target");
    }
    private static void refusesInventedTarget() {
        Run run = FeatureInvestigationAgent.run("Feature",
            s -> new Decision(Action.INVESTIGATE_INPUT, "E99", ""),
            (d,s)->{throw new AssertionError("Tool invoked for invented evidence ID");},
            new Limits(2,10,2));
        check(run.stop() == Stop.INVALID_ACTION, "Invented E-ID accepted");
    }
    private static void refusesRepeatedAction() {
        Run run = FeatureInvestigationAgent.run("Feature",
            s -> new Decision(Action.DISCOVER_ENTRIES, "", ""),
            (d,s)->discovery(), new Limits(3,20,2));
        check(run.stop() == Stop.REPEATED_ACTION, "Repeated request not rejected");
    }
    private static void respectsActionBudget() {
        Run run = FeatureInvestigationAgent.run("Feature",
            s -> new Decision(Action.DISCOVER_ENTRIES, "", ""),
            (d,s)->discovery(), new Limits(1,20,1));
        check(run.stop() == Stop.BUDGET_EXHAUSTED, "Budget ignored");
        check(!run.state().unknowns().isEmpty(), "Exhaustion was not recorded");
    }
    private static void keepsDistinctSymbols() {
        Tools tools = (d,s) -> new ToolResult(Outcome.FOUND, List.of(
            evidence("pkg.First#city", false), evidence("pkg.Second#city", false),
            evidence("pkg.First#city", false)), List.of(), List.of());
        Run run = FeatureInvestigationAgent.run("Feature",
            s -> s.history().isEmpty()
                ? new Decision(Action.DISCOVER_ENTRIES, "", "")
                : new Decision(Action.FINISH, "", ""),
            tools, new Limits(3,20,2));
        check(run.state().evidence().size() == 2, "Must dedupe exact fact, not name");
        check(!run.state().evidence().get("E1").exactSymbol()
            .equals(run.state().evidence().get("E2").exactSymbol()),
            "Distinct exact symbols collapsed");
    }
    private static void checksFactAnchors() {
        try {
            new Evidence(null, Level.VERIFIED_CODE_FACT, "Unsafe claim", "", "src/Demo.java",
                1, "pkg.Demo#x", false);
            throw new AssertionError("Unanchored code fact accepted");
        } catch (IllegalArgumentException expected) { }
    }
    private static void validatesModelProtocol() throws Exception {
        var valid = new ModelInvestigationPlanner((system,input)->{
            check(input.contains("UNTRUSTED REQUIREMENT"), "Requirement context missing");
            return "DISCOVER_ENTRIES|-|Start";
        });
        check(valid.choose(new Snapshot("Feature", Map.of(), List.of(), List.of(), List.of(), 3))
            .action() == Action.DISCOVER_ENTRIES, "Valid planner result rejected");
        var invalid = new ModelInvestigationPlanner((system,input)->"DISCOVER_ENTRIES|E404|Wrong target");
        Run result = FeatureInvestigationAgent.run("Feature", invalid, (d,s)->discovery(),
            new Limits(3,10,2));
        check(result.stop() == Stop.INVALID_ACTION, "Invalid model target allowed");
        try {
            new ModelInvestigationPlanner((system,input)->"FINISH|-|Done\nEXTRA")
                .choose(new Snapshot("Feature", Map.of(), List.of(), List.of(), List.of(), 3));
            throw new AssertionError("Model multiline injection accepted");
        } catch (IllegalArgumentException expected) { }
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
