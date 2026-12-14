package io.github.netakiryosuke.harness.rules.testing;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;
import io.github.netakiryosuke.harness.rules.spring.SpringAnnotations;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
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
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 宣言された初期化SQLを、データベースへ接続せずに確認する。 */
final class DataJdbcSql extends TreePathScanner<Void, Void> {
    static final Key<List<String>> RESOURCE_ROOTS = new Key<>("testing.resourceRoots",
            value -> Arrays.stream(value.split(Pattern.quote(File.pathSeparator))).filter(path -> !path.isBlank()).toList());

    private static final Set<String> DATA_JDBC_TEST = Set.of(
            "org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest",
            "org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest");
    private static final String SQL = "org.springframework.test.context.jdbc.Sql";
    private static final String SQL_GROUP = "org.springframework.test.context.jdbc.SqlGroup";
    private static final String SQL_CONFIG = "org.springframework.test.context.jdbc.SqlConfig";
    private static final String NESTED_CONFIG = "org.springframework.test.context.NestedTestConfiguration";
    private static final String CLASSPATH = "classpath:";

    private final Rule rule;
    private final JavaAnalysis.Unit unit;
    private final List<CheckResult.Finding> findings;
    private final List<Path> resourceRoots;
    private boolean foundSql;

    private DataJdbcSql(Rule rule, JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        this.rule = rule;
        this.unit = unit;
        this.findings = findings;
        List<String> roots = unit.inputs().settings().getOrDefault(RESOURCE_ROOTS,
                List.of("src/test/resources", "src/main/resources"));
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
                && unit.trees().getElement(getCurrentPath()) instanceof TypeElement type
                && !type.getModifiers().contains(Modifier.ABSTRACT) && isDataJdbcTest(type)) {
            Set<String> seen = new HashSet<>();
            // Spring uses Java's @Inherited lookup for the repeatable SQL annotations.
            for (Element current = type; current instanceof TypeElement declaration;
                    current = unit.types().asElement(declaration.getSuperclass())) {
                inspectDeclaration(declaration, type, tree, "", seen);
            }
        }
        return super.visitClass(tree, unused);
    }

    @Override
    public Void visitMethod(MethodTree tree, Void unused) {
        Element method = unit.trees().getElement(getCurrentPath());
        if (method != null && method.getEnclosingElement() instanceof TypeElement type && isDataJdbcTest(type)) {
            inspectDeclaration(method, type, tree, "." + tree.getName(), new HashSet<>());
        }
        return super.visitMethod(tree, unused);
    }

    private boolean isDataJdbcTest(TypeElement type) {
        return TestingRules.matchesAnnotation(unit.elements().getAllAnnotationMirrors(type), DATA_JDBC_TEST);
    }

    private void inspectDeclaration(Element declaration, TypeElement owner, Tree tree, String method, Set<String> seen) {
        boolean inherited = declaration instanceof TypeElement && !declaration.equals(owner);
        String defaultScript = unit.elements().getBinaryName(owner).toString().replace('.', '/') + method + ".sql";
        String ownerPackage = unit.elements().getPackageOf(owner).getQualifiedName().toString().replace('.', '/');
        int annotationIndex = 0;
        for (AnnotationMirror annotation : declaration.getAnnotationMirrors()) {
            annotationIndex++;
            if (inherited && !inheritable(annotation) || !seen.add(SourceScanner.annotationName(annotation))) {
                continue;
            }
            // Spring resolves inherited fixtures against the executing test class, which owns this diagnostic.
            Tree annotationTree = inherited ? null : unit.trees().getTree(declaration, annotation);
            Tree site = annotationTree != null && unit.trees().getSourcePositions().getStartPosition(unit.tree(), annotationTree) >= 0
                    ? annotationTree : tree;
            try {
                List<SpringAnnotations.Resolved> sql = new ArrayList<>();
                collectSql(annotation, sql);
                for (int index = 0; index < sql.size(); index++) {
                    String label = sql.size() == 1 ? "@Sql" : "@Sql(" + (index + 1) + ")";
                    if (inherited) {
                        label += " (継承元 " + declaration + " の注釈 " + annotationIndex + ")";
                    }
                    foundSql = true;
                    inspectSql(sql.get(index), owner, site, ownerPackage, defaultScript, label, inherited);
                }
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    private static boolean inheritable(AnnotationMirror annotation) {
        return annotation.getAnnotationType().asElement().getAnnotationMirrors().stream()
                .anyMatch(meta -> SourceScanner.annotationName(meta).equals("java.lang.annotation.Inherited"));
    }

    private void collectSql(AnnotationMirror annotation, List<SpringAnnotations.Resolved> sql) {
        for (SpringAnnotations.Resolved resolved : SpringAnnotations.find(unit.elements(), annotation, Set.of(SQL, SQL_GROUP))) {
            if (SQL_GROUP.equals(resolved.name())) {
                for (Object value : resolved.values("value")) {
                    if (value instanceof AnnotationMirror member) {
                        collectSql(member, sql);
                    }
                }
            } else {
                sql.add(resolved);
            }
        }
    }

    private void inspectSql(SpringAnnotations.Resolved annotation, TypeElement owner, Tree site,
                            String ownerPackage, String defaultScript, String label, boolean inherited)
            throws IOException {
        List<Object> scripts = annotation.values("scripts");
        if (scripts.isEmpty()) {
            scripts = annotation.values("value");
        }
        List<Object> statements = annotation.values("statements");
        if (scripts.isEmpty() && statements.isEmpty()) {
            requireResource("/" + defaultScript, site, ownerPackage, label + "の既定スクリプト");
        }
        for (int index = 0; index < scripts.size(); index++) {
            requireResource((String) scripts.get(index), site, ownerPackage,
                    label + "の" + (index + 1) + "件目のスクリプト");
        }
        TestSqlSyntax syntax = statements.isEmpty() ? TestSqlSyntax.DEFAULT : syntax(owner, annotation);
        for (int index = 0; index < statements.size(); index++) {
            String sql = (String) statements.get(index);
            String command = syntax.ddlCommand(sql);
            if (command != null) {
                CheckResult.Finding finding = unit.finding(rule, site,
                        label + "のstatementsの" + (index + 1) + "件目にDDLが直接書かれています: " + command);
                if (inherited && finding.fingerprint() != null) {
                    finding = finding.identifiedBy(finding.target(), rule.fingerprint(finding.fingerprint(),
                            sql, syntax.toString(), annotation.values("executionPhase").toString()));
                }
                findings.add(finding);
            }
        }
    }

    private TestSqlSyntax syntax(TypeElement owner, SpringAnnotations.Resolved sql) {
        TestSqlSyntax global = globalSyntax(owner);
        return sql.values("config").stream()
                .filter(AnnotationMirror.class::isInstance).map(AnnotationMirror.class::cast)
                .flatMap(annotation -> SpringAnnotations.find(unit.elements(), annotation, Set.of(SQL_CONFIG)).stream())
                .findFirst().map(global::with).orElse(global);
    }

    private TestSqlSyntax globalSyntax(TypeElement owner) {
        for (Element current = owner; current instanceof TypeElement type; current = current.getEnclosingElement()) {
            List<TypeElement> hierarchy = SpringAnnotations.hierarchy(unit.types(), type);
            Optional<SpringAnnotations.Resolved> config = typeAnnotation(hierarchy, SQL_CONFIG);
            if (config.isPresent()) {
                return TestSqlSyntax.DEFAULT.with(config.get());
            }
            boolean overrides = typeAnnotation(hierarchy, NESTED_CONFIG).stream().flatMap(annotation -> annotation.values("value").stream())
                    .anyMatch(value -> value instanceof VariableElement constant
                            && constant.getSimpleName().contentEquals("OVERRIDE"));
            if (overrides) {
                break;
            }
        }
        return TestSqlSyntax.DEFAULT;
    }

    private Optional<SpringAnnotations.Resolved> typeAnnotation(List<TypeElement> hierarchy, String name) {
        return hierarchy.stream().flatMap(type -> type.getAnnotationMirrors().stream())
                .flatMap(annotation -> SpringAnnotations.find(unit.elements(), annotation, Set.of(name)).stream()).findFirst();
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

}
