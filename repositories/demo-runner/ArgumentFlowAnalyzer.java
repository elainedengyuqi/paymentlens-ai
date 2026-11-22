package com.paymentlens.demo;

import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.ReturnTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.TypeCastTree;
import com.sun.source.tree.UnaryTree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Intraprocedural facts that javac can resolve: a direct instance-field return,
 * a parameter written to an instance field, a single local initializer, and an
 * argument bound to a callee parameter. A conditional or an unsupported write
 * stays partial, and a local copied from that local keeps the same origin status.
 * A string concatenation records each variable operand and skips string literals.
 * An unresolved call is not given a destination.
 */
public class ArgumentFlowAnalyzer {

    public enum FlowStatus {
        CONFIRMED,
        PARTIAL,
        UNRESOLVED
    }

    public enum EvidenceKind {
        RETURNS_FIELD,
        PARAMETER_TO_FIELD,
        ARGUMENT_BINDING,
        LOCAL_ORIGIN
    }

    public record FlowFact(
        FlowStatus status,
        EvidenceKind kind,
        String sourceFile,
        String line,
        String enclosingClass,
        String enclosingMethod,
        String origin,
        String destination,
        Integer argumentIndex,
        String detail
    ) {
    }

    public static void main(String[] args) {
        Path root = args.length == 0 ? Path.of("repositories") : Path.of(args[0]);
        try {
            List<FlowFact> facts = analyze(root);
            for (FlowFact fact : facts) {
                System.out.println(fact.status() + " " + fact.kind());
                System.out.println("  " + fact.enclosingClass() + " " + fact.enclosingMethod());
                System.out.println("  " + fact.sourceFile() + ":" + fact.line());
                System.out.println("  origin: " + fact.origin());
                System.out.println("  destination: " + fact.destination());
                if (fact.argumentIndex() != null) {
                    System.out.println("  argument: " + fact.argumentIndex());
                }
                if (!fact.detail().isEmpty()) {
                    System.out.println("  " + fact.detail());
                }
            }
            System.out.println("Summary");
            System.out.println("Flow facts: " + facts.size());
            for (FlowStatus status : FlowStatus.values()) {
                long count = facts.stream().filter(fact -> fact.status() == status).count();
                System.out.println(status + ": " + count);
            }
        } catch (RuntimeException exception) {
            System.err.println(exception.getClass().getName() + ": " + exception.getMessage());
            exception.printStackTrace(System.err);
        }
    }

