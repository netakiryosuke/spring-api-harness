package io.github.netakiryosuke.harness.rules.testing;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 宣言された初期化SQLを、データベースへ接続せずに確認する。 */
final class DataJdbcSql extends TreePathScanner<Void, Void> {
    static final String RESOURCE_ROOTS = "testing.resourceRoots";

    private static final Set<String> DATA_JDBC_TEST = Set.of(
            "org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest",
            "org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest");
    private static final String SQL = "org.springframework.test.context.jdbc.Sql";
    private static final String SQL_GROUP = "org.springframework.test.context.jdbc.SqlGroup";
    private static final String CLASSPATH = "classpath:";
    private static final Pattern DDL = Pattern.compile("(?i)(CREATE|ALTER|DROP|RENAME|COMMENT)\\b");

    private final Rule rule;
    private final JavaAnalysis.Unit unit;
    private final List<CheckResult.Finding> findings;
    private final List<Path> resourceRoots;
    private boolean foundSql;

    private DataJdbcSql(Rule rule, JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        this.rule = rule;
        this.unit = unit;
        this.findings = findings;
        String paths = unit.inputs().settings().get(RESOURCE_ROOTS);
        List<String> roots = paths == null ? List.of("src/test/resources", "src/main/resources")
                : Arrays.stream(paths.split(Pattern.quote(File.pathSeparator))).filter(path -> !path.isBlank()).toList();
        resourceRoots = roots.stream().map(unit.inputs().base()::resolve).map(Path::normalize).toList();
    }

