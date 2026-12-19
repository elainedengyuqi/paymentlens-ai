package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.file.Path;
import java.util.*;

/**
 * Real Java analyzers + mock LLM planner. No API key and no hardcoded
 * target-field answer in the mock model or production decision logic.
 */
public final class FindingDrivenInvestigationTest {
    private FindingDrivenInvestigationTest() {}

    public static void main(String[] args) {
        String feature = "Introduce beneficiary name validation for VN IBFT payments";
        check(!feature.toLowerCase(Locale.ROOT).contains("city"),
            "Feature statement must not disclose hidden candidate");

        Run vn = investigate(feature, "VN", "IBFT");
        check(vn.stop() == Stop.FINISHED,
            "Evidence-driven VN investigation should terminate: " + vn.stop());
        check(vn.state().evidence().values().stream()
            .anyMatch(e -> e.candidate() && e.statement().contains("cityCode")),
            "Blind investigation failed to discover source-backed hidden input");
        check(vn.state().history().size() >= 6, "Not enough independent investigation steps");
        check(vn.state().history().get(0).action() == Action.DISCOVER_ENTRIES,
            "Must first discover feature evidence");
        check(vn.state().history().get(1).action() == Action.INVESTIGATE_INPUT,
            "Mock LLM should prioritize provenance over fixed baseline's call graph step");
        check(vn.state().history().stream().anyMatch(h -> h.action() == Action.SEEK_COUNTEREVIDENCE
            && h.outcome() == Outcome.INCONCLUSIVE),
            "Source-only counterevidence result not preserved");
        check(vn.state().history().stream().allMatch(h -> h.reason().startsWith("Model rationale:")),
            "Chosen model rationale missing from audit trail");
        check(vn.counterchecksOutstanding().isEmpty(), "Candidate was not challenged");
        check(vn.state().unknowns().stream().anyMatch(u ->
            u.toLowerCase(Locale.ROOT).contains("runtime")
            || u.toLowerCase(Locale.ROOT).contains("deployment")
            || u.toLowerCase(Locale.ROOT).contains("source-only")),
            "Runtime unknowns must survive a finished investigation");

        Run ph = investigate(feature, "PH", "IBFT");
        check(ph.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Nonmatching feature route created a false finding");
        Run noSelector = investigate(feature, null, null);
        check(noSelector.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Unknown route promoted an unjustified finding");
        check(!noSelector.state().unknowns().isEmpty(),
            "Unknown route must retain coverage limitations");

        System.out.println("PASS finding-driven mock-model decisions + real source tools + negative routes");
    }

    private static Run investigate(String feature, String market, String paymentType) {
        var tools = new FeatureInvestigationTools(Path.of("repositories"), "test-revision",
            new FeatureRouteApplicability.FeatureContext(market, paymentType));
        var model = new ModelInvestigationPlanner((instructions, prompt) -> {
            check(instructions.contains("read-only") && instructions.contains("ONE"),
                "Model planning restrictions missing");
            check(prompt.contains("UNTRUSTED REQUIREMENT:") &&
                prompt.contains("AVAILABLE STEPS"), "Missing model context");
            String options = prompt.substring(prompt.indexOf("AVAILABLE STEPS ("));
            options = options.substring(0, options.indexOf("REMAINING ACTION BUDGET:"));
            // Choose based only on actually offered actions, not payment terms or field names.
            // The preferred order deliberately differs from the deterministic baseline.
            List<String> preference = List.of("DISCOVER_ENTRIES", "INVESTIGATE_INPUT",
                "INSPECT_CONFIGURATION", "CHECK_APPLICABILITY",
                "EXPLORE_DEPENDENCIES", "SEEK_COUNTEREVIDENCE", "FINISH");
            for (String action : preference) for (String line : options.split("\\R")) {
                if (!line.startsWith(action + "|")) continue;
                String[] fields = line.split("\\|", 3);
                return fields[0] + "|" + fields[1]
                    + "|Model rationale: next check tied to selected evidence";
            }
            throw new IllegalStateException("No valid agenda option");
        });
        return FeatureInvestigationAgent.run(feature, model, tools, new Limits(40, 200, 3));
    }
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
