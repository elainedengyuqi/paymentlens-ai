package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.tree.ThrowTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Extracts syntactic if-guards from methods on exact-symbol input-flow paths.
 * Guards and explicit branch exits are CODE facts, not proof of feature routing,
 * mandatory inputs, missing data, runtime outcomes or business defects.
 */
public final class FeatureGuardEvidence {
    private static final int MAX_FILES = 2000;

    public enum BranchEffect { RETURN_VALUE, RETURN_VOID, THROW, OTHER }

    public record Guard(String file, long line, String method, String condition,
                        List<String> referencedParameters, BranchEffect thenBranchEffect,
                        String expression) {
        public Guard { referencedParameters = List.copyOf(referencedParameters); }
    }
    public record Review(List<Guard> guards, int connectedMethods, int filesAnalyzed,
                         boolean hasCompilerErrors) {
        public Review { guards = List.copyOf(guards); }
    }

    private FeatureGuardEvidence() {}

    public static Review inspect(Path sourceRoot, FeatureFlowContext.Context context) {
        if (sourceRoot == null || context == null)
            throw new IllegalArgumentException("Source root and flow context required");
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new IllegalArgumentException("Not a source directory");
        Set<String> relevant = new LinkedHashSet<>();
        for (var path : context.paths()) for (FlowFact hop : path.hops()) {
            if (hop.enclosingClass() != null && hop.enclosingMethod() != null)
                relevant.add(hop.enclosingClass() + "#" + hop.enclosingMethod());
        }
        if (relevant.isEmpty()) return new Review(List.of(), 0, 0, false);

        List<Path> sources = new ArrayList<>();
        try (var walked = Files.walk(root)) {
            walked.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                .forEach(sources::add);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot enumerate source files", error);
        }
        sources.sort(Comparator.comparing(Path::toString));
        if (sources.size() > MAX_FILES)
            throw new IllegalArgumentException("Source tree exceeds guard analysis limit");

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("JDK compiler required");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        List<Guard> guards = new ArrayList<>();
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var files = manager.getJavaFileObjectsFromPaths(sources);
            List<String> options = new ArrayList<>(List.of("-proc:none", "-encoding", "UTF-8"));
            Path classpath = root.getParent() == null ? null : root.getParent().resolve("out");
            if (classpath != null && Files.isDirectory(classpath)) {
                options.add("-classpath");
                options.add(classpath.toAbsolutePath().normalize().toString());
            }
            JavacTask task = (JavacTask) compiler.getTask(
                null, manager, diagnostics, options, null, files);
            Trees trees = Trees.instance(task);
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            GuardScanner scanner = new GuardScanner(root, relevant, trees, guards);
            for (CompilationUnitTree unit : units) scanner.scan(unit, null);
        } catch (IOException error) {
            throw new IllegalStateException("Cannot inspect guards", error);
        }
        boolean errors = diagnostics.getDiagnostics().stream()
            .anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR);
        guards.sort(Comparator.comparing(Guard::file)
            .thenComparingLong(Guard::line).thenComparing(Guard::condition));
        return new Review(guards, relevant.size(), sources.size(), errors);
    }

    private static final class GuardScanner extends TreePathScanner<Void, Void> {
        private final Path root;
        private final Set<String> relevant;
        private final Trees trees;
        private final List<Guard> output;
        private ExecutableElement active;

        GuardScanner(Path root, Set<String> relevant, Trees trees, List<Guard> output) {
            this.root = root;
            this.relevant = relevant;
            this.trees = trees;
            this.output = output;
        }

        @Override public Void visitMethod(MethodTree node, Void unused) {
            Element element = trees.getElement(getCurrentPath());
            ExecutableElement previous = active;
            active = element instanceof ExecutableElement method && relevant.contains(methodKey(method))
                ? method : null;
            try {
                return super.visitMethod(node, unused);
            } finally {
                active = previous;
            }
        }

        @Override public Void visitLambdaExpression(LambdaExpressionTree node, Void unused) {
            // Nested lambda execution is not a direct method-body guard.
            return null;
        }

        @Override public Void visitIf(IfTree node, Void unused) {
            if (active != null) {
                CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
                long offset = trees.getSourcePositions().getStartPosition(unit, node);
                long line = offset < 0 ? -1 : unit.getLineMap().getLineNumber(offset);
                String file = "(unaddressable)";
                try {
                    Path full = Path.of(unit.getSourceFile().toUri()).toAbsolutePath().normalize();
                    if (full.startsWith(root)) file = root.relativize(full).toString().replace('\\','/');
                } catch (IllegalArgumentException | SecurityException ignored) {
                    // An unknown file is not reported as a verified file path.
                }
                ExecutableElement current = active;
                Set<String> parameters = new LinkedHashSet<>();
                var refs = new TreePathScanner<Void, Void>() {
                    @Override public Void visitIdentifier(IdentifierTree id, Void unused) {
                        Element symbol = trees.getElement(getCurrentPath());
                        if (symbol instanceof VariableElement variable
                            && variable.getKind() == ElementKind.PARAMETER
                            && current.equals(variable.getEnclosingElement())) {
                            parameters.add(variable.getSimpleName().toString());
                        }
                        return super.visitIdentifier(id, unused);
                    }
                };
                refs.scan(new TreePath(getCurrentPath(), node.getCondition()), null);
                StatementTree last = node.getThenStatement();
                if (last instanceof BlockTree block && !block.getStatements().isEmpty())
                    last = block.getStatements().get(block.getStatements().size() - 1);
                BranchEffect effect = BranchEffect.OTHER;
                String expression = "";
                if (last instanceof ReturnTree ret) {
                    effect = ret.getExpression() == null
                        ? BranchEffect.RETURN_VOID : BranchEffect.RETURN_VALUE;
                    expression = ret.getExpression() == null ? "" : ret.getExpression().toString();
                } else if (last instanceof ThrowTree thrown) {
                    effect = BranchEffect.THROW;
                    expression = thrown.getExpression().toString();
                }
                output.add(new Guard(file, line, methodKey(current),
                    node.getCondition().toString(), List.copyOf(parameters), effect, expression));
            }
            return super.visitIf(node, unused);
        }

        private static String methodKey(ExecutableElement method) {
            if (!(method.getEnclosingElement() instanceof TypeElement owner)) return "";
            StringBuilder label = new StringBuilder(owner.getQualifiedName().toString())
                .append('#').append(method.getSimpleName()).append('(');
            for (int i = 0; i < method.getParameters().size(); i++) {
                if (i > 0) label.append(", ");
                label.append(method.getParameters().get(i).asType());
            }
            return label.append(')').toString();
        }
    }

    public static String toMarkdown(Review review) {
        StringBuilder result = new StringBuilder("# Conditional guard evidence (exploratory)\n\n")
            .append("**Boundary:** AST if-guards in methods on exact-symbol input-flow paths. ")
            .append("This does not prove market-specific execution, missing inputs or a defect.\n\n")
            .append("Connected methods: ").append(review.connectedMethods())
            .append(" | Source files scanned: ").append(review.filesAnalyzed())
            .append(" | Guard sites: ").append(review.guards().size())
            .append(" | Compiler errors: ").append(review.hasCompilerErrors()).append("\n\n");
        for (Guard guard : review.guards()) {
            result.append("- `").append(guard.file()).append(':').append(guard.line())
                .append("` in `").append(guard.method()).append("`\n")
                .append("  - IF: `").append(guard.condition().replace('`', '\''))
                .append("`\n")
                .append("  - Referenced method parameters: ")
                .append(guard.referencedParameters().isEmpty()
                    ? "(none directly)" : String.join(", ", guard.referencedParameters()))
                .append("\n  - Then-branch final statement: ").append(guard.thenBranchEffect());
            if (!guard.expression().isBlank())
                result.append(" `").append(guard.expression()).append("`");
            result.append('\n');
        }
        if (review.guards().isEmpty())
            result.append("No direct method-body if-guards observed in this limited scope.\n");
        result.append("\n## Feature applicability and missing evidence\n\n")
            .append("- **UNVERIFIED:** A relevant code guard does not establish that the ")
            .append("target market/payment type routes to it at runtime.\n")
            .append("- The recorded branch effect is syntactic; business consequences ")
            .append("and downstream propagation still require verification.\n")
            .append("- Missing upstream provenance, runtime metadata/configuration, ")
            .append("and inaccessible repositories remain UNKNOWN, not missing or broken.\n");
        return result.toString();
    }
}
