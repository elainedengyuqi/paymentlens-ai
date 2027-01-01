package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Explicit route-role mapping is opt-in, file-scoped, fail-closed and not hidden-input truth. */
public final class RouteSelectorRolesTest {
    private RouteSelectorRolesTest() {}

    public static void main(String[] args) throws Exception {
        Path root = Path.of("evaluation/fixtures/refunds");
        var roles = FeatureRouteApplicability.readSelectorRoles(root.resolve("route-selectors.tsv"));
        check("market".equals(roles.get("refund-orchestrator/RefundOrchestrator.java", "regionCode")),
            "Expected file-scoped region selector");
        check("paymentType".equals(roles.get("refund-orchestrator/RefundOrchestrator.java",
                "request.getActionType()")), "Expected action role");
        check(roles.get("refund-core/RefundReviewService.java", "regionCode") == null,
            "Route mappings must never leak across source files");
        check(roles.get("refund-orchestrator/RefundOrchestrator.java", "sellerSegment") == null,
            "Hidden answer must not occur in source role map");

        var positive = investigate(root, "US", "REFUND", roles);
        check(positive.stop() == Stop.FINISHED && positive.counterchecksOutstanding().isEmpty(),
            "Mapped positive scenario must reach complete bounded investigation");
        check(positive.state().evidence().values().stream().anyMatch(e ->
                e.candidate() && e.statement().contains("input=sellerSegment;")),
            "Generic mapped route must find the held-out hidden input");
        check(positive.state().evidence().values().stream().anyMatch(e ->
                e.statement().contains("source guard")),
            "Finding must remain source-guard grounded");

        var missing = investigate(root, "US", "REFUND",
            FeatureRouteApplicability.SelectorRoles.empty());
        check(missing.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "No mapping means unknown route, not guessed applicability");

        var offRoute = investigate(root, "CA", "REFUND", roles);
        check(offRoute.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Off-route candidates must be suppressed");
        var noSelector = investigate(root, null, null, roles);
        check(noSelector.state().evidence().values().stream().noneMatch(Evidence::candidate),
            "Missing route context must not be filled in from the requirement");

        Path invalid = Files.createTempFile("paymentlens-route-roles-", ".tsv");
        try {
            Files.writeString(invalid,
                "refund-orchestrator/RefundOrchestrator.java\tregionCode\tmarket\n"
                + "refund-orchestrator/RefundOrchestrator.java\tregionCode\tpaymentType\n",
                StandardCharsets.UTF_8);
            try {
                FeatureRouteApplicability.readSelectorRoles(invalid);
                throw new AssertionError("Duplicate conflicting role not rejected");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("Ambiguous"),
                    "Conflicting selector role must fail closed");
            }
            Files.writeString(invalid, "../outside.java\tregionCode\tmarket\n",
                StandardCharsets.UTF_8);
            try {
                FeatureRouteApplicability.readSelectorRoles(invalid);
                throw new AssertionError("Unsafe file path not rejected");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("Invalid"),
                    "Selector mapping paths cannot escape source root");
            }
        } finally {
            Files.deleteIfExists(invalid);
        }
        System.out.println("PASS explicitly mapped held-out refund route, negatives, and fail-closed roles");
    }

    private static Run investigate(Path root, String market, String type,
                                   FeatureRouteApplicability.SelectorRoles roles) {
        return FeatureInvestigationAgent.run(
            "Introduce manual review for US REFUND submissions",
            new FeatureInvestigationCli.BaselinePlanner(),
            new FeatureInvestigationTools(root, "offline",
                new FeatureRouteApplicability.FeatureContext(market, type, roles)),
            Limits.defaults());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
