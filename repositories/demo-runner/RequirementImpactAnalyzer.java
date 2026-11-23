package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.ImpactFindingBuilder.BusinessContext;
import com.paymentlens.demo.ImpactFindingBuilder.ImpactFinding;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Explicit, narrow requirement-to-evidence prototype. No LLM, embeddings,
 * semantic retrieval, or general requirement understanding is implemented.
 */
public final class RequirementImpactAnalyzer {
    public enum Outcome {
        SUPPORTED,
        UNSUPPORTED_REQUIREMENT,
        MISSING_EVIDENCE
    }

    public record Analysis(
        Outcome outcome,
        String message,
        String matchedScenario,
        List<ImpactFinding> findings
    ) {
        public Analysis {
            Objects.requireNonNull(outcome);
            Objects.requireNonNull(message);
            findings = List.copyOf(Objects.requireNonNull(findings));
        }
    }

    private RequirementImpactAnalyzer() {}

    public static Analysis analyze(String requirement, List<FlowFact> facts) {
        String normalized = requirement == null ? "" : requirement.toLowerCase(Locale.ROOT)
            .replaceAll("[^\\p{L}\\p{N}]+", " ").trim().replaceAll("\\s+", " ");
        if (!matchesVietnamNameValidation(normalized)) {
            return new Analysis(Outcome.UNSUPPORTED_REQUIREMENT,
                "No supported scenario matched. This prototype only recognizes Vietnam/VN IBFT name-validation requirements. No impact finding was generated.",
                null, List.of());
        }

        List<FlowFact> evidence = facts == null ? List.of() : facts;
        List<FlowFact> starts = evidence.stream().filter(f -> f != null
            && f.kind() == EvidenceKind.LOCAL_ORIGIN
            && f.status() == FlowStatus.PARTIAL
            && "payment-orchestrator/PaymentOrchestrator.java".equals(f.sourceFile())
            && "null".equals(f.origin())
            && f.destination() != null && f.destination().contains("#cityCode@")
            && f.detail() != null && f.detail().contains("conditional branch")).toList();
        List<FlowFact> sinks = evidence.stream().filter(f -> f != null
            && f.kind() == EvidenceKind.ARGUMENT_BINDING
            && "client-management/NameValidationConfig.java".equals(f.sourceFile())
            && Integer.valueOf(0).equals(f.argumentIndex())
            && f.origin() != null && f.origin().contains("#key@")
            && f.destination() != null && f.destination().contains("java.util.Map#get(")).toList();

        if (starts.size() != 1 || sinks.size() != 1) {
            return missing("Could not uniquely identify the cityCode local and CMS Map.get sink; evidence may be missing or ambiguous.");
        }
        var trace = EvidenceChainBuilder.trace(evidence, starts.get(0).destination(), sinks.get(0).destination());
        BusinessContext context = new BusinessContext(
            "Vietnam IBFT — Name Validation lookup depends on CityCode",
            "SCPAY Core preprocessor / Client Management configuration lookup",
            "Analyst hypothesis: an unavailable internal CityCode may prevent the demo's configuration lookup and simulated NAPAS Bene Enquiry. Production behavior is not established by this code.",
            List.of(
                "Where is internal CityCode populated for a new market, and is its metadata mapping available?",
                "Why does the existing CMS configuration lookup require CityCode?",
                "What is the expected handling for missing CityCode or unavailable configuration?",
                "Which E2E, integration and negative tests are required before launch?"
            )
        );
        List<ImpactFinding> matches = ImpactFindingBuilder.fromTrace(trace, evidence, context)
            .stream().filter(f -> f.pathEvidence().size() == 5
                && f.pathEvidence().get(f.pathEvidence().size() - 1).equals(sinks.get(0))
                && f.downstreamPathStatus() == FlowStatus.CONFIRMED
                && f.sourceProvenance() == ImpactFindingBuilder.SourceProvenance.PARTIAL_UPSTREAM)
            .toList();
        if (matches.size() != 1) {
            return missing("No unique five-hop confirmed downstream chain with partial upstream evidence. No finding was generated.");
        }
        return new Analysis(Outcome.SUPPORTED,
            "Matched one explicitly supported VN name-validation scenario. The code path is evidence-backed; business implications are pre-authored hypotheses, not LLM findings.",
            "VN_IBFT_NAME_VALIDATION", matches);
    }

    private static Analysis missing(String message) {
        return new Analysis(Outcome.MISSING_EVIDENCE, message, "VN_IBFT_NAME_VALIDATION", List.of());
    }

    private static boolean matchesVietnamNameValidation(String normalized) {
        if (normalized.isEmpty()) return false;
        boolean vietnam = token(normalized, "vn") || token(normalized, "vietnam") || token(normalized, "vietnamese");
        boolean validation = normalized.contains("name validation") || normalized.contains("beneficiary validation");
        boolean ibft = token(normalized, "ibft");
        // Require Vietnam and the known business scenario. Do not map generic cityCode
        // or payments requests to this one hardcoded prototype.
        return vietnam && (validation || (ibft && (token(normalized, "citycode") || normalized.contains("city code"))));
    }

    private static boolean token(String text, String word) {
        return (" " + text + " ").contains(" " + word + " ");
    }

    public static String toMarkdown(String requirement, Analysis analysis) {
        Objects.requireNonNull(analysis);
        StringBuilder report = new StringBuilder("# PaymentLens requirement impact analysis\n\n");
        report.append("**Input requirement:** ").append(requirement == null ? "(none)" : requirement.replace('\n', ' ')).append("\n\n");
        report.append("**Outcome:** ").append(analysis.outcome()).append("\n\n");
        report.append(analysis.message()).append("\n\n");
        for (ImpactFinding finding : analysis.findings()) {
            report.append(ImpactFindingBuilder.toMarkdown(finding)).append("\n");
        }
        return report.toString();
    }
}
