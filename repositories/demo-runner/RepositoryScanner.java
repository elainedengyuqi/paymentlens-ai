package com.paymentlens.demo;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LineMap;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticListener;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class RepositoryScanner {

    public static void main(String[] args) {
        Path root = args.length == 0
            ? Path.of("repositories")
            : Path.of(args[0]);
        new RepositoryScanner().scan(root);
    }

    private void scan(Path requestedRoot) {
        Path root = requestedRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("Repository root is not a directory: " + root);
            return;
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            System.err.println("No system Java compiler is available. Run this scanner with a JDK.");
            return;
        }

        List<Path> sources = new ArrayList<>();
        ScanStats stats = new ScanStats();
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
                    stats.filesFailed++;
                    System.err.println("Unreadable path: " + file + ": " + exception.getMessage());
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException exception) {
            System.err.println("Unable to walk " + root + ": " + exception.getMessage());
            return;
        }

        sources.sort(Comparator.comparing(path -> relativePath(root, path)));

        System.out.println("Repository root: " + root);
        System.out.println();

        try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(
            null,
            Locale.ROOT,
            StandardCharsets.UTF_8
        )) {
            for (Path source : sources) {
                parseAndReport(compiler, fileManager, root, source, stats);
            }
        } catch (IOException exception) {
            System.err.println("Unable to open the Java file manager: " + exception.getMessage());
        }

        System.out.println("Summary");
        System.out.println("Number of Java files scanned: " + stats.filesScanned);
        System.out.println("Number of classes/interfaces/enums/records found: " + stats.types);
        System.out.println("Number of fields found: " + stats.fields);
        System.out.println("Number of methods found: " + stats.methods);
        System.out.println("Number of files failed: " + stats.filesFailed);
    }

    private void parseAndReport(
        JavaCompiler compiler,
        StandardJavaFileManager fileManager,
        Path root,
        Path source,
        ScanStats stats
    ) {
        String relativePath = relativePath(root, source);
        List<Diagnostic<? extends JavaFileObject>> diagnostics = new ArrayList<>();
        DiagnosticListener<JavaFileObject> listener = diagnostics::add;

        try {
            // parse() builds CompilationUnitTree nodes only. analyze() and generate()
            // are not called, so types are not resolved and no class files are written.
            JavacTask task = (JavacTask) compiler.getTask(
                null,
                fileManager,
                listener,
                null,
                null,
                fileManager.getJavaFileObjects(source)
            );
            Trees trees = Trees.instance(task);
            Iterable<? extends CompilationUnitTree> units = task.parse();
            SourcePositions positions = trees.getSourcePositions();

            boolean producedUnit = false;
            for (CompilationUnitTree unit : units) {
                producedUnit = true;
                reportParseErrors(relativePath, diagnostics);
                reportUnit(unit, positions, relativePath, stats);
            }

            if (!producedUnit) {
                stats.filesFailed++;
                System.err.println("No compilation unit produced for " + relativePath);
                reportParseErrors(relativePath, diagnostics);
            }
        } catch (IOException | RuntimeException exception) {
            stats.filesFailed++;
            System.err.println("Failed to read or parse " + relativePath + ": " + exception.getMessage());
        }
    }

    private void reportParseErrors(
        String relativePath,
        List<Diagnostic<? extends JavaFileObject>> diagnostics
    ) {
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics) {
            if (diagnostic.getKind() != Diagnostic.Kind.ERROR) {
                continue;
            }
            long line = diagnostic.getLineNumber();
            String lineText = line < 0 ? "unknown" : Long.toString(line);
            System.err.println(
                "Parse error: " + relativePath + ":" + lineText + " " + diagnostic.getMessage(Locale.ROOT)
            );
        }
    }

    private void reportUnit(
        CompilationUnitTree unit,
        SourcePositions positions,
        String relativePath,
        ScanStats stats
    ) {
        stats.filesScanned++;
        System.out.println("File: " + relativePath);
        Tree packageName = unit.getPackageName();
        System.out.println("Package: " + (packageName == null ? "(default)" : packageName));

        System.out.println("Imports:");
        if (unit.getImports().isEmpty()) {
            System.out.println("  (none)");
        } else {
            for (ImportTree importTree : unit.getImports()) {
                System.out.println(
                    "  " + importTree.getQualifiedIdentifier()
                    + " [static=" + importTree.isStatic() + "]"
                );
            }
        }

        boolean foundType = false;
        for (Tree declaration : unit.getTypeDecls()) {
            if (declaration instanceof ClassTree type) {
                foundType = true;
                reportType(unit, positions, type, null, 0, stats);
            }
        }
        if (!foundType) {
            System.out.println("Declarations: (none)");
        }
        System.out.println();
    }

    // Member types are visited by recursion. The member loop is intentional:
    // a VariableTree here is a field, including one declarator of a multi-field
    // statement. VariableTree nodes inside method bodies are not visited.
    private void reportType(
        CompilationUnitTree unit,
        SourcePositions positions,
        ClassTree type,
        String enclosingName,
        int depth,
        ScanStats stats
    ) {
        stats.types++;
        String simpleName = type.getSimpleName().toString();
        if (simpleName.isEmpty()) {
            simpleName = "<anonymous>";
        }
        String qualifiedName = enclosingName == null ? simpleName : enclosingName + "." + simpleName;
        String indent = "  ".repeat(depth);

        System.out.println(
            indent + declarationKind(type) + " " + qualifiedName
            + " (line " + lineOf(unit, positions, type) + ")"
        );

        List<VariableTree> fields = new ArrayList<>();
        List<MethodTree> methods = new ArrayList<>();
        List<ClassTree> nestedTypes = new ArrayList<>();
        for (Tree member : type.getMembers()) {
            if (member instanceof VariableTree field) {
                fields.add(field);
            } else if (member instanceof MethodTree method) {
                methods.add(method);
            } else if (member instanceof ClassTree nested) {
                nestedTypes.add(nested);
            }
        }

        System.out.println(indent + "  Fields:");
        if (fields.isEmpty()) {
            System.out.println(indent + "    (none)");
        } else {
            for (VariableTree field : fields) {
                stats.fields++;
                System.out.println(
                    indent + "    " + field.getName() + ": " + declaredType(field.getType())
                    + " (line " + lineOf(unit, positions, field) + ")"
                );
            }
        }

        System.out.println(indent + "  Methods:");
        if (methods.isEmpty()) {
            System.out.println(indent + "    (none)");
        } else {
            for (MethodTree method : methods) {
                stats.methods++;
                System.out.println(
                    indent + "    " + method.getName() + "(" + parameterTypes(method) + "): "
                    + returnType(method)
                    + " (line " + lineOf(unit, positions, method) + ")"
                );
            }
        }

        for (ClassTree nested : nestedTypes) {
            reportType(unit, positions, nested, qualifiedName, depth + 1, stats);
        }
    }

    // The tree start offset comes from SourcePositions. LineMap converts that
    // offset into a 1-based source line. Positions are not estimated from text.
    private String lineOf(CompilationUnitTree unit, SourcePositions positions, Tree tree) {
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

    private static String declarationKind(ClassTree type) {
        return switch (type.getKind()) {
            case CLASS -> "class";
            case INTERFACE -> "interface";
            case ENUM -> "enum";
            case RECORD -> "record";
            case ANNOTATION_TYPE -> "annotation";
            default -> type.getKind().name().toLowerCase(Locale.ROOT);
        };
    }

    private static String declaredType(Tree type) {
        return type == null ? "(no declared type)" : type.toString();
    }

    private static String returnType(MethodTree method) {
        Tree returnType = method.getReturnType();
        return returnType == null ? "<constructor>" : returnType.toString();
    }

    private static String parameterTypes(MethodTree method) {
        StringBuilder builder = new StringBuilder();
        List<? extends VariableTree> parameters = method.getParameters();
        for (int index = 0; index < parameters.size(); index++) {
            if (index > 0) {
                builder.append(", ");
            }
            builder.append(declaredType(parameters.get(index).getType()));
        }
        return builder.toString();
    }

    private static String relativePath(Path root, Path source) {
        Path relative = root.relativize(source.toAbsolutePath().normalize());
        return relative.toString().replace('\\', '/');
    }

    private static final class ScanStats {
        private int filesScanned;
        private int filesFailed;
        private int types;
        private int fields;
        private int methods;
    }
}
