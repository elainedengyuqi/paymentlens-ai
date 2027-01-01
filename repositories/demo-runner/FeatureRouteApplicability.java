package com.paymentlens.demo;

import com.paymentlens.demo.ArgumentFlowAnalyzer.FlowFact;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IfTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Set;

/**
 * Reviews simple positive route guards surrounding a call into a discovered
 * code-flow method. This deliberately supports ONLY conjunctions of constant
 * string equals checks on market/payment-type selectors.
 *
 * Source-guard matching is NOT proof of runtime feature entry, configuration
 * availability, or that some other route does not exist.
 */
public final class FeatureRouteApplicability {
    private static final int MAX_FILES = 2000;
    public enum Match {
        MATCHED_DECLARED_ROUTE,
        NOT_MATCHED_DECLARED_ROUTE,
        UNEVALUATED
    }
    /**
     * Explicit analyst-supplied roles for source guard expressions, scoped to the
     * EXACT relative file. Roles describe only selectors, not hidden prerequisites.
     * These mappings are assumptions, not proof of value provenance or dispatch.
     */
    public record SelectorRoles(Map<String, String> exactExpressions) {
        public SelectorRoles {
            exactExpressions = Collections.unmodifiableMap(new LinkedHashMap<>(exactExpressions));
        }
        public static SelectorRoles empty() { return new SelectorRoles(Map.of()); }
        String get(String file, String expression) {
            return exactExpressions.get(file + "\u001f" + expression);
        }
    }
    public record FeatureContext(String market, String paymentType, SelectorRoles roles) {
        public FeatureContext(String market, String paymentType) {
            this(market, paymentType, SelectorRoles.empty());
        }
        public FeatureContext {
            roles = roles == null ? SelectorRoles.empty() : roles;
        }
    }
    public record Criterion(String selector, String expression, String literal) {}
    public record RouteEvidence(String file, long line, String condition,
                                String targetMethod, List<Criterion> criteria,
                                Match match) {
        public RouteEvidence { criteria = List.copyOf(criteria); }
    }
    public record Review(List<RouteEvidence> routes, boolean compilerErrors, int scannedFiles) {
        public Review { routes = List.copyOf(routes); }
    }

    private FeatureRouteApplicability() {}

