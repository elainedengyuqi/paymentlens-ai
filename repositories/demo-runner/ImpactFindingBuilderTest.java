package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.EvidenceKind;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowStatus;
import com.paymentlens.demo.ImpactFindingBuilder.BusinessContext;
import com.paymentlens.demo.ImpactFindingBuilder.ImpactFinding;
import com.paymentlens.demo.ImpactFindingBuilder.SourceProvenance;

import java.util.ArrayList;
import java.util.List;

public final class ImpactFindingBuilderTest {
    private static final String START = "local Owner#process()#cityCode@19";
    private static final String MID = "parameter Core#process(java.lang.String)#1#cityCode";
    private static final String TARGET = "parameter java.util.Map#get(java.lang.Object)#0#arg0";
    private static final BusinessContext CONTEXT = new BusinessContext(
        "VN name validation dependency",
        "CMS lookup",
        "CityCode may be needed to evaluate the configuration.",
        List.of("Where should CityCode come from?", "What happens if the lookup is unavailable?")
    );

    private int passed;
    private int failed;

    public static void main(String[] args) {
        new ImpactFindingBuilderTest().runAll();
    }

    private void runAll() {
        run("confirmed downstream path keeps partial upstream separate", this::keepsScopesSeparate);
        run("path with a partial hop is partial", this::partialPath);
        run("unresolved incoming evidence is identified", this::unresolvedIncoming);
        run("unrelated incoming symbols do not join", this::ignoresUnrelatedIncoming);
        run("each completed branch produces its own finding", this::keepsSeparatePaths);
        run("unreached and cyclic paths produce no findings", this::noFindingWithoutReachedTarget);
        run("business context is defensively copied and labelled", this::contextAndReport);
        System.out.println("Summary: " + passed + " passed, " + failed + " failed");
        if (failed != 0) {
            System.exit(1);
        }
    }

    private void run(String label, Runnable test) {
        try {
            test.run();
            passed++;
            System.out.println("PASS " + label);
        } catch (Throwable failure) {
            failed++;
            System.out.println("FAIL " + label + ": " + failure);
        }
    }

    private void keepsScopesSeparate() {
        FlowFact incoming = local(FlowStatus.PARTIAL, "null", START);
        FlowFact first = binding(FlowStatus.CONFIRMED, START, MID);
        FlowFact second = binding(FlowStatus.CONFIRMED, MID, TARGET);
        ImpactFinding finding = onlyFinding(
            List.of(incoming, first, second), START, TARGET);
        check(finding.downstreamPathStatus() == FlowStatus.CONFIRMED, "downstream status");
        check(finding.sourceProvenance() == SourceProvenance.PARTIAL_UPSTREAM, "upstream status");
        check(finding.pathEvidence().equals(List.of(first, second)), "exact downstream path");
        check(finding.incomingEvidence().equals(List.of(incoming)), "incoming boundary");
        String report = ImpactFindingBuilder.toMarkdown(finding);
        check(report.contains("Original source provenance:** NOT ESTABLISHED"), "full provenance disclaimer");
        check(report.contains("Downstream path status:** CONFIRMED"), "correct downstream confidence");
        check(report.contains("PARTIAL_UPSTREAM"), "incoming partial status displayed");
    }

    private void partialPath() {
        FlowFact first = binding(FlowStatus.PARTIAL, START, MID);
        FlowFact second = binding(FlowStatus.CONFIRMED, MID, TARGET);
        ImpactFinding finding = onlyFinding(List.of(first, second), START, TARGET);
        check(finding.downstreamPathStatus() == FlowStatus.PARTIAL, "path was promoted");
        check(finding.sourceProvenance() == SourceProvenance.NOT_ESTABLISHED,
            "absence of incoming evidence does not imply confirmed original source");
    }

    private void unresolvedIncoming() {
        FlowFact incoming = binding(FlowStatus.UNRESOLVED, "unknown", START);
        FlowFact known = binding(FlowStatus.CONFIRMED, "other", START);
        FlowFact onward = binding(FlowStatus.CONFIRMED, START, TARGET);
        ImpactFinding finding = onlyFinding(List.of(incoming, known, onward), START, TARGET);
        check(finding.sourceProvenance() == SourceProvenance.UNRESOLVED_UPSTREAM, "unresolved incoming");
        check(finding.incomingEvidence().size() == 2, "incoming fact count");
    }

