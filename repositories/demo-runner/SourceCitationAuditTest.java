package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.file.Path;
import java.util.List;

/** Does not execute source code or infer business correctness. */
public final class SourceCitationAuditTest {
    private SourceCitationAuditTest() {}

    public static void main(String[] args) {
        var root = Path.of("repositories");
        var valid = new Evidence("E1", Level.CONDITIONAL, "Source guard", "",
            "payment-orchestrator/PaymentOrchestrator.java", 20, "", true);
        var invalidLine = new Evidence("E2", Level.CONDITIONAL, "Impossible line", "",
            "payment-orchestrator/PaymentOrchestrator.java", 90000, "", false);
        var pathEscape = new Evidence("E3", Level.CONDITIONAL, "Path traversal", "",
            "../outside.java", 1, "", false);
        var missing = new Evidence("E4", Level.CONDITIONAL, "Unknown upstream", "",
            "", -1, "", false);
        var counts = SourceCitationAudit.check(root,
            List.of(valid, invalidLine, pathEscape, missing));
        check(counts.addressable() == 1 && counts.invalid() == 2
            && counts.missing() == 1 && counts.total() == 4,
            "Local path checks must distinguish valid, invalid and unanchored claims");

        Run run = FeatureInvestigationAgent.run(
            "Introduce beneficiary name validation for VN IBFT payments",
            new FeatureInvestigationCli.BaselinePlanner(),
            new FeatureInvestigationTools(root, "unit-test",
                new FeatureRouteApplicability.FeatureContext("VN", "IBFT")),
            Limits.defaults());
        var actual = SourceCitationAudit.check(root, run);
        check(actual.total() == run.state().evidence().size(),
            "Every ledger fact must be accounted for, without hiding missing locations");
        check(actual.addressable() > 0, "Real source facts should have anchored locations");
        check(actual.invalid() == 0,
            "Real VN source evidence must not contain fabricated or out-of-range Java locations");
        check(run.stop() == Stop.FINISHED,
            "Citation location checks do not alter Agent stop state");
        System.out.println("PASS source citation locations, traversal rejection, missing/invalid distinction");
    }

    private static void check(boolean value, String msg) {
        if (!value) throw new AssertionError(msg);
    }
}