    static boolean inspect(Rule rule, JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) throws IOException {
        DataJdbcSql detector = new DataJdbcSql(rule, unit, findings);
        try {
            detector.scan(unit.tree(), null);
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
        return detector.foundSql;
    }

    @Override
    public Void visitClass(ClassTree tree, Void unused) {
        if (tree.getKind() != Tree.Kind.ANNOTATION_TYPE
                && unit.trees().getElement(getCurrentPath()) instanceof TypeElement type && isDataJdbcTest(type)) {
            inspectDeclaration(type, type, tree, "");
        }
        return super.visitClass(tree, unused);
    }

    @Override
    public Void visitMethod(MethodTree tree, Void unused) {
        Element method = unit.trees().getElement(getCurrentPath());
        if (method != null && method.getEnclosingElement() instanceof TypeElement type && isDataJdbcTest(type)) {
            inspectDeclaration(method, type, tree, "." + tree.getName());
        }
        return super.visitMethod(tree, unused);
    }

    private boolean isDataJdbcTest(TypeElement type) {
        return TestingRules.matchesAnnotation(unit.elements().getAllAnnotationMirrors(type), DATA_JDBC_TEST);
    }

    private void inspectDeclaration(Element declaration, TypeElement owner, Tree tree, String method) {
        String defaultScript = unit.elements().getBinaryName(owner).toString().replace('.', '/') + method + ".sql";
        String ownerPackage = unit.elements().getPackageOf(owner).getQualifiedName().toString().replace('.', '/');
        for (AnnotationMirror annotation : declaration.getAnnotationMirrors()) {
            Tree annotationTree = unit.trees().getTree(declaration, annotation);
            Tree site = annotationTree != null && unit.trees().getSourcePositions().getStartPosition(unit.tree(), annotationTree) >= 0
                    ? annotationTree : tree;
            try {
                List<AnnotationMirror> sql = new ArrayList<>();
                collectSql(annotation, sql, new HashSet<>());
                for (int index = 0; index < sql.size(); index++) {
                    String label = sql.size() == 1 ? "@Sql" : "@Sql(" + (index + 1) + ")";
                    foundSql = true;
                    inspectSql(sql.get(index), site, ownerPackage, defaultScript, label);
                }
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    private static void collectSql(AnnotationMirror annotation, List<AnnotationMirror> sql, Set<TypeElement> visited) {
        if (!(annotation.getAnnotationType().asElement() instanceof TypeElement type)) {
            return;
        }
        String name = type.getQualifiedName().toString();
        if (SQL.equals(name)) {
            sql.add(annotation);
        } else if (SQL_GROUP.equals(name)) {
            for (AnnotationValue value : values(annotation, "value")) {
                if (value.getValue() instanceof AnnotationMirror member) {
                    collectSql(member, sql, visited);
                }
            }
        } else if (visited.add(type)) {
            for (AnnotationMirror meta : type.getAnnotationMirrors()) {
                collectSql(meta, sql, visited);
            }
        }
    }

    private void inspectSql(AnnotationMirror annotation, Tree site, String ownerPackage, String defaultScript, String label)
            throws IOException {
        List<AnnotationValue> scripts = values(annotation, "value", "scripts");
        List<AnnotationValue> statements = values(annotation, "statements");
        if (scripts.isEmpty() && statements.isEmpty()) {
            requireResource("/" + defaultScript, site, ownerPackage, label + "の既定スクリプト");
        }
        for (int index = 0; index < scripts.size(); index++) {
            requireResource((String) scripts.get(index).getValue(), site, ownerPackage,
                    label + "の" + (index + 1) + "件目のスクリプト");
        }
        for (int index = 0; index < statements.size(); index++) {
            String sql = (String) statements.get(index).getValue();
            String command = ddlCommand(sql);
            if (command != null) {
                findings.add(unit.finding(rule, site,
                        label + "のstatementsの" + (index + 1) + "件目にDDLが直接書かれています: " + command));
            }
        }
    }

    private void requireResource(String script, Tree site, String ownerPackage, String reference) throws IOException {
        if (script.isBlank() || script.contains("${") || (!script.startsWith(CLASSPATH) && script.contains(":"))) {
            findings.add(unit.finding(rule, site, reference + "にはモジュールの固定クラスパスリソースを指定してください"));
            return;
        }
        String path = script.startsWith(CLASSPATH) ? script.substring(CLASSPATH.length()) : script;
        boolean absolute = script.startsWith(CLASSPATH) || path.startsWith("/");
        path = path.replaceFirst("^/+", "");
        String relative = absolute || ownerPackage.isEmpty() ? path : ownerPackage + "/" + path;
        for (Path root : resourceRoots) {
            Path fixture;
            try {
                fixture = root.resolve(relative).normalize();
            } catch (InvalidPathException invalid) {
                break;
            }
            if (fixture.startsWith(root) && Files.isRegularFile(fixture) && fixture.toRealPath().startsWith(root.toRealPath())) {
                return;
            }
        }
        findings.add(unit.finding(rule, site, reference + "が参照するリソースがありません: " + script));
    }

    private static List<AnnotationValue> values(AnnotationMirror annotation, String... names) {
        Set<String> selected = Set.of(names);
        return annotation.getElementValues().entrySet().stream()
                .filter(entry -> selected.contains(entry.getKey().getSimpleName().toString()))
                .flatMap(entry -> ((List<?>) entry.getValue().getValue()).stream())
                .map(AnnotationValue.class::cast).toList();
    }

    private static String ddlCommand(String sql) {
        int start = 0;
        while (start < sql.length()) {
            if (Character.isWhitespace(sql.charAt(start)) || sql.charAt(start) == ';') {
                start++;
            } else if (sql.startsWith("--", start)) {
                do {
                    start++;
                } while (start < sql.length() && sql.charAt(start) != '\n' && sql.charAt(start) != '\r');
            } else if (sql.startsWith("/*", start)) {
                int end = sql.indexOf("*/", start + 2);
                if (end < 0) {
                    return null;
                }
                start = end + 2;
            } else {
                break;
            }
        }
        Matcher command = DDL.matcher(sql).region(start, sql.length());
        return command.lookingAt() ? command.group() : null;
    }
}
