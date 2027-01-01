package com.paymentlens.demo;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

public class DependencyGraphBuilder {

    public static void main(String[] args) {
        Path root = args.length == 0
            ? Path.of("repositories")
            : Path.of(args[0]);
        // Explicit CLI use retains detailed graph output for debugging.
        new DependencyGraphBuilder().analyze(root, true);
    }

    /** Library callers need graph data, not tens of thousands of diagnostic lines. */
    public GraphAnalysis analyze(Path requestedRoot) {
        return analyze(requestedRoot, false);
    }

    private GraphAnalysis analyze(Path requestedRoot, boolean printDetail) {
        Path root = requestedRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("Repository root is not a directory: " + root);
            if (printDetail) printSummary(0, List.of(), List.of());
            return new GraphAnalysis(List.of(), List.of());
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            System.err.println("No system Java compiler is available. Run this builder with a JDK.");
            if (printDetail) printSummary(0, List.of(), List.of());
            return new GraphAnalysis(List.of(), List.of());
        }

        List<Path> sources = discoverSources(root);
        // Classpath supplements the source set. It is not used to guess symbols
        // that semantic analysis cannot resolve.
        Path classpath = classpathDirectory(root);

        if (printDetail) {
            System.out.println("Repository root: " + root);
            System.out.println("Classpath: " + (classpath == null ? "(none)" : classpath));
            System.out.println();
        }

        if (sources.isEmpty()) {
            if (printDetail) printSummary(0, List.of(), List.of());
            return new GraphAnalysis(List.of(), List.of());
        }

        List<String> options = new ArrayList<>();
        options.add("-proc:none");
        options.add("-encoding");
        options.add("UTF-8");
        if (classpath != null) {
            options.add("-classpath");
            options.add(classpath.toString());
        }

