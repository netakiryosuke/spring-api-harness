package io.github.netakiryosuke.harness.rules.sql;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.JavaStatement;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class JavaSqlScanner extends TreePathScanner<Void, Void> {
    private static final Set<String> JDBC_METHODS = Set.of("execute", "query", "queryForList", "queryForMap",
            "queryForObject", "queryForRowSet", "queryForStream", "update", "batchUpdate");
    private static final Map<String, Set<String>> API_METHODS = Map.of(
            "org.springframework.jdbc.core.simple.JdbcClient", Set.of("sql"),
            "org.springframework.jdbc.core.JdbcOperations", JDBC_METHODS,
            "org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations", JDBC_METHODS,
            "jakarta.persistence.EntityManager", Set.of("createNativeQuery"),
            "javax.persistence.EntityManager", Set.of("createNativeQuery"));
    private static final String SPRING_QUERY = "org.springframework.data.jpa.repository.Query";
    private static final String SPRING_NATIVE = "org.springframework.data.jpa.repository.NativeQuery";
    private static final Set<String> JPA_NATIVE = Set.of("jakarta.persistence.NamedNativeQuery", "javax.persistence.NamedNativeQuery");

    public record Statement(String file, int expressionLine, boolean plainTextBlock, String sql, JavaStatement source) {
        public int javaLine(int sqlLine) {
            return plainTextBlock ? expressionLine + sqlLine : expressionLine;
        }

        public CheckResult.Finding finding(Rule rule, String dialect, int sqlLine, String sqlTarget, String message) {
            CheckResult.Finding finding = new CheckResult.Finding(file, javaLine(sqlLine), 0, message + " (SQL " + sqlTarget + ")");
            if (source == null) {
                return finding;
            }
            return source.identify(rule, finding, "SQL " + sqlTarget, sql, dialect);
        }
    }

    public record Scan(List<Statement> statements, List<String> errors) {}

    private final JavacTask task;
    private final Trees trees;
    private final CompilationUnitTree unit;
    private final String file;
    private final CharSequence source;
    private final Scan scan;
    private final Set<ExecutableElement> apiMethods;
    private final Set<VariableElement> reassigned;

    private JavaSqlScanner(JavacTask task, CompilationUnitTree unit, Path base, Scan scan,
                           Set<ExecutableElement> apiMethods) throws IOException {
        this.task = task;
        this.trees = Trees.instance(task);
        this.unit = unit;
        this.file = base.relativize(Path.of(unit.getSourceFile().toUri())).toString().replace('\\', '/');
        this.source = unit.getSourceFile().getCharContent(false);
        this.scan = scan;
        this.apiMethods = apiMethods;
        this.reassigned = reassignedVariables(unit, trees);
    }

    private static Set<VariableElement> reassignedVariables(CompilationUnitTree unit, Trees trees) {
        Set<VariableElement> reassigned = new HashSet<>();
        new TreePathScanner<Void, Void>() {
            private void recordWrite(ExpressionTree variable) {
                if (trees.getElement(new TreePath(getCurrentPath(), variable)) instanceof VariableElement written) {
                    reassigned.add(written);
                }
            }

            @Override
            public Void visitAssignment(AssignmentTree assignment, Void unused) {
                recordWrite(assignment.getVariable());
                return super.visitAssignment(assignment, unused);
            }

            @Override
            public Void visitCompoundAssignment(CompoundAssignmentTree assignment, Void unused) {
                recordWrite(assignment.getVariable());
                return super.visitCompoundAssignment(assignment, unused);
            }

            @Override
            public Void visitUnary(UnaryTree unary, Void unused) {
                switch (unary.getKind()) {
                    case PREFIX_INCREMENT, PREFIX_DECREMENT, POSTFIX_INCREMENT, POSTFIX_DECREMENT ->
                            recordWrite(unary.getExpression());
                    default -> { }
                }
                return super.visitUnary(unary, unused);
            }
        }.scan(unit, null);
        return reassigned;
    }

    public static Scan scan(Path base, Path output, StaticRuleSet.SourceSet sources, Charset encoding) throws IOException {
        Scan scan = new Scan(new ArrayList<>(), new ArrayList<>());
        if (sources.files().isEmpty()) {
            return scan;
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("Java内のSQL検査にはJDKが必要です");
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, encoding)) {
            JavacTask task = JavaAnalysis.createTask(compiler, manager, diagnostics, sources, output);
            Iterable<? extends CompilationUnitTree> units = task.parse();
            task.analyze();
            for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
                if (d.getKind() == Diagnostic.Kind.ERROR) {
                    String location = d.getSource() == null ? "" : d.getSource().getName() + ":" + d.getLineNumber();
                    scan.errors.add(location + " " + d.getMessage(Locale.ROOT));
                }
            }
            if (!scan.errors.isEmpty()) {
                return scan;
            }
            Set<ExecutableElement> methods = new HashSet<>();
            API_METHODS.forEach((type, names) -> {
                TypeElement api = task.getElements().getTypeElement(type);
                if (api != null) {
                    for (Element e : api.getEnclosedElements()) {
                        if (e instanceof ExecutableElement m && names.contains(m.getSimpleName().toString())) {
                            methods.add(m);
                        }
                    }
                }
            });
            for (CompilationUnitTree unit : units) {
                new JavaSqlScanner(task, unit, base, scan, methods).scan(unit, null);
            }
        }
        return scan;
    }

    @Override
    public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
        if (!call.getArguments().isEmpty() && trees.getElement(getCurrentPath()) instanceof ExecutableElement method
                && !method.getParameters().isEmpty() && isSqlMethod(method)) {
            TypeMirror first = method.getParameters().getFirst().asType();
            if (first.toString().equals("java.lang.String")) {
                capture(call.getArguments().getFirst());
            } else if (method.isVarArgs() && first instanceof ArrayType array
                    && array.getComponentType().toString().equals("java.lang.String")) {
                for (ExpressionTree arg : call.getArguments()) {
                    if (arg instanceof NewArrayTree values && values.getInitializers() != null) {
                        values.getInitializers().forEach(this::capture);
                    } else {
                        capture(arg);
                    }
                }
            }
        }
        return super.visitMethodInvocation(call, unused);
    }

    private boolean isSqlMethod(ExecutableElement method) {
        if (apiMethods.contains(method)) {
            return true;
        }
        TypeElement owner = (TypeElement) method.getEnclosingElement();
        return apiMethods.stream().anyMatch(api -> api.getSimpleName().equals(method.getSimpleName())
                && task.getElements().overrides(method, api, owner));
    }

    @Override
    public Void visitAnnotation(AnnotationTree annotation, Void unused) {
        Element type = trees.getElement(new TreePath(getCurrentPath(), annotation.getAnnotationType()));
        if (type instanceof TypeElement t) {
            String name = t.getQualifiedName().toString();
            if (SPRING_QUERY.equals(name) || SPRING_NATIVE.equals(name) || JPA_NATIVE.contains(name)) {
                Map<String, ExpressionTree> args = new HashMap<>();
                for (ExpressionTree argument : annotation.getArguments()) {
                    if (argument instanceof AssignmentTree assignment) {
                        args.put(assignment.getVariable().toString(), assignment.getExpression());
                    } else {
                        args.put("value", argument);
                    }
                }
                if (!SPRING_QUERY.equals(name) || nativeFlag(args.get("nativeQuery"))) {
                    for (String key : JPA_NATIVE.contains(name) ? List.of("query") : List.of("value", "countQuery")) {
                        ExpressionTree sql = args.get(key);
                        if (sql != null && (JPA_NATIVE.contains(name)
                                || !"".equals(constant(TreePath.getPath(getCurrentPath(), sql))))) {
                            capture(sql);
                        }
                    }
                }
            }
        }
        return super.visitAnnotation(annotation, unused);
    }

    private boolean nativeFlag(ExpressionTree flag) {
        if (flag == null) {
            return false;
        }
        Object value = constant(TreePath.getPath(getCurrentPath(), flag));
        if (!(value instanceof Boolean)) {
            scan.errors.add(file + ":" + line(flag) + " nativeQueryを静的に判定できません");
        }
        return Boolean.TRUE.equals(value);
    }

    private int line(Tree tree) {
        return (int) unit.getLineMap().getLineNumber(trees.getSourcePositions().getStartPosition(unit, tree));
    }

    private void capture(ExpressionTree expression) {
        int line = line(expression);
        TreePath path = TreePath.getPath(getCurrentPath(), expression);
        Object value = constant(path);
        if (!(value instanceof String text) || text.isBlank()) {
            scan.errors.add(file + ":" + line + " SQLを静的に確定できません");
            return;
        }
        SourcePositions positions = trees.getSourcePositions();
        String raw = source.subSequence((int) positions.getStartPosition(unit, expression),
                (int) positions.getEndPosition(unit, expression)).toString();
        // エスケープや定数参照ではSQLの改行とJavaの改行が一致しないため、式の行を使う。
        boolean block = expression instanceof LiteralTree && raw.startsWith("\"\"\"")
                && raw.indexOf("\"\"\"", 3) == raw.length() - 3 && raw.indexOf('\\') < 0;
        scan.statements.add(new Statement(file, line, block, text, JavaStatement.resolve(path, trees, source)));
    }

    private Object constant(TreePath path) {
        return switch (path.getLeaf()) {
            case LiteralTree literal -> literal.getValue();
            case ParenthesizedTree p -> constant(new TreePath(path, p.getExpression()));
            case BinaryTree b when b.getKind() == Tree.Kind.PLUS -> {
                Object left = constant(new TreePath(path, b.getLeftOperand()));
                Object right = constant(new TreePath(path, b.getRightOperand()));
                yield add(left, right);
            }
            default -> trees.getElement(path) instanceof VariableElement v ? variableValue(v) : null;
        };
    }

    private static Object add(Object left, Object right) {
        if (left == null || right == null) {
            return null;
        }
        if (left instanceof String || right instanceof String) {
            return left.toString() + right;
        }
        Object first = left instanceof Character character ? Integer.valueOf(character) : left;
        Object second = right instanceof Character character ? Integer.valueOf(character) : right;
        if (!(first instanceof Number a) || !(second instanceof Number b)) {
            return null;
        }
        // Java applies binary numeric promotion before concatenating a nested numeric expression.
        if (a instanceof Double || b instanceof Double) {
            return a.doubleValue() + b.doubleValue();
        }
        if (a instanceof Float || b instanceof Float) {
            return a.floatValue() + b.floatValue();
        }
        if (a instanceof Long || b instanceof Long) {
            return a.longValue() + b.longValue();
        }
        return a.intValue() + b.intValue();
    }

    private Object variableValue(VariableElement variable) {
        Object known = variable.getConstantValue();
        if (known != null || variable.getKind() != ElementKind.LOCAL_VARIABLE || reassigned.contains(variable)) {
            return known;
        }
        TreePath declaration = trees.getPath(variable);
        if (declaration != null && declaration.getLeaf() instanceof VariableTree local && local.getInitializer() != null) {
            Object initializer = constant(new TreePath(declaration, local.getInitializer()));
            return assignmentValue(initializer, variable.asType());
        }
        return null;
    }

    private static Object assignmentValue(Object value, TypeMirror type) {
        Object numeric = value instanceof Character character ? Integer.valueOf(character) : value;
        if (!(numeric instanceof Number number)) {
            return value;
        }
        // 代入で生じる型変換と丸めは、後続の加算や文字列連結より先に反映する。
        return switch (numericKind(type)) {
            case BYTE -> number.byteValue();
            case SHORT -> number.shortValue();
            case CHAR -> (char) number.intValue();
            case INT -> number.intValue();
            case LONG -> number.longValue();
            case FLOAT -> number.floatValue();
            case DOUBLE -> number.doubleValue();
            default -> value;
        };
    }

    private static TypeKind numericKind(TypeMirror type) {
        if (type instanceof DeclaredType declared && declared.asElement() instanceof TypeElement element) {
            return switch (element.getQualifiedName().toString()) {
                case "java.lang.Byte" -> TypeKind.BYTE;
                case "java.lang.Short" -> TypeKind.SHORT;
                case "java.lang.Character" -> TypeKind.CHAR;
                case "java.lang.Integer" -> TypeKind.INT;
                case "java.lang.Long" -> TypeKind.LONG;
                case "java.lang.Float" -> TypeKind.FLOAT;
                case "java.lang.Double" -> TypeKind.DOUBLE;
                default -> type.getKind();
            };
        }
        return type.getKind();
    }
}
