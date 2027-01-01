package com.paymentlens.demo;

import com.paymentlens.demo.FeatureInvestigationAgent.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Deterministic, evidence-first JSON contract for the future Agent UX.
 *
 * This layer explains existing evidence; it does not call the model, infer
 * runtime defects, invent findings, or change candidate classification.
 * Evidence is grouped using the Agent's recorded append-only action history,
 * rather than asking an LLM to reconstruct citation ownership.
 */
public final class InvestigationReportV2 {
    private InvestigationReportV2() {}
    public static final String SCHEMA = "paymentlens.investigation.v2";

    public static String toJson(Run run, FeatureRouteApplicability.FeatureContext context,
                                String revision, String mode) {
        Objects.requireNonNull(run);
        var snapshot = run.state();
        List<Evidence> ledger = List.copyOf(snapshot.evidence().values());
        Map<String, List<Evidence>> grouped = new LinkedHashMap<>();
        for (Evidence e : ledger) if (e.candidate()) grouped.put(e.id(), new ArrayList<>());

        int cursor = 0;
        for (ActionRecord action : snapshot.history()) {
            int end = Math.min(ledger.size(), cursor + Math.max(0, action.added()));
            if (grouped.containsKey(action.evidenceId()))
                grouped.get(action.evidenceId()).addAll(ledger.subList(cursor, end));
            cursor = end;
        }
        List<Map<String,Object>> findings = new ArrayList<>();
        int nullReviewCount = 0;
        int watchCount = 0;
        for (Evidence anchor : ledger) {
            if (!anchor.candidate()) continue;
            String name = candidateName(anchor.statement());
            var proofs = grouped.getOrDefault(anchor.id(), List.of());
            boolean possibleNull = proofs.stream().anyMatch(e ->
                e.statement().startsWith("Possible upstream branch: POSSIBLE_NULL_ALTERNATIVE"));
            boolean configSeen = proofs.stream().anyMatch(e ->
                e.statement().startsWith("Selected Map lookup on exact field "));
            boolean flowSeen = proofs.stream().anyMatch(e ->
                e.statement().startsWith("Exact-symbol "));
            int verifiedCodeFacts = (int) proofs.stream().filter(e ->
                e.level() == Level.VERIFIED_CODE_FACT).count();
            boolean checked = snapshot.history().stream().anyMatch(h ->
                h.action() == Action.SEEK_COUNTEREVIDENCE
                    && h.evidenceId().equals(anchor.id())
                    && h.outcome() != Outcome.UNKNOWN);
            String challenge = snapshot.history().stream().filter(h ->
                h.action() == Action.SEEK_COUNTEREVIDENCE
                    && h.evidenceId().equals(anchor.id()))
                .map(h -> h.outcome().name()).findFirst().orElse("NOT_RUN");

            // Only elevate a source-null hypothesis when an exact-symbol path
            // and countercheck were also investigated in a complete run.
            // A partial LLM/tool failure cannot look like a finished priority assessment.
            boolean firstVerify = possibleNull && flowSeen && checked && run.stop() == Stop.FINISHED;
            if (firstVerify) nullReviewCount++;
            else watchCount++;
            List<Object> sources = new ArrayList<>();
            sources.add(evidenceMap(anchor));
            for (Evidence proof : proofs) sources.add(evidenceMap(proof));
            List<String> nextChecks = new ArrayList<>();
            if (possibleNull)
                nextChecks.add("Confirm whether the upstream API contract allows a missing or null " + name + " and what behavior is required.");
            else nextChecks.add("Confirm the source and guaranteed population of " + name + " for the selected feature.");
            nextChecks.add("Verify relevant lookup keys and feature flags in the actual deployment environment.");
            nextChecks.add("Run applicable end-to-end tests for missing inputs, absent configuration and alternative configuration outcomes.");

            Map<String,Object> item = new LinkedHashMap<>();
            item.put("id", anchor.id());
            item.put("inputName", name);
            item.put("priority", firstVerify ? "REVIEW_INPUT_CONTRACT" : "REVIEW_CONTEXT");
            // Triage priority, NOT production severity or verified defect status.
            item.put("reviewTier", firstVerify ? "FIRST_VERIFY" : "WATCH");
            item.put("priorityReason", firstVerify
                ? "A source-backed upstream branch may supply null, while the selected flow has been investigated and counterchecked. Confirm the input contract before assuming the configuration lookup can execute as intended."
                : possibleNull
                    ? "A possible-null branch was observed, but connected investigation or counterchecks are incomplete. Do not assign urgency until evidence is complete."
                    : "Connected input in the selected source path, but this bounded investigation did not record a possible-null branch for this input. Keep as dependency context, not a separate defect.");
            item.put("title", firstVerify
                ? "Possible missing-input branch for " + name
                : "Source-level dependency on " + name);
            item.put("explanation", "This source guard and its connected flow identify a potential input prerequisite. "
                + (possibleNull ? "An upstream source branch may supply null. "
                    : "No explicit null source branch was found by these bounded checks. ")
                + "Neither establishes actual request values or production impact.");
            item.put("sourceAnchor", evidenceMap(anchor));
            item.put("hasPossibleNullBranch", possibleNull);
            item.put("flowEvidenceObserved", flowSeen);
            item.put("sourceConfigObserved", configSeen);
            item.put("verifiedCodeFactCount", verifiedCodeFacts);
            item.put("counterevidence", challenge);
            item.put("countercheckCompleted", checked);
            item.put("evidence", sources);
            item.put("nextChecks", nextChecks);
            findings.add(item);
        }
        findings.sort(Comparator.comparingInt((Map<String,Object> item) ->
            "FIRST_VERIFY".equals(item.get("reviewTier")) ? 0 : 1)
            .thenComparing(item -> (String) item.get("id")));

        long done = snapshot.history().stream()
            .filter(h -> h.action() == Action.SEEK_COUNTEREVIDENCE
                && h.outcome() != Outcome.UNKNOWN).count();
        long corrections = snapshot.history().stream()
            .filter(h -> h.reason().startsWith("MODEL_RETRY_ACCEPTED:")).count();
        long fallbacks = snapshot.history().stream()
            .filter(h -> h.reason().startsWith("PLANNER_FALLBACK:")).count();
        Map<String,Object> summary = new LinkedHashMap<>();
        summary.put("candidateCount", findings.size());
        summary.put("inputContractReviewCount", nullReviewCount);
        summary.put("firstVerifyCount", nullReviewCount);
        summary.put("watchCount", watchCount);
        summary.put("verifiedCodeFactCount", ledger.stream()
            .filter(e -> e.level() == Level.VERIFIED_CODE_FACT).count());
        summary.put("evidenceCount", ledger.size());
        summary.put("actionCount", snapshot.history().size());
        summary.put("counterchecksCompleted", done);
        summary.put("counterchecksOutstanding", run.counterchecksOutstanding().size());
        summary.put("correctedModelSelections", corrections);
        summary.put("plannerFallbacks", fallbacks);

        List<Object> history = new ArrayList<>();
        for (ActionRecord action : snapshot.history()) {
            history.add(Map.of("action", action.action().name(), "evidenceId", action.evidenceId(),
                "outcome", action.outcome().name(), "addedEvidence", action.added(),
                "reason", action.reason()));
        }
        List<Object> allEvidence = new ArrayList<>();
        for (Evidence e : ledger) allEvidence.add(evidenceMap(e));

        Map<String,Object> doc = new LinkedHashMap<>();
        doc.put("schema", SCHEMA);
        doc.put("requirement", snapshot.requirement());
        doc.put("featureContext", Map.of("market", context == null || context.market() == null ? "" : context.market(),
            "paymentType", context == null || context.paymentType() == null ? "" : context.paymentType()));
        doc.put("mode", mode == null ? "unknown" : mode);
        doc.put("sourceRevision", revision == null || revision.isBlank() ? "UNVERIFIED" : revision);
        doc.put("stop", run.stop().name());
        doc.put("readiness", "NOT_DETERMINED");
        doc.put("scopeNotice", "Source-only review order, NOT defect severity or production readiness. No confirmed runtime failures.");
        doc.put("summary", summary);
        doc.put("findings", findings);
        doc.put("questions", snapshot.questions());
        doc.put("unknowns", snapshot.unknowns());
        doc.put("audit", Map.of("history", history, "evidence", allEvidence,
            "ledgerAlignedWithHistory", cursor == ledger.size()));
        return encode(doc);
    }

