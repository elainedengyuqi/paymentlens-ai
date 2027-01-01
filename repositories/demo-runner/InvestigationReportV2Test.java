package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Offline source report contract. No LLM, billing or browser needed. */
public final class InvestigationReportV2Test {
    private InvestigationReportV2Test() {}

    public static void main(String[] args) {
        var vn = investigate("VN", "IBFT");
        check(vn.stop() == Stop.FINISHED, "Expected complete bounded source investigation");
        Object raw = SimpleJson.parse(InvestigationReportV2.toJson(vn,
            new FeatureRouteApplicability.FeatureContext("VN", "IBFT"),
            "unit-test", "deterministic baseline"));
        Map<?,?> doc = object(raw);
        check(InvestigationReportV2.SCHEMA.equals(doc.get("schema")), "Versioned contract required");
        check("NOT_DETERMINED".equals(doc.get("readiness")),
            "No source-only path may certify runtime readiness");
        List<?> findings = (List<?>) doc.get("findings");
        check(findings.size() == 3, "Expected three source-backed VN candidate inputs");
        Map<?,?> first = object(findings.get(0));
        check("cityCode".equals(first.get("inputName")), "Nullable upstream branch should sort first");
        check("REVIEW_INPUT_CONTRACT".equals(first.get("priority")),
            "Priority must be grounded in an explicit possible-null source branch");
        check("FIRST_VERIFY".equals(first.get("reviewTier")),
            "Possible-null source branch must rank as first to verify");
        check(first.get("priorityReason").toString().contains("null"),
            "First-to-verify must display an explicit evidence-based reason");
        check(findings.stream().skip(1).allMatch(f ->
            "WATCH".equals(object(f).get("reviewTier"))),
            "Other ordinary route inputs must remain watch-list context");
        check(findings.stream().skip(1).allMatch(f ->
            object(f).get("priorityReason").toString().contains("not a separate defect")),
            "Routine source inputs must not be described as independent defects");
        check(Boolean.TRUE.equals(first.get("hasPossibleNullBranch")),
            "Potential null branch must stay a conditional signal");
        check("INCONCLUSIVE".equals(first.get("counterevidence")),
            "Source-only countercheck remains inconclusive");
        check(((List<?>) first.get("evidence")).stream().anyMatch(e ->
            object(e).get("statement").toString().contains("POSSIBLE_NULL_ALTERNATIVE")),
            "Priority must have a traceable source-only evidence record");
        Map<?,?> summary = object(doc.get("summary"));
        check(((Number) summary.get("candidateCount")).intValue() == 3,
            "Candidate count must match ledger");
        check(((Number) summary.get("firstVerifyCount")).intValue() == 1
            && ((Number) summary.get("watchCount")).intValue() == 2,
            "Top-level triage must reduce three candidates to one first-to-verify");
        check(((Number) summary.get("counterchecksOutstanding")).intValue() == 0,
            "Completed agent should have no outstanding source-only checks");
        Map<?,?> audit = object(doc.get("audit"));
        check(Boolean.TRUE.equals(audit.get("ledgerAlignedWithHistory")),
            "Action-added counts must reconcile to evidence ledger");

        var ph = investigate("PH", "IBFT");
        Map<?,?> negative = object(SimpleJson.parse(InvestigationReportV2.toJson(ph,
            new FeatureRouteApplicability.FeatureContext("PH","IBFT"),
            "test-revision", "baseline")));
        check(((List<?>)negative.get("findings")).isEmpty(),
            "Off-route cases must not display a finding");
        Map<?,?> negativeSummary = object(negative.get("summary"));
        check(((Number)negativeSummary.get("firstVerifyCount")).intValue() == 0
            && ((Number)negativeSummary.get("watchCount")).intValue() == 0,
            "Off-route report must not invent priorities");
        check("NOT_DETERMINED".equals(negative.get("readiness")),
            "Empty source findings cannot be promoted to ready");

        var hostile = new Snapshot("<script>alert('unsafe')</script>", Map.of(),
            List.of(), List.of("Missing source data"), List.of(), 0);
        Map<?,?> escaped = object(SimpleJson.parse(InvestigationReportV2.toJson(
            new Run(hostile, Stop.PLANNER_ERROR, List.of()), null, "", "baseline")));
        check(hostile.requirement().equals(escaped.get("requirement")),
            "Untrusted requirement must round-trip safely as JSON string data");
        check(((List<?>) escaped.get("findings")).isEmpty(),
            "Planner failure must not manufacture findings");
        check("PLANNER_ERROR".equals(escaped.get("stop")),
            "Stopping reason cannot be hidden");
        check(escaped.get("scopeNotice").toString().contains("NOT defect severity"),
            "Incomplete report must retain source-only caveat");

        // An interrupted investigation may have a null hint but must NOT
        // present it as a finished, cross-checked first-priority verdict.
        var partialLedger = new java.util.LinkedHashMap<String,Evidence>();
        partialLedger.put("E1", new Evidence("E1", Level.CONDITIONAL,
            "Potential prerequisite for selected source guard: input=optionalField; guard=isBlank(optionalField)",
            "unit-test", "mock/Example.java", 3, "parameter mock.Foo#0#optionalField", true));
        partialLedger.put("E2", new Evidence("E2", Level.CONDITIONAL,
            "Possible upstream branch: POSSIBLE_NULL_ALTERNATIVE; originating symbol=null; status=CONFIRMED",
            "unit-test", "mock/Example.java", 2, "null", false));
        partialLedger.put("E3", new Evidence("E3", Level.CONDITIONAL,
            "Exact-symbol LOCAL_ORIGIN link: null -> parameter mock.Foo#0#optionalField",
            "unit-test", "mock/Example.java", 2, "null", false));
        var partialHistory = List.of(
            new ActionRecord(Action.DISCOVER_ENTRIES, "", Outcome.FOUND, 1),
            new ActionRecord(Action.INVESTIGATE_INPUT, "E1", Outcome.FOUND, 1),
            new ActionRecord(Action.EXPLORE_DEPENDENCIES, "E1", Outcome.FOUND, 1));
        var partialState = new Snapshot("Optional input validation", partialLedger,
            List.of(), List.of("Investigation interrupted"), partialHistory, 0);
        var interrupted = object(SimpleJson.parse(InvestigationReportV2.toJson(
            new Run(partialState, Stop.PLANNER_ERROR, List.of("E1")),
            null, "", "test")));
        Map<?,?> downgraded = object(((List<?>) interrupted.get("findings")).get(0));
        check("WATCH".equals(downgraded.get("reviewTier")),
            "Unfinished source investigation must not promote null hint to first priority");
        check(downgraded.get("priorityReason").toString().contains("incomplete"),
            "Incomplete priority downgrade must be explained transparently");

        System.out.println("PASS structured report V2 source evidence, priority rationale, negatives and escaping");
    }

    private static Run investigate(String market, String type) {
        return FeatureInvestigationAgent.run(
            "Introduce beneficiary name validation for VN IBFT payments",
            new FeatureInvestigationCli.BaselinePlanner(),
            new FeatureInvestigationTools(Path.of("repositories"), "test-revision",
                new FeatureRouteApplicability.FeatureContext(market,type)),
            Limits.defaults());
    }

    private static Map<?,?> object(Object value) {
        if (!(value instanceof Map<?,?> result)) throw new AssertionError("Expected object");
        return result;
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