    /** Read small, explicitly authorized TSV: relative Java file TAB guard expression TAB market|paymentType.
     * No ground-truth labels or hidden-input names are allowed/needed here.
     */
    public static SelectorRoles readSelectorRoles(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file))
            throw new IllegalArgumentException("Selector roles file missing");
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.size() > 100) throw new IllegalArgumentException("Selector role limit exceeded");
        Map<String, String> roles = new LinkedHashMap<>();
        for (String row : lines) {
            if (row.isBlank() || row.startsWith("#")) continue;
            String[] fields = row.split("\t", -1);
            if (fields.length != 3) throw new IllegalArgumentException("Expected 3 selector mapping fields");
            String location = fields[0].trim().replace('\\', '/');
            String expression = fields[1].trim();
            String role = fields[2].trim();
            Path relative = Path.of(location).normalize();
            if (relative.isAbsolute() || relative.startsWith("..")
                || !relative.toString().replace('\\','/').equals(location)
                || !location.endsWith(".java")
                || !expression.matches("[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*\\(\\))?")
                || !(role.equals("market") || role.equals("paymentType")))
                throw new IllegalArgumentException("Invalid selector-role mapping");
            String key = location + "\u001f" + expression;
            if (roles.putIfAbsent(key, role) != null)
                throw new IllegalArgumentException("Ambiguous selector-role mapping");
        }
        return new SelectorRoles(roles);
    }

    public static Review inspect(Path sourceRoot, FeatureFlowContext.Context flow,
                                 FeatureContext context) {
        if (sourceRoot == null || flow == null)
            throw new IllegalArgumentException("Source root and flow context required");
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) throw new IllegalArgumentException("Not a source directory");
        Set<String> relevantMethods = new HashSet<>();
        for (var path : flow.paths()) for (FlowFact hop : path.hops()) {
            if (hop.enclosingClass() != null && hop.enclosingMethod() != null)
                relevantMethods.add(hop.enclosingClass() + "#" + hop.enclosingMethod());
        }
        if (relevantMethods.isEmpty()) return new Review(List.of(), false, 0);
        List<Path> sources = new ArrayList<>();
        try (var walked = Files.walk(root)) {
            walked.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                .forEach(sources::add);
        } catch (IOException error) {
            throw new IllegalStateException("Unable to enumerate source files", error);
        }
        sources.sort(Comparator.comparing(Path::toString));
        if (sources.size() > MAX_FILES) throw new IllegalArgumentException("Too many Java source files");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) throw new IllegalStateException("JDK required");
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        List<RouteEvidence> found = new ArrayList<>();
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(
                diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            List<String> options = new ArrayList<>(List.of("-proc:none", "-encoding", "UTF-8"));
            Path classpath = root.getParent() == null ? null : root.getParent().resolve("out");
            if (classpath != null && Files.isDirectory(classpath)) {
                options.add("-classpath");
                options.add(classpath.toAbsolutePath().normalize().toString());
            }
            JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics,
                options, null, manager.getJavaFileObjectsFromPaths(sources));
            Trees trees = Trees.instance(task);
            List<CompilationUnitTree> units = new ArrayList<>();
            task.parse().forEach(units::add);
            task.analyze();
            var scanner = new RouteScanner(root, relevantMethods, trees, context, found);
            for (CompilationUnitTree unit : units) scanner.scan(unit, null);
        } catch (IOException error) {
            throw new IllegalStateException("Unable to analyze source routes", error);
        }
        found.sort(Comparator.comparing(RouteEvidence::file)
            .thenComparingLong(RouteEvidence::line)
            .thenComparing(RouteEvidence::targetMethod));
        return new Review(found, diagnostics.getDiagnostics().stream()
            .anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR), sources.size());
    }

    private static final class RouteScanner extends TreePathScanner<Void, Void> {
        private final Path root;
        private final Set<String> methods;
        private final Trees trees;
        private final FeatureContext feature;
        private final List<RouteEvidence> output;

        private RouteScanner(Path root, Set<String> methods, Trees trees,
                             FeatureContext feature, List<RouteEvidence> output) {
            this.root = root;
            this.methods = methods;
            this.trees = trees;
            this.feature = feature;
            this.output = output;
        }

        @Override public Void visitIf(IfTree tree, Void unused) {
            String guardFile = fileOf(getCurrentPath().getCompilationUnit());
            List<Criterion> criteria = parseConjunction(tree.getCondition(), guardFile, feature);
            if (criteria != null && !criteria.isEmpty()) {
                var calls = new TreePathScanner<Void, Void>() {
                    @Override public Void visitMethodInvocation(MethodInvocationTree call, Void ignored) {
                        Element element = trees.getElement(getCurrentPath());
                        if (element instanceof ExecutableElement method) {
                            String target = methodKey(method);
                            if (methods.contains(target)) {
                                CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
                                // The AST evidence is the enclosing if, not the method call line.
                                long offset = trees.getSourcePositions()
                                    .getStartPosition(unit, tree);
                                long line = offset < 0 ? -1 :
                                    unit.getLineMap().getLineNumber(offset);
                                output.add(new RouteEvidence(guardFile, line,
                                    tree.getCondition().toString(), target,
                                    criteria, evaluate(criteria, feature)));
                            }
                        }
                        return super.visitMethodInvocation(call, ignored);
                    }
                };
                // Only calls in the positive THEN branch are associated with this gate.
                calls.scan(new com.sun.source.util.TreePath(getCurrentPath(),
                    tree.getThenStatement()), null);
            }
            return super.visitIf(tree, unused);
        }

        private String fileOf(CompilationUnitTree unit) {
            try {
                Path full = Path.of(unit.getSourceFile().toUri()).toAbsolutePath().normalize();
                if (full.startsWith(root))
                    return root.relativize(full).toString().replace('\\', '/');
            } catch (IllegalArgumentException | SecurityException ignored) {
                // Never invent a file address.
            }
            return "(unaddressable)";
        }

        private static String methodKey(ExecutableElement method) {
            if (!(method.getEnclosingElement() instanceof TypeElement owner)) return "";
            StringBuilder key = new StringBuilder(owner.getQualifiedName())
                .append('#').append(method.getSimpleName()).append('(');
            for (int i = 0; i < method.getParameters().size(); i++) {
                if (i != 0) key.append(", ");
                key.append(method.getParameters().get(i).asType());
            }
            return key.append(')').toString();
        }
    }

    /** Reject unsupported conditions instead of inventing route interpretation. */
    private static List<Criterion> parseConjunction(ExpressionTree expression,
                                                     String sourceFile, FeatureContext context) {
        Tree tree = unwrap(expression);
        if (tree instanceof BinaryTree binary &&
            binary.getKind() == Tree.Kind.CONDITIONAL_AND) {
            List<Criterion> left = parseConjunction(binary.getLeftOperand(), sourceFile, context);
            List<Criterion> right = parseConjunction(binary.getRightOperand(), sourceFile, context);
            if (left == null || right == null) return null;
            List<Criterion> both = new ArrayList<>(left);
            both.addAll(right);
            return both;
        }
        if (!(tree instanceof MethodInvocationTree call) ||
            !(call.getMethodSelect() instanceof MemberSelectTree select) ||
            !select.getIdentifier().contentEquals("equals") ||
            call.getArguments().size() != 1 ||
            !(unwrap(select.getExpression()) instanceof LiteralTree literal) ||
            !(literal.getValue() instanceof String expected)) return null;

        String source = unwrap(call.getArguments().get(0)).toString();
        String selector = selector(source, sourceFile, context);
        if (selector == null) return null;
        return List.of(new Criterion(selector, source, expected));
    }

    private static Tree unwrap(Tree value) {
        while (value instanceof ParenthesizedTree paren) value = paren.getExpression();
        return value;
    }

    /**
     * Deliberately tiny, auditable source-selector vocabulary. Unknown
     * expressions cannot yield a positive/negative feature verdict.
     */
    private static String selector(String source, String sourceFile, FeatureContext context) {
        String known = switch (source) {
            case "country", "countryCode", "market", "marketCode",
                "request.getCountryCode()" -> "market";
            case "paymentType", "request.getPaymentType()" -> "paymentType";
            default -> null;
        };
        String mapped = context == null ? null : context.roles().get(sourceFile, source);
        // Conflicting role declarations fail closed, not silently override facts.
        if (mapped != null && known != null && !mapped.equals(known)) return null;
        return mapped != null ? mapped : known;
    }

    private static Match evaluate(List<Criterion> criteria, FeatureContext feature) {
        if (feature == null || feature.market() == null || feature.paymentType() == null
            || feature.market().isBlank() || feature.paymentType().isBlank())
            return Match.UNEVALUATED;
        boolean marketSeen = false;
        boolean typeSeen = false;
        boolean matches = true;
        for (Criterion criterion : criteria) {
            if (criterion.selector().equals("market")) {
                marketSeen = true;
                matches &= criterion.literal().equals(feature.market());
            } else if (criterion.selector().equals("paymentType")) {
                typeSeen = true;
                matches &= criterion.literal().equals(feature.paymentType());
            }
        }
        if (!marketSeen || !typeSeen) return Match.UNEVALUATED;
        return matches ? Match.MATCHED_DECLARED_ROUTE : Match.NOT_MATCHED_DECLARED_ROUTE;
    }

    public static String toMarkdown(Review review, FeatureContext feature) {
        StringBuilder out = new StringBuilder("# Feature route applicability — declared code guards\n\n")
            .append("**Scope:** supported AST predicates are conjunctions of constant-string ")
            .append("equals checks enclosing calls into discovered flow methods. ")
            .append("This is NOT proof of runtime feature execution or a full route inventory.\n\n")
            .append("Feature context: market=").append(feature == null ? "(not supplied)" : feature.market())
            .append(", payment type=").append(feature == null ? "(not supplied)" : feature.paymentType())
            .append(" | Route guards found: ").append(review.routes().size())
            .append(" | Source files scanned: ").append(review.scannedFiles())
            .append(" | Compiler errors: ").append(review.compilerErrors()).append("\n\n");
        if (review.routes().isEmpty())
            out.append("No supported route guard found. Applicability remains UNKNOWN.\n");
        for (RouteEvidence route : review.routes()) {
            out.append("- **").append(route.match()).append("** at `")
                .append(route.file()).append(':').append(route.line()).append("`\n")
                .append("  - IF condition: `").append(route.condition()).append("`\n")
                .append("  - Guarded call target: `").append(route.targetMethod()).append("`\n");
            for (Criterion criterion : route.criteria())
                out.append("  - Selector ").append(criterion.selector())
                    .append(" from `").append(criterion.expression())
                    .append("` must equal `").append(criterion.literal()).append("`\n");
        }
        out.append("\n## Important limits\n\n")
            .append("- MATCHED means the **declared local condition** matches supplied inputs; ")
            .append("it does not prove production routing or dynamic configuration.\n")
            .append("- NOT_MATCHED applies only to this identified guarded branch, ")
            .append("not every possible route in every repository.\n")
            .append("- Unrecognized guards, missing external repositories, metadata, ")
            .append("upstream input provenance or incomplete feature context remain UNKNOWN.\n");
        return out.toString();
    }
}
