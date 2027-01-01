package com.paymentlens.demo;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Offline regression: library calls must not flood Agent, UI or CI with graph dumps. */
public final class DependencyGraphBuilderOutputTest {
    private DependencyGraphBuilderOutputTest() {}

    public static void main(String[] args) {
        Path source = Path.of("evaluation/fixtures/refunds");
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        DependencyGraphBuilder.GraphAnalysis graph;
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            graph = new DependencyGraphBuilder().analyze(source);
        } finally {
            System.setOut(original);
        }
        check(graph.invocations().size() > 0, "Library analysis lost resolved data");
        check(captured.size() == 0, "Library analysis unexpectedly wrote graph diagnostics to stdout");

        captured.reset();
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            DependencyGraphBuilder.main(new String[] {source.toString()});
        } finally {
            System.setOut(original);
        }
        String verbose = captured.toString(StandardCharsets.UTF_8);
        check(verbose.contains("Repository root:")
                && verbose.contains("Resolved method calls:")
                && verbose.contains("Class "),
            "Explicit dependency CLI must preserve its verbose diagnostics");
        System.out.println("PASS quiet library graph analysis and explicit verbose CLI");
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
