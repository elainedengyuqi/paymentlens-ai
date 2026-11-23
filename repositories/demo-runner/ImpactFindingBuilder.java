package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.EvidenceChainBuilder.ChainTrace;
import com.paymentlens.demo.EvidenceChainBuilder.EvidenceChain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Converts completed, evidence-backed downstream paths into a BA-facing finding.
 *
 * The supplied business context is explicitly a hypothesis, NOT a conclusion
 * derived from code. In particular, downstream path status is never presented
 * as proof that the original request field was the source of the value.
 */
public final class ImpactFindingBuilder {

    public enum SourceProvenance {
        NOT_ESTABLISHED,
        PARTIAL_UPSTREAM,
        UNRESOLVED_UPSTREAM
    }

    /** Analyst-authored interpretation; the analyzer cannot verify these claims. */
    public record BusinessContext(
        String title,
        String affectedComponent,
        String riskHypothesis,
        List<String> openQuestions
    ) {
        public BusinessContext {
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(affectedComponent, "affectedComponent");
            Objects.requireNonNull(riskHypothesis, "riskHypothesis");
            openQuestions = List.copyOf(Objects.requireNonNull(openQuestions, "openQuestions"));
        }
    }

    public record ImpactFinding(
        BusinessContext context,
        String start,
        String target,
        FlowStatus downstreamPathStatus,
        SourceProvenance sourceProvenance,
        List<FlowFact> pathEvidence,
        List<FlowFact> incomingEvidence
    ) {
        public ImpactFinding {
            Objects.requireNonNull(context, "context");
            Objects.requireNonNull(start, "start");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(downstreamPathStatus, "downstreamPathStatus");
            Objects.requireNonNull(sourceProvenance, "sourceProvenance");
            pathEvidence = List.copyOf(Objects.requireNonNull(pathEvidence, "pathEvidence"));
            incomingEvidence = List.copyOf(Objects.requireNonNull(incomingEvidence, "incomingEvidence"));
        }
    }

    private ImpactFindingBuilder() {
    }

    /**
     * One finding per completed chain. Failed/cyclic paths are not findings.
     * Exact incoming labels provide context at the boundary, but do not establish
     * full upstream provenance. No getter/receiver relationships are inferred.
     */
    public static List<ImpactFinding> fromTrace(
        ChainTrace trace,
        List<FlowFact> allFacts,
        BusinessContext context
    ) {
        Objects.requireNonNull(trace, "trace");
        Objects.requireNonNull(context, "context");
        List<FlowFact> facts = allFacts == null ? List.of() : allFacts;
        List<ImpactFinding> result = new ArrayList<>();
        for (EvidenceChain chain : trace.chains()) {
            List<FlowFact> incoming = new ArrayList<>();
            for (FlowFact fact : facts) {
                if (fact != null && chain.start().equals(fact.destination())) {
                    incoming.add(fact);
                }
            }
            result.add(new ImpactFinding(
                context,
                chain.start(),
                chain.target(),
                chain.status(),
                sourceProvenance(incoming),
                chain.hops(),
                incoming
            ));
        }
        return List.copyOf(result);
    }

    private static SourceProvenance sourceProvenance(List<FlowFact> incoming) {
        for (FlowFact fact : incoming) {
            if (fact.status() == FlowStatus.UNRESOLVED) {
                return SourceProvenance.UNRESOLVED_UPSTREAM;
            }
        }
        for (FlowFact fact : incoming) {
            if (fact.status() == FlowStatus.PARTIAL) {
                return SourceProvenance.PARTIAL_UPSTREAM;
            }
        }
        // Even confirmed incoming hops alone cannot prove the original source.
        return SourceProvenance.NOT_ESTABLISHED;
    }

    public static String toMarkdown(ImpactFinding finding) {
        Objects.requireNonNull(finding, "finding");
        StringBuilder text = new StringBuilder();
        text.append("## ").append(finding.context().title()).append("\n\n");
        text.append("**Affected component (analyst context):** ")
            .append(finding.context().affectedComponent()).append("\n\n");
        text.append("**Confirmed scope:** Downstream path from the named start to the named target only.\n");
        text.append("**Downstream path status:** ").append(finding.downstreamPathStatus()).append("\n");
        text.append("**Original source provenance:** NOT ESTABLISHED");
        text.append(" (incoming evidence: ").append(finding.sourceProvenance()).append(")\n\n");
        text.append("**Start:** \`").append(finding.start()).append("\`\n");
        text.append("**Target:** \`").append(finding.target()).append("\`\n\n");

        text.append("### Code evidence (downstream path)\n");
        for (int i = 0; i < finding.pathEvidence().size(); i++) {
            FlowFact hop = finding.pathEvidence().get(i);
            text.append(i + 1).append(". ").append(hop.status()).append(" ")
                .append(hop.kind()).append(" at \`").append(hop.sourceFile())
                .append(":").append(hop.line()).append("\`\n")
                .append("   - \`").append(hop.origin()).append("\` → \`")
                .append(hop.destination()).append("\`\n");
        }
        text.append("\n### Incoming evidence at the start boundary\n");
        if (finding.incomingEvidence().isEmpty()) {
            text.append("No incoming FlowFact was recorded; this is not proof of an original source.\n");
        } else {
            for (FlowFact fact : finding.incomingEvidence()) {
                text.append("- ").append(fact.status()).append(" ")
                    .append(fact.kind()).append(" at \`").append(fact.sourceFile())
                    .append(":").append(fact.line()).append("\`: \`")
                    .append(fact.origin()).append("\` → \`")
                    .append(fact.destination()).append("\`\n");
            }
        }
        text.append("\n### Potential impact — analyst hypothesis (not code-confirmed)\n");
        text.append(finding.context().riskHypothesis()).append("\n\n");
        text.append("### Open questions — human confirmation required\n");
        for (String question : finding.context().openQuestions()) {
            text.append("- ").append(question).append("\n");
        }
        return text.toString();
    }
}
