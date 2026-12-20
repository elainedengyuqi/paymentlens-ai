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
        validatesPerFindingAgenda();
        refusesDerivedEvidenceTarget();
        acceptsCompletedChecksWithNoNewEvidence();
        stillStopsRepeatedUnsupportedTools();
        reportsTransportFailureWithoutFallback();
        permitsAutomaticFinishOnlyAtEnd();
        retriesIncompleteModelReplyOnce();
        reportsCategorized429WithoutToolCalls();
        System.out.println("PASS bounded investigation safety and planning contracts (17 groups)");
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
        var state = new Snapshot("Feature", Map.of(), List.of(), List.of(), List.of(), 3);
        var retryCount = new AtomicInteger();
        var corrected = new ModelInvestigationPlanner((system,input) ->
            retryCount.incrementAndGet() == 1
                ? "DISCOVER_ENTRIES|E404|Wrong target" : "DISCOVER_ENTRIES|-|Corrected choice");
        Decision fixed = corrected.choose(state);
        check(fixed.action() == Action.DISCOVER_ENTRIES && retryCount.get() == 2,
            "Invalid model choice should receive one corrective retry");

        var invalid = new ModelInvestigationPlanner((system,input) ->
            "DISCOVER_ENTRIES|E404|Wrong target");
        Decision fallback = invalid.choose(state);
        check(fallback.action() == Action.DISCOVER_ENTRIES && fallback.evidenceId().isBlank()
            && fallback.reason().startsWith("PLANNER_FALLBACK:"),
            "Repeated invalid choices must use a labeled allowlisted fallback");

        var multiline = new ModelInvestigationPlanner((system,input) ->
            "FINISH|-|Done\nEXTRA");
        Decision safe = multiline.choose(state);
        check(safe.action() == Action.DISCOVER_ENTRIES
            && safe.reason().contains("MULTILINE_RESPONSE"),
            "Multiline model output must not be executed");
    }

    private static void validatesPerFindingAgenda() throws Exception {
        Evidence candidate = evidence("pkg.Sample#candidate", true).numbered("E1");
        Evidence derived = evidence("pkg.Sample#derived", false).numbered("E2");
        List<ActionRecord> history = List.of(new ActionRecord(Action.DISCOVER_ENTRIES,
            "", Outcome.FOUND, 2, "Discovered source evidence"));
        var state = new Snapshot("Feature", Map.of("E1", candidate, "E2", derived),
            List.of(), List.of(), history, 8);
        var available = InvestigationAgenda.available(state);
        check(available.stream().allMatch(option -> option.evidenceId().equals("E1")),
            "Derived evidence must never be a tool target");
        check(available.stream().noneMatch(option -> option.action() == Action.FINISH
            || option.action() == Action.SEEK_COUNTEREVIDENCE),
            "Finish and countercheck cannot precede prerequisite investigation");
        check(available.stream().anyMatch(option -> option.action() == Action.INVESTIGATE_INPUT
            && option.question().contains("pkg.Sample#candidate")),
            "Input-specific investigation question missing");

        var earlyFinish = new ModelInvestigationPlanner((sys,context)->"FINISH|-|too soon");
        Decision safeEarly = earlyFinish.choose(state);
        check(safeEarly.action() != Action.FINISH
            && safeEarly.reason().startsWith("PLANNER_FALLBACK:"),
            "Premature finish may not execute even after two invalid responses");
        var forged = new ModelInvestigationPlanner((sys,context)->"INVESTIGATE_INPUT|E2|derived");
        Decision safeForged = forged.choose(state);
        check(!safeForged.evidenceId().equals("E2")
            && safeForged.reason().startsWith("PLANNER_FALLBACK:"),
            "Model may not invoke unbound derived evidence even after retries");

        var allActions = new ArrayList<>(history);
        for (Action a : List.of(Action.EXPLORE_DEPENDENCIES, Action.CHECK_APPLICABILITY,
                Action.INVESTIGATE_INPUT, Action.INSPECT_CONFIGURATION)) {
            allActions.add(new ActionRecord(a, "E1", Outcome.INCONCLUSIVE, 0, "Checked"));
        }
        var readyToChallenge = new Snapshot("Feature", state.evidence(), List.of(), List.of(),
            allActions, 3);
        var challenge = InvestigationAgenda.available(readyToChallenge);
        check(challenge.size() == 1 && challenge.get(0).action() == Action.SEEK_COUNTEREVIDENCE,
            "Countercheck should become available after evidence investigation");
        allActions.add(new ActionRecord(Action.SEEK_COUNTEREVIDENCE,"E1",
            Outcome.INCONCLUSIVE,0,"Checked alternative"));
        var finished = new Snapshot("Feature", state.evidence(), List.of(), List.of(), allActions, 2);
        check(InvestigationAgenda.available(finished).get(0).action() == Action.FINISH,
            "Bounded stop should only become available after checking alternatives");
    }

    private static void refusesDerivedEvidenceTarget() {
        Planner planner = s -> s.history().isEmpty()
            ? new Decision(Action.DISCOVER_ENTRIES,"","Start")
            : new Decision(Action.INVESTIGATE_INPUT,"E1","Unbound");
        Run run = FeatureInvestigationAgent.run("Feature", planner, (d,s) ->
            new ToolResult(Outcome.FOUND, List.of(evidence("pkg.Derived#only", false)),
                List.of(), List.of()), new Limits(3,10,2));
        check(run.stop() == Stop.INVALID_ACTION, "Derived evidence must not be accepted as a target");
    }

    /** Regression: shared route/config facts can be reported for distinct input checks. */
    private static void acceptsCompletedChecksWithNoNewEvidence() {
        var planner = new FeatureInvestigationCli.BaselinePlanner();
        var sharedFact = evidence("pkg.Shared#lookup", false);
        Tools tools = (decision, state) -> switch (decision.action()) {
            case DISCOVER_ENTRIES -> discovery();
            case SEEK_COUNTEREVIDENCE -> new ToolResult(Outcome.INCONCLUSIVE,
                List.of(), List.of(), List.of());
            default -> new ToolResult(Outcome.FOUND, List.of(sharedFact),
                List.of(), List.of());
        };
        Run run = FeatureInvestigationAgent.run("Feature", planner, tools,
            new Limits(9, 20, 2));
        check(run.stop() == Stop.FINISHED,
            "Shared evidence must not cause STALLED: " + run.stop());
        check(run.state().history().size() == 6,
            "Four analysis tools and a countercheck should execute");
        check(run.state().history().stream().filter(h -> h.added() == 0).count() >= 3,
            "Regression needs repeated source evidence with zero new facts");
        check(run.state().history().stream().anyMatch(h -> h.action() ==
            Action.SEEK_COUNTEREVIDENCE && h.outcome() == Outcome.INCONCLUSIVE),
            "Countercheck never reached");
        check(run.counterchecksOutstanding().isEmpty(), "Countercheck missing");
    }

    /** UNKNOWN means a tool could not perform a check, not a conclusive empty search. */
    private static void stillStopsRepeatedUnsupportedTools() {
        Tools tools = (decision, state) -> decision.action() == Action.DISCOVER_ENTRIES
            ? discovery() : ToolResult.unknown("Unsupported source inspection");
        Run run = FeatureInvestigationAgent.run("Feature",
            new FeatureInvestigationCli.BaselinePlanner(), tools,
            new Limits(9, 20, 2));
        check(run.stop() == Stop.STALLED,
            "Consecutive unavailable tools should still stop investigation");
        check(run.state().history().stream().filter(h -> h.outcome() == Outcome.UNKNOWN).count() == 2,
            "Stall limit must apply to missing tool coverage");
        check(!run.counterchecksOutstanding().isEmpty(),
            "Unsupported checks must not certify a prerequisite");
    }

    private static void reportsTransportFailureWithoutFallback() {
        var calls = new AtomicInteger();
        var planner = new ModelInvestigationPlanner((system,input) -> {
            calls.incrementAndGet();
            throw new java.io.IOException("Model endpoint HTTP 429");
        });
        Run run = FeatureInvestigationAgent.run("Feature", planner, (d,state)->discovery(),
            new Limits(4,20,2));
        check(run.stop() == Stop.PLANNER_ERROR, "API failure cannot become fallback");
        check(calls.get() == 1, "Transport failures should not trigger selection retries");
        check(run.state().history().isEmpty(), "No tool should run after a model API failure");
        check(run.state().unknowns().stream().anyMatch(u -> u.contains("HTTP 429")),
            "A safe transport failure category should appear in unknowns");
    }

    private static void permitsAutomaticFinishOnlyAtEnd() throws Exception {
        var step = new ActionRecord(Action.DISCOVER_ENTRIES, "", Outcome.NO_RESULT, 0, "Done");
        var ended = new Snapshot("Feature", Map.of(), List.of(), List.of(), List.of(step), 2);
        var calls = new AtomicInteger();
        var planner = new ModelInvestigationPlanner((system,input) -> {
            calls.incrementAndGet();
            throw new IllegalStateException("No model call expected");
        });
        Decision choice = planner.choose(ended);
        check(choice.action() == Action.FINISH && calls.get() == 0,
            "Unambiguous FINISH should not require an API request");
    }

    private static void retriesIncompleteModelReplyOnce() throws Exception {
        var calls = new AtomicInteger();
        var planner = new ModelInvestigationPlanner((system,input) -> {
            if (calls.incrementAndGet() == 1)
                throw new java.io.IOException("Incomplete model response");
            return "DISCOVER_ENTRIES|-|Investigate source entries";
        });
        Decision answer = planner.choose(new Snapshot(
            "Feature", Map.of(), List.of(), List.of(), List.of(), 3));
        check(calls.get() == 2 && answer.action() == Action.DISCOVER_ENTRIES,
            "Truncated model reply should be retried once");
        check(answer.reason().startsWith("MODEL_RETRY_ACCEPTED:"),
            "Recovered incomplete reply should remain visible in audit");
    }

    private static void reportsCategorized429WithoutToolCalls() {
        var planner = new ModelInvestigationPlanner((system, input) -> {
            throw LlmEvidenceAssistant.apiError(429,
                "{\"error\":{\"code\":\"credit_balance_exhausted\","
                + "\"message\":\"never include private server text\"}}");
        });
        Run run = FeatureInvestigationAgent.run("Feature", planner,
            (decision, state) -> { throw new AssertionError("No tool should execute"); },
            new Limits(4, 10, 2));
        check(run.stop() == Stop.PLANNER_ERROR, "Quota 429 must stop, not fall back");
        check(run.state().unknowns().stream().anyMatch(u ->
            u.contains("HTTP 429 [credit_balance_exhausted]")),
            "Safe quota failure category must reach the CLI report");
        check(run.state().unknowns().stream().noneMatch(u -> u.contains("private server text")),
            "Raw API message must not appear in the report");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