    public static List<FlowFact> analyze(Path root) {
        Path directory = root.toAbsolutePath().normalize();
        if (!Files.isDirectory(directory)) {
            throw new IllegalArgumentException("Repository root is not a directory: " + directory);
        }
        List<Path> sources = discoverSources(directory);
        JavaCompiler compiler = compiler();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
            null,
            Locale.ROOT,
            StandardCharsets.UTF_8
        )) {
            Iterable<? extends JavaFileObject> files = sources.isEmpty()
                ? List.of()
                : fileManager.getJavaFileObjects(sources.toArray(Path[]::new));
            return analyze(compiler, fileManager, files, directory, classpathDirectory(directory));
        } catch (IOException exception) {
            throw new IllegalStateException(exception.getClass().getName() + ": " + exception.getMessage(), exception);
        }
    }

    static List<FlowFact> analyzeFiles(Iterable<? extends JavaFileObject> files) {
        JavaCompiler compiler = compiler();
        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
            null,
            Locale.ROOT,
            StandardCharsets.UTF_8
        )) {
            return analyze(compiler, fileManager, files, null, null);
        } catch (IOException exception) {
            throw new IllegalStateException(exception.getClass().getName() + ": " + exception.getMessage(), exception);
        }
    }

    private static List<FlowFact> analyze(
        JavaCompiler compiler,
        StandardJavaFileManager fileManager,
        Iterable<? extends JavaFileObject> files,
        Path root,
        Path classpath
    ) throws IOException {
        List<JavaFileObject> fileList = new ArrayList<>();
        for (JavaFileObject file : files) {
            fileList.add(file);
        }
        if (fileList.isEmpty()) {
            return List.of();
        }
        List<String> options = new ArrayList<>();
        options.add("-proc:none");
        options.add("-encoding");
        options.add("UTF-8");
        if (classpath != null) {
            options.add("-classpath");
            options.add(classpath.toString());
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        // One task attributes every file. generate() and call() are not used.
        JavacTask task = (JavacTask) compiler.getTask(
            null,
            fileManager,
            diagnostics,
            options,
            null,
            fileList
        );
        Trees trees = Trees.instance(task);
        Iterable<? extends CompilationUnitTree> units = task.parse();
        task.analyze();
        reportDiagnostics(root, diagnostics);
        List<CompilationUnitTree> parsed = new ArrayList<>();
        for (CompilationUnitTree unit : units) {
            parsed.add(unit);
        }
        FlowWalker walker = new FlowWalker(root, trees, trees.getSourcePositions());
        for (CompilationUnitTree unit : parsed) {
            walker.phase = Phase.SUMMARY;
            walker.scan(unit, null);
        }
        for (CompilationUnitTree unit : parsed) {
            walker.phase = Phase.FLOW;
            walker.scan(unit, null);
        }
        return List.copyOf(walker.facts);
    }

    private static JavaCompiler compiler() {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException("No system Java compiler is available. Run this analyzer with a JDK.");
        }
        return compiler;
    }

    private enum Phase {
        SUMMARY,
        FLOW
    }

    private enum BodyMode {
        SUMMARY,
        COLLECT,
        EMIT
    }

    private static final class FlowWalker extends TreePathScanner<Void, Void> {

        private final Path root;
        private final Trees trees;
        private final SourcePositions positions;
        private final List<FlowFact> facts = new ArrayList<>();
        private final Map<ExecutableElement, VariableElement> fieldReturns = new IdentityHashMap<>();

        private Phase phase = Phase.SUMMARY;
        private BodyMode bodyMode = BodyMode.SUMMARY;
        private boolean inBody;
        private int unsupportedScope;
        private String currentFile = "(unknown file)";
        private TypeElement currentType;
        private ExecutableElement currentMethod;
        private final Map<VariableElement, LocalState> locals = new IdentityHashMap<>();
        private final List<ReturnSite> returns = new ArrayList<>();

        private FlowWalker(Path root, Trees trees, SourcePositions positions) {
            this.root = root;
            this.trees = trees;
            this.positions = positions;
        }

        @Override
        public Void visitCompilationUnit(CompilationUnitTree node, Void unused) {
            String previous = currentFile;
            currentFile = relativePath(root, node.getSourceFile());
            try {
                return super.visitCompilationUnit(node, unused);
            } finally {
                currentFile = previous;
            }
        }

        @Override
        public Void visitClass(com.sun.source.tree.ClassTree node, Void unused) {
            if (inBody) {
                unsupportedScope++;
                try {
                    return super.visitClass(node, unused);
                } finally {
                    unsupportedScope--;
                }
            }
            Element element = elementOf(node);
            TypeElement previous = currentType;
            currentType = element instanceof TypeElement type && isResolvedType(type) ? type : null;
            try {
                return super.visitClass(node, unused);
            } finally {
                currentType = previous;
            }
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            if (unsupportedScope > 0) {
                return null;
            }
            Element element = elementOf(node);
            ExecutableElement previousMethod = currentMethod;
            currentMethod = element instanceof ExecutableElement executable && isResolvedExecutable(executable)
                ? executable
                : null;
            try {
                if (node.getBody() != null && currentMethod != null) {
                    if (phase == Phase.SUMMARY) {
                        returns.clear();
                        walkBody(node, BodyMode.SUMMARY);
                        finishReturns();
                    } else {
                        locals.clear();
                        walkBody(node, BodyMode.COLLECT);
                        walkBody(node, BodyMode.EMIT);
                    }
                }
                return null;
            } finally {
                currentMethod = previousMethod;
            }
        }

        private void walkBody(MethodTree node, BodyMode mode) {
            BodyMode previous = bodyMode;
            boolean previousInBody = inBody;
            bodyMode = mode;
            inBody = true;
            try {
                scan(node.getBody(), null);
            } finally {
                bodyMode = previous;
                inBody = previousInBody;
            }
        }

        @Override
        public Void visitReturn(ReturnTree node, Void unused) {
            if (unsupportedScope == 0 && bodyMode == BodyMode.SUMMARY && node.getExpression() != null) {
                returns.add(new ReturnSite(node, fieldOfThis(node.getExpression())));
            }
            return super.visitReturn(node, unused);
        }

        @Override
        public Void visitLambdaExpression(LambdaExpressionTree node, Void unused) {
            unsupportedScope++;
            try {
                return super.visitLambdaExpression(node, unused);
            } finally {
                unsupportedScope--;
            }
        }

        @Override
        public Void visitAssignment(AssignmentTree node, Void unused) {
            if (bodyMode == BodyMode.SUMMARY && unsupportedScope == 0) {
                VariableElement field = fieldOfThis(node.getVariable());
                VariableElement parameter = parameterOfCurrentMethod(node.getExpression());
                if (field != null && parameter != null) {
                    addFact(
                        FlowStatus.CONFIRMED,
                        EvidenceKind.PARAMETER_TO_FIELD,
                        node,
                        display(parameter),
                        display(field),
                        null,
                        ""
                    );
                }
            } else if (bodyMode == BodyMode.COLLECT) {
                noteLocalWrite(node.getVariable(), false);
            }
            return super.visitAssignment(node, unused);
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree node, Void unused) {
            if (bodyMode == BodyMode.COLLECT) {
                noteLocalWrite(node.getVariable(), true);
            }
            return super.visitCompoundAssignment(node, unused);
        }

        @Override
        public Void visitUnary(UnaryTree node, Void unused) {
            if (bodyMode == BodyMode.COLLECT && isIncrementOrDecrement(node.getKind())) {
                noteLocalWrite(node.getExpression(), true);
            }
            return super.visitUnary(node, unused);
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            if (bodyMode == BodyMode.COLLECT && node.getInitializer() != null) {
                VariableElement local = localVariable(node);
                if (local != null) {
                    LocalState state = localState(local);
                    state.defCount++;
                    state.initializer = node.getInitializer();
                    state.declaration = node;
                }
            } else if (bodyMode == BodyMode.EMIT && unsupportedScope == 0) {
                VariableElement local = localVariable(node);
                if (local != null) {
                    emitLocalOrigin(local);
                }
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (bodyMode == BodyMode.EMIT && unsupportedScope == 0) {
                emitInvocation(node);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void finishReturns() {
            int fieldReturnsSeen = 0;
            VariableElement onlyField = null;
            Tree onlyTree = null;
            for (ReturnSite site : returns) {
                if (site.field == null) {
                    fieldReturnsSeen = -1;
                    break;
                }
                fieldReturnsSeen++;
                onlyField = site.field;
                onlyTree = site.tree;
            }
            if (fieldReturnsSeen == 1 && returns.size() == 1) {
                fieldReturns.put(currentMethod, onlyField);
                addFact(
                    FlowStatus.CONFIRMED,
                    EvidenceKind.RETURNS_FIELD,
                    onlyTree,
                    display(onlyField),
                    "return " + methodLabel(currentMethod),
                    null,
                    ""
                );
            }
            returns.clear();
        }

        private void emitLocalOrigin(VariableElement local) {
            LocalState state = locals.get(local);
            if (state == null || state.declaration == null) {
                return;
            }
            if (state.unsupportedWrite || state.defCount != 1 || state.initializer == null) {
                addFact(
                    FlowStatus.PARTIAL,
                    EvidenceKind.LOCAL_ORIGIN,
                    state.declaration,
                    "",
                    display(local),
                    null,
                    "multiple or unsupported writes"
                );
                return;
            }
            Tree initializer = unwrap(state.initializer);
            if (initializer instanceof ConditionalExpressionTree conditional) {
                emitBranch(conditional.getTrueExpression(), state.declaration, local);
                emitBranch(conditional.getFalseExpression(), state.declaration, local);
                return;
            }
            for (Piece piece : classify(initializer, newIdentitySet())) {
                addFact(
                    piece.status,
                    EvidenceKind.LOCAL_ORIGIN,
                    initializer,
                    piece.description,
                    display(local),
                    null,
                    piece.detail
                );
            }
        }

        private void emitBranch(ExpressionTree branch, Tree lineTree, VariableElement local) {
            List<Piece> pieces = classify(branch, newIdentitySet());
            if (pieces.isEmpty()) {
                addFact(
                    FlowStatus.PARTIAL,
                    EvidenceKind.LOCAL_ORIGIN,
                    lineTree,
                    "unresolved branch",
                    display(local),
                    null,
                    "conditional branch"
                );
                return;
            }
            for (Piece piece : pieces) {
                String detail = piece.detail.isEmpty()
                    ? "conditional branch"
                    : "conditional branch; " + piece.detail;
                addFact(
                    FlowStatus.PARTIAL,
                    EvidenceKind.LOCAL_ORIGIN,
                    branch,
                    piece.description,
                    display(local),
                    null,
                    detail
                );
            }
        }

        private void emitInvocation(MethodInvocationTree node) {
            Element element = elementOf(node);
            if (!(element instanceof ExecutableElement executable) || !isResolvedExecutable(executable)) {
                emitUnresolvedInvocation(node);
                return;
            }
            List<? extends ExpressionTree> arguments = node.getArguments();
            List<? extends VariableElement> parameters = executable.getParameters();
            for (int index = 0; index < arguments.size(); index++) {
                Tree argument = unwrap(arguments.get(index));
                VariableElement source = passedSymbol(argument);
                if (source == null) {
                    continue;
                }
                if (index >= parameters.size()) {
                    addFact(
                        FlowStatus.UNRESOLVED,
                        EvidenceKind.ARGUMENT_BINDING,
                        node,
                        display(source),
                        null,
                        index,
                        "parameter index is outside the resolved parameter list"
                    );
                    continue;
                }
                FlowStatus status = argumentBindingStatus(source);
                addFact(
                    status,
                    EvidenceKind.ARGUMENT_BINDING,
                    node,
                        display(source),
                        display(parameters.get(index)),
                    index,
                    ""
                );
            }
        }

        private void emitUnresolvedInvocation(MethodInvocationTree node) {
            List<? extends ExpressionTree> arguments = node.getArguments();
            if (arguments.isEmpty()) {
                addFact(
                    FlowStatus.UNRESOLVED,
                    EvidenceKind.ARGUMENT_BINDING,
                    node,
                    String.valueOf(node.getMethodSelect()),
                    null,
                    null,
                    "unresolved call"
                );
                return;
            }
            for (int index = 0; index < arguments.size(); index++) {
                Tree argument = unwrap(arguments.get(index));
                VariableElement source = passedSymbol(argument);
                addFact(
                    FlowStatus.UNRESOLVED,
                    EvidenceKind.ARGUMENT_BINDING,
                    node,
                    source == null ? String.valueOf(argument) : display(source),
                    null,
                    index,
                    "unresolved call"
                );
            }
        }

        private List<Piece> classify(Tree expression, Set<VariableElement> visiting) {
            Tree tree = unwrap(expression);
            if (tree instanceof LiteralTree literal) {
                String description = literal.getValue() == null ? "null" : "literal " + literal.getValue();
                return List.of(new Piece(description, FlowStatus.CONFIRMED, ""));
            }
            if (tree instanceof ConditionalExpressionTree) {
                return List.of(new Piece(String.valueOf(tree), FlowStatus.PARTIAL, "nested conditional"));
            }
            if (tree instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS && isStringConcatenation(binary)) {
                return concatenationPieces(binary, visiting);
            }
            VariableElement symbol = passedSymbol(tree);
            if (symbol != null && !(tree instanceof MethodInvocationTree)) {
                if (symbol.getKind() == ElementKind.LOCAL_VARIABLE) {
                    FlowStatus status = localOriginStatus(symbol, visiting);
                    String detail = status == FlowStatus.CONFIRMED ? "" : "referenced local origin";
                    return List.of(new Piece(display(symbol), status, detail));
                }
                return List.of(new Piece(display(symbol), argumentBindingStatus(symbol) == FlowStatus.CONFIRMED
                    ? FlowStatus.CONFIRMED
                    : FlowStatus.PARTIAL, ""));
            }
            if (tree instanceof MethodInvocationTree invocation) {
                return List.of(callPiece(invocation));
            }
            return List.of();
        }

        /**
         * Each variable operand is a separate dependency. A literal is not a source.
         * An operand this pass cannot classify keeps the concatenation partial.
         */
        private List<Piece> concatenationPieces(BinaryTree binary, Set<VariableElement> visiting) {
            List<Piece> pieces = new ArrayList<>();
            collectConcatenation(binary, visiting, pieces);
            return pieces;
        }

        private void collectConcatenation(Tree expression, Set<VariableElement> visiting, List<Piece> pieces) {
            Tree tree = unwrap(expression);
            if (tree instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS && isStringConcatenation(binary)) {
                collectConcatenation(binary.getLeftOperand(), visiting, pieces);
                collectConcatenation(binary.getRightOperand(), visiting, pieces);
                return;
            }
            if (tree instanceof LiteralTree) {
                return;
            }
            List<Piece> operandPieces = classify(tree, visiting);
            if (operandPieces.isEmpty()) {
                pieces.add(new Piece("unclassified concatenation operand", FlowStatus.PARTIAL, "string concatenation"));
                return;
            }
            for (Piece piece : operandPieces) {
                String detail = piece.detail.isEmpty() ? "string concatenation" : piece.detail;
                pieces.add(new Piece(piece.description, piece.status, detail));
            }
        }

        private boolean isStringConcatenation(BinaryTree binary) {
            TypeMirror type = typeOf(binary);
            if (type == null) {
                return false;
            }
            if (type.getKind() != TypeKind.ERROR && "java.lang.String".contentEquals(type.toString())) {
                return true;
            }
            return type.getKind() == TypeKind.ERROR && containsStringLiteral(binary);
        }

        private boolean containsStringLiteral(Tree expression) {
            Tree tree = unwrap(expression);
            if (tree instanceof LiteralTree literal) {
                return literal.getValue() instanceof String;
            }
            if (tree instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS) {
                return containsStringLiteral(binary.getLeftOperand())
                    || containsStringLiteral(binary.getRightOperand());
            }
            return false;
        }

        private TypeMirror typeOf(Tree tree) {
            TreePath path = pathOf(tree);
            if (path == null) {
                return null;
            }
            try {
                return trees.getTypeMirror(path);
            } catch (RuntimeException exception) {
                return null;
            }
        }

        /**
         * Origin confidence follows the initializer. A single local definition only
         * says which symbol was copied; it does not make a partial source confirmed.
         * A cycle or an expression this pass cannot classify stays partial.
         */
        private FlowStatus localOriginStatus(VariableElement local, Set<VariableElement> visiting) {
            if (!visiting.add(local)) {
                return FlowStatus.PARTIAL;
            }
            try {
                LocalState state = locals.get(local);
                if (state == null || state.declaration == null || state.unsupportedWrite
                        || state.defCount != 1 || state.initializer == null) {
                    return FlowStatus.PARTIAL;
                }
                Tree initializer = unwrap(state.initializer);
                if (initializer instanceof ConditionalExpressionTree) {
                    return FlowStatus.PARTIAL;
                }
                List<Piece> pieces = classify(initializer, visiting);
                if (pieces.isEmpty()) {
                    return FlowStatus.PARTIAL;
                }
                FlowStatus status = FlowStatus.CONFIRMED;
                for (Piece piece : pieces) {
                    status = weaker(status, piece.status);
                }
                return status;
            } finally {
                visiting.remove(local);
            }
        }

        private static FlowStatus weaker(FlowStatus left, FlowStatus right) {
            if (left == FlowStatus.UNRESOLVED || right == FlowStatus.UNRESOLVED) {
                return FlowStatus.UNRESOLVED;
            }
            if (left == FlowStatus.PARTIAL || right == FlowStatus.PARTIAL) {
                return FlowStatus.PARTIAL;
            }
            return FlowStatus.CONFIRMED;
        }

        private static Set<VariableElement> newIdentitySet() {
            return Collections.newSetFromMap(new IdentityHashMap<>());
        }

        private Piece callPiece(MethodInvocationTree invocation) {
            Element element = elementOf(invocation);
            if (!(element instanceof ExecutableElement executable) || !isResolvedExecutable(executable)) {
                return new Piece("unresolved call " + invocation.getMethodSelect(), FlowStatus.UNRESOLVED, "");
            }
            TypeElement declaringType = (TypeElement) executable.getEnclosingElement();
            String description = "call " + className(declaringType) + "." + methodLabel(executable);
            VariableElement returnedField = fieldReturns.get(executable);
            if (returnedField == null) {
                return new Piece(description, FlowStatus.PARTIAL, "call result is not a direct field return");
            }
            description += " returns " + display(returnedField);
            if (isThisReceiver(invocation, executable)) {
                return new Piece(description, FlowStatus.CONFIRMED, "receiver is this");
            }
            return new Piece(description, FlowStatus.PARTIAL, "receiverUnresolved");
        }

        /**
         * Whether this resolved symbol is the argument that was passed.
         * That is separate from whether the symbol's own value origin is confirmed.
         */
        private FlowStatus argumentBindingStatus(VariableElement source) {
            if (source.getKind() == ElementKind.PARAMETER || isResolvedField(source)) {
                return FlowStatus.CONFIRMED;
            }
            LocalState state = locals.get(source);
            if (state != null && state.defCount == 1 && !state.unsupportedWrite) {
                return FlowStatus.CONFIRMED;
            }
            return FlowStatus.PARTIAL;
        }

        private VariableElement passedSymbol(Tree expression) {
            Tree tree = unwrap(expression);
            if (!(tree instanceof IdentifierTree) && !(tree instanceof MemberSelectTree)) {
                return null;
            }
            Element element = elementOf(tree);
            if (!(element instanceof VariableElement variable)) {
                return null;
            }
            ElementKind kind = variable.getKind();
            if (kind == ElementKind.PARAMETER || kind == ElementKind.LOCAL_VARIABLE || isResolvedField(variable)) {
                if (kind != ElementKind.FIELD && kind != ElementKind.PARAMETER && kind != ElementKind.LOCAL_VARIABLE
                        && kind != ElementKind.ENUM_CONSTANT && kind != ElementKind.RECORD_COMPONENT) {
                    return null;
                }
                if (variable.asType().getKind() == TypeKind.ERROR) {
                    return null;
                }
                return variable;
            }
            return null;
        }

        private VariableElement fieldOfThis(Tree expression) {
            Tree tree = unwrap(expression);
            Element element = elementOf(tree);
            if (!(element instanceof VariableElement variable) || !isResolvedField(variable)) {
                return null;
            }
            if (variable.getModifiers().contains(Modifier.STATIC)) {
                return null;
            }
            if (currentType == null || !currentType.equals(variable.getEnclosingElement())) {
                return null;
            }
            if (tree instanceof IdentifierTree) {
                return variable;
            }
            if (tree instanceof MemberSelectTree select && isThis(unwrap(select.getExpression()))) {
                return variable;
            }
            return null;
        }

        private VariableElement parameterOfCurrentMethod(Tree expression) {
            Tree tree = unwrap(expression);
            if (!(tree instanceof IdentifierTree)) {
                return null;
            }
            Element element = elementOf(tree);
            if (!(element instanceof VariableElement variable) || variable.getKind() != ElementKind.PARAMETER) {
                return null;
            }
            if (currentMethod == null || !currentMethod.equals(variable.getEnclosingElement())) {
                return null;
            }
            return variable;
        }

        private VariableElement localVariable(Tree expression) {
            Element element = elementOf(unwrap(expression));
            if (!(element instanceof VariableElement variable) || variable.getKind() != ElementKind.LOCAL_VARIABLE) {
                return null;
            }
            if (variable.asType().getKind() == TypeKind.ERROR) {
                return null;
            }
            return variable;
        }

        private boolean isThisReceiver(MethodInvocationTree invocation, ExecutableElement executable) {
            if (executable.getModifiers().contains(Modifier.STATIC)) {
                return false;
            }
            Tree select = invocation.getMethodSelect();
            if (select instanceof IdentifierTree) {
                return true;
            }
            if (select instanceof MemberSelectTree member) {
                return isThis(unwrap(member.getExpression()));
            }
            return false;
        }

        private boolean isThis(Tree tree) {
            return tree instanceof IdentifierTree identifier && identifier.getName().contentEquals("this");
        }

        private Tree unwrap(Tree tree) {
            Tree current = tree;
            while (current instanceof ParenthesizedTree parenthesized) {
                current = parenthesized.getExpression();
            }
            while (current instanceof TypeCastTree cast) {
                current = cast.getExpression();
                while (current instanceof ParenthesizedTree parenthesized) {
                    current = parenthesized.getExpression();
                }
            }
            return current;
        }

        private void noteLocalWrite(Tree target, boolean unsupported) {
            VariableElement local = localVariable(target);
            if (local == null) {
                return;
            }
            LocalState state = localState(local);
            if (unsupported) {
                state.unsupportedWrite = true;
            } else {
                state.defCount++;
            }
        }

        private String display(VariableElement variable) {
            String label = variableKey(variable);
            if (variable.getKind() == ElementKind.LOCAL_VARIABLE) {
                LocalState state = locals.get(variable);
                if (state != null && state.declaration != null) {
                    return label + "@" + lineOf(state.declaration);
                }
            }
            return label;
        }

        private static boolean isIncrementOrDecrement(Tree.Kind kind) {
            return kind == Tree.Kind.PREFIX_INCREMENT
                || kind == Tree.Kind.PREFIX_DECREMENT
                || kind == Tree.Kind.POSTFIX_INCREMENT
                || kind == Tree.Kind.POSTFIX_DECREMENT;
        }

        private LocalState localState(VariableElement local) {
            return locals.computeIfAbsent(local, key -> new LocalState());
        }

        private Element elementOf(Tree tree) {
            TreePath path = pathOf(tree);
            if (path == null) {
                return null;
            }
            try {
                return trees.getElement(path);
            } catch (RuntimeException exception) {
                return null;
            }
        }

        private TreePath pathOf(Tree tree) {
            if (tree == null || getCurrentPath() == null) {
                return null;
            }
            TreePath path = tree == getCurrentPath().getLeaf()
                ? getCurrentPath()
                : TreePath.getPath(getCurrentPath(), tree);
            if (path == null) {
                path = TreePath.getPath(getCurrentPath().getCompilationUnit(), tree);
            }
            return path;
        }

        private void addFact(
            FlowStatus status,
            EvidenceKind kind,
            Tree tree,
            String origin,
            String destination,
            Integer argumentIndex,
            String detail
        ) {
            facts.add(new FlowFact(
                status,
                kind,
                currentFile,
                lineOf(tree),
                currentType == null ? "(unknown class)" : className(currentType),
                currentMethod == null ? "(initializer)" : methodLabel(currentMethod),
                origin,
                destination,
                argumentIndex,
                detail
            ));
        }

        private String lineOf(Tree tree) {
            CompilationUnitTree unit = getCurrentPath() == null ? null : getCurrentPath().getCompilationUnit();
            if (unit == null || tree == null) {
                return "unknown";
            }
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

    private static String variableKey(VariableElement variable) {
        if (variable.getKind() == ElementKind.PARAMETER || variable.getKind() == ElementKind.LOCAL_VARIABLE) {
            if (variable.getEnclosingElement() instanceof ExecutableElement method
                    && method.getEnclosingElement() instanceof TypeElement type) {
                String owner = className(type) + "#" + methodLabel(method);
                if (variable.getKind() == ElementKind.PARAMETER) {
                    int index = method.getParameters().indexOf(variable);
                    return "parameter " + owner + "#" + index + "#" + variable.getSimpleName();
                }
                return "local " + owner + "#" + variable.getSimpleName();
            }
        }
        if (isResolvedField(variable) && variable.getEnclosingElement() instanceof TypeElement type) {
            return "field " + className(type) + "#" + variable.getSimpleName();
        }
        return variable.getKind().name().toLowerCase(Locale.ROOT) + " " + variable.getSimpleName();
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
        sources.sort(Comparator.comparing(path -> root.relativize(path.toAbsolutePath().normalize()).toString()));
        return sources;
    }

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

    private static void reportDiagnostics(Path root, DiagnosticCollector<JavaFileObject> diagnostics) {
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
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

    private static String relativePath(Path root, JavaFileObject source) {
        if (source == null) {
            return "(unknown file)";
        }
        try {
            URI uri = source.toUri();
            if (uri == null || !"file".equalsIgnoreCase(uri.getScheme())) {
                return source.getName();
            }
            Path path = Path.of(uri).toAbsolutePath().normalize();
            if (root != null && path.startsWith(root)) {
                return root.relativize(path).toString().replace('\\', '/');
            }
            return path.toString().replace('\\', '/');
        } catch (IllegalArgumentException | FileSystemNotFoundException | SecurityException exception) {
            return source.getName();
        }
    }

    private static final class LocalState {
        private int defCount;
        private boolean unsupportedWrite;
        private Tree initializer;
        private Tree declaration;
    }

    private static final class ReturnSite {
        private final Tree tree;
        private final VariableElement field;

        private ReturnSite(Tree tree, VariableElement field) {
            this.tree = tree;
            this.field = field;
        }
    }

    private static final class Piece {
        private final String description;
        private final FlowStatus status;
        private final String detail;

        private Piece(String description, FlowStatus status, String detail) {
            this.description = description;
            this.status = status;
            this.detail = detail;
        }
    }
}