        List<Diagnostic<? extends JavaFileObject>> diagnostics = new ArrayList<>();
        DiagnosticListener<JavaFileObject> listener = diagnostics::add;

        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
            null,
            Locale.ROOT,
            StandardCharsets.UTF_8
        )) {
            // All discovered sources share one task so calls between them resolve
            // from source. generate() and CompilationTask.call() are not used,
            // so analysis does not write class files.
            JavacTask task = (JavacTask) compiler.getTask(
                null,
                fileManager,
                listener,
                options,
                null,
                fileManager.getJavaFileObjects(sources.toArray(Path[]::new))
            );
            Trees trees = Trees.instance(task);
            Iterable<? extends CompilationUnitTree> units = task.parse();
            task.analyze();

            List<CompilationUnitTree> parsedUnits = new ArrayList<>();
            for (CompilationUnitTree unit : units) {
                parsedUnits.add(unit);
            }
            reportDiagnostics(root, diagnostics);

            SourcePositions positions = trees.getSourcePositions();
            List<Invocation> invocations = new ArrayList<>();
            List<FieldAccess> fieldAccesses = new ArrayList<>();
            ReferenceScanner scanner = new ReferenceScanner(root, trees, positions, invocations, fieldAccesses);
            for (CompilationUnitTree unit : parsedUnits) {
                scanner.scan(unit, null);
            }
            List<Invocation> invocationResult = List.copyOf(invocations);
            List<FieldAccess> fieldResult = List.copyOf(fieldAccesses);
            if (printDetail) {
                printReport(invocationResult, fieldResult);
                printSummary(parsedUnits.size(), invocationResult, fieldResult);
            }
            return new GraphAnalysis(invocationResult, fieldResult);
        } catch (IOException | RuntimeException exception) {
            System.err.println("Analysis failed: " + exception.getMessage());
            System.err.println("No dependency edges were inferred from the failed analysis.");
            if (printDetail) printSummary(0, List.of(), List.of());
            return new GraphAnalysis(List.of(), List.of());
        }
    }

    private static List<Path> discoverSources(Path root) {
        List<Path> sources = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    Path fileName = file.getFileName();
                    if (fileName != null && fileName.toString().endsWith(".java")) {
                        sources.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exception) {
                    System.err.println("Unreadable path: " + file + ": " + exception.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException exception) {
            System.err.println("Unable to walk " + root + ": " + exception.getMessage());
        }
        sources.sort(Comparator.comparing(path -> relativePath(root, path)));
        return sources;
    }

    // Prefer the project out/ directory beside the repository root, then out/
    // in the working directory. Either directory is optional.
    private static Path classpathDirectory(Path root) {
        Path parent = root.getParent();
        if (parent != null) {
            Path besideRoot = parent.resolve("out");
            if (Files.isDirectory(besideRoot)) {
                return besideRoot.toAbsolutePath().normalize();
            }
        }
        Path workingDirectoryOut = Path.of("out");
        if (Files.isDirectory(workingDirectoryOut)) {
            return workingDirectoryOut.toAbsolutePath().normalize();
        }
        return null;
    }

    private static void reportDiagnostics(Path root, List<Diagnostic<? extends JavaFileObject>> diagnostics) {
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics) {
            if (diagnostic.getKind() != Diagnostic.Kind.ERROR) {
                continue;
            }
            String file = diagnostic.getSource() == null
                ? "(unknown file)"
                : relativePath(root, diagnostic.getSource());
            long line = diagnostic.getLineNumber();
            String lineText = line < 0 ? "unknown" : Long.toString(line);
            System.err.println("Analysis error: " + file + ":" + lineText + " " + diagnostic.getMessage(Locale.ROOT));
        }
    }

    private static void printReport(List<Invocation> invocations, List<FieldAccess> fieldAccesses) {
        TreeMap<String, TreeMap<String, List<Relationship>>> grouped = new TreeMap<>();
        for (Invocation invocation : invocations) {
            addRelationship(grouped, invocation);
        }
        for (FieldAccess fieldAccess : fieldAccesses) {
            addRelationship(grouped, fieldAccess);
        }

        if (grouped.isEmpty()) {
            System.out.println("No method invocations or resolved field accesses were found.");
            System.out.println();
            return;
        }

        for (var classEntry : grouped.entrySet()) {
            System.out.println("Class " + classEntry.getKey());
            for (var methodEntry : classEntry.getValue().entrySet()) {
                System.out.println("  Method " + methodEntry.getKey());
                List<Relationship> relationships = methodEntry.getValue();
                relationships.sort(Comparator
                    .comparingInt((Relationship relationship) -> lineOrder(relationship.line()))
                    .thenComparing(Relationship::text));
                for (Relationship relationship : relationships) {
                    System.out.println(relationship.text());
                }
            }
            System.out.println();
        }
    }

    private static void addRelationship(
        TreeMap<String, TreeMap<String, List<Relationship>>> grouped,
        Relationship relationship
    ) {
        grouped
            .computeIfAbsent(relationship.sourceClass(), key -> new TreeMap<>())
            .computeIfAbsent(relationship.sourceMethod(), key -> new ArrayList<>())
            .add(relationship);
    }

    private static void printSummary(
        int filesAnalyzed,
        List<Invocation> invocations,
        List<FieldAccess> fieldAccesses
    ) {
        int resolvedCalls = 0;
        int unresolvedCalls = 0;
        for (Invocation invocation : invocations) {
            if (invocation.resolved()) {
                resolvedCalls++;
            } else {
                unresolvedCalls++;
            }
        }
        System.out.println("Summary");
        System.out.println("Java files analyzed: " + filesAnalyzed);
        System.out.println("Method invocations found: " + invocations.size());
        System.out.println("Resolved method calls: " + resolvedCalls);
        System.out.println("Unresolved method calls: " + unresolvedCalls);
        System.out.println("Resolved field accesses: " + fieldAccesses.size());
    }

    // Symbol resolution uses the attributed element on the current tree path.
    // Method names and field names in the source are not matched against other
    // declarations. A null element, an error symbol, or a symbol that is not a
    // method, constructor, or field of a real type is left unresolved.
    //
    // First-version limits: the target is the compile-time method javac selected,
    // not a runtime override. Implicit constructors that do not appear in source
    // are absent. Method references are not invocations. Field initializers stay
    // on "(initializer)" instead of being copied into a constructor. Static and
    // instance initializers share that label. Calls and field uses inside a lambda
    // stay with the enclosing method. Field reads and writes are both accesses.
    // Enum constants and record components are included only when their symbols
    // resolve. Unresolved field uses, and references outside a type, are omitted.
    // Javac ERROR diagnostics are printed and do not fill in a target. The reported
    // line is the start of the invocation or field-use tree.
    private static final class ReferenceScanner extends TreePathScanner<Void, Void> {

        private final Path root;
        private final Trees trees;
        private final SourcePositions positions;
        private final List<Invocation> invocations;
        private final List<FieldAccess> fieldAccesses;
        private static final String INITIALIZER = "(initializer)";

        private final Deque<String> classes = new ArrayDeque<>();
        private final Deque<String> methods = new ArrayDeque<>();

        private ReferenceScanner(
            Path root,
            Trees trees,
            SourcePositions positions,
            List<Invocation> invocations,
            List<FieldAccess> fieldAccesses
        ) {
            this.root = root;
            this.trees = trees;
            this.positions = positions;
            this.invocations = invocations;
            this.fieldAccesses = fieldAccesses;
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            Element element = elementAtCurrentPath();
            String className = element instanceof TypeElement type && isResolvedType(type)
                ? className(type)
                : "(unresolved class)";
            classes.push(className);
            // Hide an enclosing method. Initializers of this type are not that method.
            // ArrayDeque rejects null, so the marker is a real string.
            methods.push(INITIALIZER);
            try {
                return super.visitClass(node, unused);
            } finally {
                methods.pop();
                classes.pop();
            }
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            Element element = elementAtCurrentPath();
            String methodName = element instanceof ExecutableElement executable && isResolvedExecutable(executable)
                ? methodLabel(executable)
                : node.getName() + " (unresolved declaration)";
            methods.push(methodName);
            try {
                return super.visitMethod(node, unused);
            } finally {
                methods.pop();
            }
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            recordInvocation(node, node.getMethodSelect().toString());
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree node, Void unused) {
            Tree identifier = node.getIdentifier();
            String expression = identifier == null ? "new" : "new " + identifier;
            recordInvocation(node, expression);
            return super.visitNewClass(node, unused);
        }

        @Override
        public Void visitIdentifier(IdentifierTree node, Void unused) {
            recordField(node);
            return super.visitIdentifier(node, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            recordField(node);
            return super.visitMemberSelect(node, unused);
        }

        private void recordInvocation(Tree node, String expression) {
            if (classes.isEmpty()) {
                return;
            }
            Element element = elementAtCurrentPath();
            String sourceClass = currentClass();
            String sourceMethod = currentMethod();
            String file = currentFile();
            String line = lineOf(node);
            if (element instanceof ExecutableElement executable && isResolvedExecutable(executable)) {
                TypeElement declaringType = (TypeElement) executable.getEnclosingElement();
                invocations.add(new Invocation(
                    sourceClass,
                    sourceMethod,
                    file,
                    line,
                    true,
                    className(declaringType),
                    executable.getSimpleName().toString(),
                    executable.asType().toString(),
                    expression
                ));
                return;
            }
            invocations.add(new Invocation(
                sourceClass,
                sourceMethod,
                file,
                line,
                false,
                null,
                null,
                null,
                expression
            ));
        }

        private void recordField(Tree node) {
            if (classes.isEmpty()) {
                return;
            }
            Element element = elementAtCurrentPath();
            if (!(element instanceof VariableElement variable) || !isResolvedField(variable)) {
                return;
            }
            TypeElement declaringType = (TypeElement) variable.getEnclosingElement();
            fieldAccesses.add(new FieldAccess(
                currentClass(),
                currentMethod(),
                currentFile(),
                lineOf(node),
                className(declaringType),
                variable.getSimpleName().toString()
            ));
        }

        private Element elementAtCurrentPath() {
            try {
                return trees.getElement(getCurrentPath());
            } catch (RuntimeException exception) {
                return null;
            }
        }

        private String currentClass() {
            String className = classes.peek();
            return className == null ? "(unknown class)" : className;
        }

        private String currentMethod() {
            String methodName = methods.peek();
            return methodName == null ? INITIALIZER : methodName;
        }

        private String currentFile() {
            CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
            JavaFileObject source = unit.getSourceFile();
            return source == null ? "(unknown file)" : relativePath(root, source);
        }

        // Start offset from SourcePositions, then the compilation unit LineMap.
        // The line is not estimated from the source text.
        private String lineOf(Tree tree) {
            CompilationUnitTree unit = getCurrentPath().getCompilationUnit();
            long start = positions.getStartPosition(unit, tree);
            if (start < 0) {
                return "unknown";
            }
            LineMap lineMap = unit.getLineMap();
            if (lineMap == null) {
                return "unknown";
            }
            try {
                return Long.toString(lineMap.getLineNumber(start));
            } catch (IndexOutOfBoundsException | IllegalArgumentException exception) {
                return "unknown";
            }
        }
    }

    private static boolean isResolvedExecutable(ExecutableElement executable) {
        ElementKind kind = executable.getKind();
        if (kind != ElementKind.METHOD && kind != ElementKind.CONSTRUCTOR) {
            return false;
        }
        if (!(executable.getEnclosingElement() instanceof TypeElement type) || !isResolvedType(type)) {
            return false;
        }
        return executable.asType().getKind() != TypeKind.ERROR;
    }

    private static boolean isResolvedField(VariableElement variable) {
        ElementKind kind = variable.getKind();
        if (kind != ElementKind.FIELD
                && kind != ElementKind.ENUM_CONSTANT
                && kind != ElementKind.RECORD_COMPONENT) {
            return false;
        }
        if (variable.asType().getKind() == TypeKind.ERROR) {
            return false;
        }
        return variable.getEnclosingElement() instanceof TypeElement type && isResolvedType(type);
    }

    private static boolean isResolvedType(TypeElement type) {
        // ElementKind has no ERROR constant. An unresolved type is a TypeKind.ERROR mirror.
        return type.asType().getKind() != TypeKind.ERROR;
    }

    private static String className(TypeElement type) {
        if (!type.getQualifiedName().isEmpty()) {
            return type.getQualifiedName().toString();
        }
        String simpleName = type.getSimpleName().toString();
        String localName = simpleName.isEmpty() ? "(anonymous)" : simpleName;
        if (type.getEnclosingElement() instanceof TypeElement enclosing && isResolvedType(enclosing)) {
            return className(enclosing) + "." + localName;
        }
        return localName;
    }

    private static String methodLabel(ExecutableElement executable) {
        StringBuilder builder = new StringBuilder();
        builder.append(executable.getSimpleName()).append('(');
        List<? extends VariableElement> parameters = executable.getParameters();
        for (int index = 0; index < parameters.size(); index++) {
            if (index > 0) {
                builder.append(", ");
            }
            builder.append(parameters.get(index).asType());
        }
        builder.append(')');
        return builder.toString();
    }

    private static String relativePath(Path root, Path source) {
        Path relative = root.relativize(source.toAbsolutePath().normalize());
        return relative.toString().replace('\\', '/');
    }

    private static String relativePath(Path root, JavaFileObject source) {
        try {
            URI uri = source.toUri();
            Path path = Path.of(uri).toAbsolutePath().normalize();
            if (path.startsWith(root)) {
                return root.relativize(path).toString().replace('\\', '/');
            }
            return path.toString().replace('\\', '/');
        } catch (IllegalArgumentException | SecurityException exception) {
            return source.getName();
        }
    }

    private static int lineOrder(String line) {
        try {
            return Integer.parseInt(line);
        } catch (NumberFormatException exception) {
            return Integer.MAX_VALUE;
        }
    }

    private interface Relationship {
        String sourceClass();

        String sourceMethod();

        String line();

        String text();
    }

    public record GraphAnalysis(List<Invocation> invocations, List<FieldAccess> fieldAccesses) {
    }

    public record Invocation(
        String sourceClass,
        String sourceMethod,
        String file,
        String line,
        boolean resolved,
        String targetClass,
        String targetMethod,
        String signature,
        String expression
    ) implements Relationship {

        @Override
        public String text() {
            String location = "    line " + line + " " + file;
            if (!resolved) {
                return location + "\n      call: unresolved\n      expression: " + expression;
            }
            return location
                + "\n      call: resolved"
                + "\n      target class: " + targetClass
                + "\n      target method: " + targetMethod
                + "\n      signature: " + signature;
        }
    }

    public record FieldAccess(
        String sourceClass,
        String sourceMethod,
        String file,
        String line,
        String declaringClass,
        String fieldName
    ) implements Relationship {

        @Override
        public String text() {
            return "    line " + line + " " + file
                + "\n      field: resolved"
                + "\n      declaring class: " + declaringClass
                + "\n      field name: " + fieldName;
        }
    }
}
