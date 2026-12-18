package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.paymentlens.demo.FeatureReadinessTriage.Status;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Conservative source-only configuration evidence:
 *  - starts from Map.get argument-bindings in route-selected dataflow;
 *  - resolves the receiver FIELD with javac, never by field name alone;
 *  - records only literal-string Map.put keys for that exact field.
 *
 * These are OBSERVED SOURCE WRITES, never an inventory of runtime/remote
 * configuration. Empty or unmatched snapshots do not prove missing records.
 */
public final class PrerequisiteConfigurationEvidence {
    private static final int MAX_FILES = 2000;
    private static final int MAX_EXAMPLES = 30;

    public record LiteralWrite(String mapField, String key, String value,
                               String file, long line) {}
    public record Lookup(String mapField, String file, long line,
                         List<LiteralWrite> observedWrites) {
        public Lookup { observedWrites = List.copyOf(observedWrites); }
    }
    public record Review(List<Lookup> lookups, int sourceFiles,
                         boolean compilerErrors, boolean writesTruncated) {
        public Review { lookups = List.copyOf(lookups); }
    }

    private PrerequisiteConfigurationEvidence() {}

    public static Review inspect(Path sourceRoot, FeatureReadinessTriage.Review triage) {
        if (sourceRoot == null || triage == null)
            throw new IllegalArgumentException("Source root and triage required");

        Set<String> selectedSites = new HashSet<>();
        for (var finding : triage.findings()) {
            if (finding.status() != Status.REVIEW_DECLARED_ROUTE) continue;
            for (var path : finding.inputPaths()) {
                for (FlowFact hop : path.hops()) {
                    if (hop.destination() != null
                        && hop.destination().startsWith("parameter java.util.Map#get(")
                        && hop.sourceFile() != null && hop.line() != null) {
                        selectedSites.add(hop.sourceFile() + ":" + hop.line());
                    }
                }
            }
        }
        if (selectedSites.isEmpty()) return new Review(List.of(), 0, false, false);

        Path root;
        try {
            root = sourceRoot.toRealPath();
        } catch (IOException error) {
            throw new IllegalArgumentException("Unavailable source directory", error);
        }
        List<Path> sources = new ArrayList<>();
        try (var walked = Files.walk(root)) {
            walked.filter(p -> p.toString().endsWith(".java") && Files.isRegularFile(p))
                .forEach(p -> {
                    try {
                        if (p.toRealPath().startsWith(root)) sources.add(p);
                    } catch (IOException ignored) {
                        // Ignore untrusted/missing symlinks, not evidence.
                    }
                });
        } catch (IOException error) {
            throw new IllegalStateException("Cannot enumerate sources", error);
        }
        sources.sort(Comparator.comparing(Path::toString));
        if (sources.size() > MAX_FILES) throw new IllegalArgumentException("Too many sources");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("JDK compiler required");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        Scanner scanner;
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            List<String> options = new ArrayList<>(List.of("-proc:none", "-encoding", "UTF-8"));
            Path classpath = root.getParent() == null ? null : root.getParent().resolve("out");
            if (classpath != null && Files.isDirectory(classpath)) {
                options.add("-classpath");
                options.add(classpath.toString());
            }
            JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics, options,
                null, manager.getJavaFileObjectsFromPaths(sources));
            Trees trees = Trees.instance(task);
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            scanner = new Scanner(root, trees, selectedSites);
            for (CompilationUnitTree unit : units) scanner.scan(unit, null);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot inspect configuration AST", error);
        }

        Map<String, List<LiteralWrite>> writes = new HashMap<>();
        for (LiteralWrite write : scanner.writes) {
            writes.computeIfAbsent(write.mapField(), unused -> new ArrayList<>()).add(write);
        }
        List<Lookup> lookups = new ArrayList<>();
        boolean truncated = false;
        for (var lookup : scanner.reads) {
            List<LiteralWrite> matching = new ArrayList<>(
                writes.getOrDefault(lookup.mapField(), List.of()));
            matching.sort(Comparator.comparing(LiteralWrite::file)
                .thenComparingLong(LiteralWrite::line));
            if (matching.size() > MAX_EXAMPLES) {
                truncated = true;
                matching = new ArrayList<>(matching.subList(0, MAX_EXAMPLES));
            }
            lookups.add(new Lookup(lookup.mapField(), lookup.file(),
                lookup.line(), matching));
        }
        lookups.sort(Comparator.comparing(Lookup::file).thenComparingLong(Lookup::line));
        return new Review(lookups, sources.size(),
            diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR),
            truncated);
    }

    private static final class Scanner extends TreePathScanner<Void, Void> {
        final Path root;
        final Trees trees;
        final Set<String> selectedSites;
        final List<Lookup> reads = new ArrayList<>();
        final List<LiteralWrite> writes = new ArrayList<>();

        Scanner(Path root, Trees trees, Set<String> selectedSites) {
            this.root = root;
            this.trees = trees;
            this.selectedSites = selectedSites;
        }

        @Override public Void visitMethodInvocation(MethodInvocationTree node, Void ignored) {
            if (!(node.getMethodSelect() instanceof MemberSelectTree select))
                return super.visitMethodInvocation(node, ignored);
            TreePath receiverPath = new TreePath(getCurrentPath(), select.getExpression());
            Element target = trees.getElement(receiverPath);
            if (!(target instanceof VariableElement field)
                || field.getKind() != ElementKind.FIELD)
                return super.visitMethodInvocation(node, ignored);

            String fieldName = field.getEnclosingElement() + "#" + field.getSimpleName();
            CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
            long offset = trees.getSourcePositions().getStartPosition(unit, node);
            long line = offset < 0 ? -1 : unit.getLineMap().getLineNumber(offset);
            String file = "(unaddressable)";
            try {
                Path full = Path.of(unit.getSourceFile().toUri()).toRealPath();
                if (full.startsWith(root))
                    file = root.relativize(full).toString().replace('\\', '/');
            } catch (IOException | IllegalArgumentException | SecurityException ignoredPath) {
                // Do not invent evidence from inaccessible source.
            }

            if (select.getIdentifier().contentEquals("get")
                && node.getArguments().size() == 1
                && selectedSites.contains(file + ":" + line)
                && node.getArguments().get(0) != null) {
                reads.add(new Lookup(fieldName, file, line, List.of()));
            }
            if (select.getIdentifier().contentEquals("put")
                && node.getArguments().size() >= 2
                && node.getArguments().get(0) instanceof LiteralTree literal
                && literal.getValue() instanceof String key) {
                String value = node.getArguments().get(1).toString();
                writes.add(new LiteralWrite(fieldName, key, value, file, line));
            }
            return super.visitMethodInvocation(node, ignored);
        }
    }

    public static String toMarkdown(Review review) {
        StringBuilder out = new StringBuilder("# Configuration evidence — source snapshot\n\n")
            .append("**Scope:** source-resolved Map fields used by route-selected lookup ")
            .append("dataflow, and literal-key Map.put writes to those exact fields. ")
            .append("This is **NOT** live, complete, or environment-specific configuration.\n\n")
            .append("Matching lookups: ").append(review.lookups().size())
            .append(" | Source files scanned: ").append(review.sourceFiles())
            .append(" | Compiler errors: ").append(review.compilerErrors())
            .append(" | Example writes truncated: ").append(review.writesTruncated())
            .append("\n\n");
        if (review.lookups().isEmpty())
            out.append("No supported source-backed Map lookup matched the selected ")
                .append("flow. Configuration coverage is UNKNOWN.\n\n");
        for (Lookup lookup : review.lookups()) {
            out.append("- Lookup at <<T>>").append(lookup.file()).append(':')
                .append(lookup.line()).append("<<T>> on field <<T>>")
                .append(lookup.mapField()).append("<<T>>\n");
            if (lookup.observedWrites().isEmpty())
                out.append("  - No literal source writes found. Runtime configuration is UNKNOWN.\n");
            for (LiteralWrite write : lookup.observedWrites()) {
                out.append("  - Observed source write: key <<T>>")
                    .append(write.key()).append("<<T>>, value expression <<T>>")
                    .append(write.value()).append("<<T>> at <<T>>")
                    .append(write.file()).append(':').append(write.line())
                    .append("<<T>>\n");
            }
        }
        out.append("\n## Verification still required\n\n")
            .append("- Literal source writes do NOT establish actual deployment contents, ")
            .append("complete key coverage, effective feature flags or external CMS state.\n")
            .append("- A lookup miss or missing source entry cannot be concluded without ")
            .append("runtime key values and configuration authority.\n")
            .append("- Values may be written dynamically, overwritten, or loaded externally; ")
            .append("missing evidence is UNKNOWN, not a confirmed defect.\n");
        return out.toString().replace("<<T>>", "\u0060");
    }
}
