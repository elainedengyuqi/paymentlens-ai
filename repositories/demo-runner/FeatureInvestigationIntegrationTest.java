package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.file.Path;
import java.util.*;

/** Source-level integration; no API key or real payment activity required. */
public final class FeatureInvestigationIntegrationTest {
    public static void main(String[] args) {
        String requirement = "Introduce beneficiary name validation for VN IBFT payments";
        check(!requirement.toLowerCase().contains("city"), "Hidden input leaked in requirement");
        Run vn = run(requirement, "VN", "IBFT");
        check(vn.stop() == Stop.FINISHED, "VN workflow should challenge candidates before finishing: " + vn.stop());
        List<Evidence> candidates = vn.state().evidence().values().stream().filter(Evidence::candidate).toList();
        check(candidates.stream().anyMatch(e -> e.statement().contains("cityCode")),
            "No source-derived hidden cityCode candidate found");
        check(vn.state().history().stream().anyMatch(h -> h.action() == Action.INVESTIGATE_INPUT),
            "No provenance investigation");
        check(vn.state().history().stream().anyMatch(h -> h.action() == Action.INSPECT_CONFIGURATION),
            "No configuration investigation");
        check(vn.state().history().stream().anyMatch(h -> h.action() == Action.SEEK_COUNTEREVIDENCE
            && h.outcome() == Outcome.INCONCLUSIVE),
            "Source-only counterevidence must be recorded as a completed inconclusive attempt");
        check(vn.state().unknowns().stream().noneMatch(u -> u.contains("Tool coverage unavailable")),
            "Completed source-only countercheck must not be mislabeled missing tool coverage");
        check(vn.state().unknowns().stream().anyMatch(u -> u.toLowerCase().contains("runtime")
            || u.toLowerCase().contains("deployment") || u.toLowerCase().contains("source-only")),
            "Runtime uncertainty disappeared");

        Run ph = run(requirement, "PH", "IBFT");
        check(ph.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Nonmatching route promoted VN prerequisite to PH");
        Run missing = run(requirement, null, null);
        check(missing.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Unverified route promoted prerequisite");
        check(!missing.state().unknowns().isEmpty(), "Unknown feature context treated as ready");

        testInvalidTarget();
        System.out.println("PASS feature-first real-tool integration, blind prerequisite, negative route and uncertainty");
    }

    private static Run run(String story, String market, String type) {
        var tools = new FeatureInvestigationTools(Path.of("repositories"), "test-revision",
            new FeatureRouteApplicability.FeatureContext(market,type));
        return FeatureInvestigationAgent.run(story, new FeatureInvestigationCli.BaselinePlanner(),
            tools, new Limits(40, 200, 3));
    }

    private static void testInvalidTarget() {
        var tools = new FeatureInvestigationTools(Path.of("repositories"), "test-revision",
            new FeatureRouteApplicability.FeatureContext("VN","IBFT"));
        Run run = FeatureInvestigationAgent.run("Some feature",
            state -> new Decision(Action.INVESTIGATE_INPUT, "E999", "Invalid"), tools,
            new Limits(3, 20, 2));
        check(run.stop() == Stop.INVALID_ACTION, "Invented ID accepted");
    }
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