    private void ignoresUnrelatedIncoming() {
        FlowFact decoy = local(FlowStatus.PARTIAL, "null", "local Other#process()#cityCode@19");
        FlowFact onward = binding(FlowStatus.CONFIRMED, START, TARGET);
        ImpactFinding finding = onlyFinding(List.of(decoy, onward), START, TARGET);
        check(finding.incomingEvidence().isEmpty(), "matched unrelated local");
        check(finding.sourceProvenance() == SourceProvenance.NOT_ESTABLISHED, "unrelated partial affected origin");
    }

    private void keepsSeparatePaths() {
        String another = "parameter Core#other()#0#cityCode";
        List<FlowFact> facts = List.of(
            binding(FlowStatus.CONFIRMED, START, MID),
            binding(FlowStatus.CONFIRMED, MID, TARGET),
            binding(FlowStatus.PARTIAL, START, another),
            binding(FlowStatus.CONFIRMED, another, TARGET)
        );
        var trace = EvidenceChainBuilder.trace(facts, START, TARGET);
        List<ImpactFinding> findings = ImpactFindingBuilder.fromTrace(trace, facts, CONTEXT);
        check(findings.size() == 2, "lost a distinct chain");
        check(findings.get(0).downstreamPathStatus() == FlowStatus.CONFIRMED, "first path");
        check(findings.get(1).downstreamPathStatus() == FlowStatus.PARTIAL, "second path");
        check(findings.get(0).pathEvidence().size() == 2, "path evidence size");
    }

    private void noFindingWithoutReachedTarget() {
        FlowFact missing = binding(FlowStatus.CONFIRMED, START, MID);
        var trace = EvidenceChainBuilder.trace(List.of(missing), START, TARGET);
        check(ImpactFindingBuilder.fromTrace(trace, List.of(missing), CONTEXT).isEmpty(), "invented a completed chain");

        FlowFact back = binding(FlowStatus.CONFIRMED, MID, START);
        var cycle = EvidenceChainBuilder.trace(List.of(missing, back), START, TARGET);
        check(ImpactFindingBuilder.fromTrace(cycle, List.of(missing, back), CONTEXT).isEmpty(),
            "cycle was reported as complete");
    }

    private void contextAndReport() {
        List<String> questions = new ArrayList<>();
        questions.add("Who owns this lookup?");
        BusinessContext context = new BusinessContext("Title", "CMS", "Possible impact.", questions);
        questions.clear();
        FlowFact onward = binding(FlowStatus.CONFIRMED, START, TARGET);
        var trace = EvidenceChainBuilder.trace(List.of(onward), START, TARGET);
        ImpactFinding finding = ImpactFindingBuilder.fromTrace(trace, List.of(onward), context).get(0);
        check(context.openQuestions().size() == 1, "open questions were mutable");
        String report = ImpactFindingBuilder.toMarkdown(finding);
        check(report.contains("Potential impact — analyst hypothesis (not code-confirmed)"), "risk mislabelled");
        check(report.contains("Open questions — human confirmation required"), "questions mislabelled");
        check(report.contains("Who owns this lookup?"), "question lost");
        check(report.contains("Fixture.java:12"), "location missing");
    }

    private static ImpactFinding onlyFinding(List<FlowFact> facts, String start, String target) {
        var trace = EvidenceChainBuilder.trace(facts, start, target);
        List<ImpactFinding> findings = ImpactFindingBuilder.fromTrace(trace, facts, CONTEXT);
        check(findings.size() == 1, "expected 1 finding, found " + findings.size());
        return findings.get(0);
    }

    private static FlowFact binding(FlowStatus s, String from, String to) {
        return new FlowFact(s, EvidenceKind.ARGUMENT_BINDING, "Fixture.java", "12",
            "Owner", "process()", from, to, 0, "");
    }

    private static FlowFact local(FlowStatus s, String from, String to) {
        return new FlowFact(s, EvidenceKind.LOCAL_ORIGIN, "Fixture.java", "12",
            "Owner", "process()", from, to, null, "");
    }

    private static void check(boolean okay, String message) {
        if (!okay) {
            throw new AssertionError(message);
        }
    }
}