    private static String candidateName(String statement) {
        String marker = "Potential prerequisite for selected source guard: input=";
        if (statement == null || !statement.startsWith(marker)) return "(unparsed source candidate)";
        int end = statement.indexOf(';', marker.length());
        if (end < 0) return "(unparsed source candidate)";
        String result = statement.substring(marker.length(), end).trim();
        return result.matches("[a-zA-Z][a-zA-Z0-9]{1,79}")
            ? result : "(unparsed source candidate)";
    }

    private static Map<String,Object> evidenceMap(Evidence evidence) {
        Map<String,Object> item = new LinkedHashMap<>();
        item.put("id", evidence.id() == null ? "" : evidence.id());
        item.put("level", evidence.level().name());
        item.put("statement", evidence.statement());
        item.put("file", evidence.file() == null ? "" : evidence.file());
        item.put("line", evidence.line());
        item.put("exactSymbol", evidence.exactSymbol() == null ? "" : evidence.exactSymbol());
        item.put("candidate", evidence.candidate());
        return item;
    }

    /** The entire output is generated from safe Java structures, never unescaped HTML. */
    private static String encode(Object value) {
        if (value == null) return "null";
        if (value instanceof String text) return SimpleJson.quote(text);
        if (value instanceof Number || value instanceof Boolean) return value.toString();
        if (value instanceof Map<?,?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (var entry : map.entrySet()) {
                if (!(entry.getKey() instanceof String key))
                    throw new IllegalArgumentException("JSON object keys must be strings");
                if (!first) out.append(',');
                first = false;
                out.append(SimpleJson.quote(key)).append(':').append(encode(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i=0; i<list.size(); i++) {
                if (i>0) out.append(',');
                out.append(encode(list.get(i)));
            }
            return out.append(']').toString();
        }
        throw new IllegalArgumentException("Unsupported report value");
    }
}
