package io.github.netakiryosuke.harness.rules.testing;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** テストソースだけを対象に、読みやすいテスト構成と明示的な準備を検査する。 */
public final class TestingRules {
    private static final String NAME = "testing";
    private static final String INJECT_MOCKS = "org.mockito.InjectMocks";
    private static final String MOCK_MVC = "org.springframework.test.web.servlet.MockMvc";
    private static final String JUPITER_ASSERTIONS = "org.junit.jupiter.api.Assertions";
    private static final String ASSERTJ_API = "org.assertj.core.api";
    private static final Set<String> REPLACEABLE_ASSERTIONS = Set.of(
            "assertEquals", "assertNotEquals", "assertArrayEquals", "assertIterableEquals",
            "assertSame", "assertNotSame", "assertTrue", "assertFalse",
            "assertNull", "assertNotNull", "assertInstanceOf", "assertThrows", "assertThrowsExactly", "assertDoesNotThrow");
    private static final Set<String> JUNIT_TESTS = Set.of("org.junit.jupiter.api.Test",
            "org.junit.jupiter.params.ParameterizedTest", "org.junit.jupiter.api.RepeatedTest",
            "org.junit.jupiter.api.TestTemplate", "org.junit.Test");
    private static final String NO_JUNIT_TESTS = "構造コメントを検査するJUnitのテストメソッドがありません";
    private static final String NO_JDBC_SQL = "SQL参照を検査するDataJdbcTestの@Sqlがありません";

    /** テスト対象と依存の関係が分かるよう、テストソースでMockitoの自動注入を使わない。 */
    private static final Rule NO_INJECT_MOCKS = new Rule(NAME, "testing.no-inject-mocks", "javac", 1,
            "テストでMockitoの@InjectMocksを使用しない",
            "テストメソッド内で依存をコンストラクタに渡し、テスト対象を生成してください。",
            new RuleExample("java",
                "@InjectMocks\nprivate OrderService service;",
                "OrderService service = new OrderService(repository);"));

    /**
     * JUnitのテストメソッドの先頭階層に、前提、操作、期待結果の順で独立した行コメントを置く。
     * 操作と期待結果を同時に書く場合はWhen・Thenとする。テスト名とDisplayNameの言語は任意。
     */
    private static final Rule GIVEN_WHEN_THEN = new Rule(NAME, "testing.given-when-then", "javac", 1,
            "JUnitテストにGiven・When・Thenの構造コメントを置く",
            "// Given、// When、// Thenの順に記述し、操作と検証を兼ねる場合は// When・Thenを使ってください。",
            new RuleExample("java",
                """
                @Test
                void looksUpOrder() {
                    OrderId id = new OrderId("A1");
                    Order actual = service.lookup(id);
                    Assertions.assertThat(actual.id()).isEqualTo(id);
                }
                """,
                """
                @Test
                void looksUpOrder() {
                    // Given
                    OrderId id = new OrderId("A1");
                    // When
                    Order actual = service.lookup(id);
                    // Then
                    Assertions.assertThat(actual.id()).isEqualTo(id);
                }
                """));

    /**
     * アプリケーションのMVCリクエストをAssertJから記述できるよう、MockMvc.performの直接呼出しを検出する。
     * MockMvcTesterの生成に使うMockMvcと、実HTTPによるテストは許容する。
     */
    private static final Rule USE_MOCKMVC_TESTER = new Rule(NAME, "testing.use-mockmvc-tester", "javac", 1,
            "MVCテストでMockMvc.performの代わりにMockMvcTesterを使う",
            "MockMvcTesterを使用してリクエストを組み立て、期待するレスポンスを検証してください。",
            new RuleExample("java",
                "// mvcはMockMvc\nmvc.perform(request);",
                "// testerはMockMvcTester\nAssertions.assertThat(tester.get().uri(\"/orders\")).hasStatusOk();"));

    /** テストの値と例外をAssertJの構文で検証するため、置き換えられるJUnit Jupiterのアサーションを検出する。 */
    private static final Rule USE_ASSERTJ = new Rule(NAME, "testing.use-assertj", "javac", 1,
            "テストの値や例外の検証にAssertJを使う",
            "AssertJのassertThat、assertThatThrownByなどに置き換えてください。assertAllとタイムアウト検査は使用できます。",
            new RuleExample("java",
                "import org.junit.jupiter.api.Assertions;\n\nAssertions.assertEquals(expected, actual);",
                "import org.assertj.core.api.Assertions;\n\nAssertions.assertThat(actual).isEqualTo(expected);"));

    /** AssertJの検証オブジェクトを作るだけでは期待値が検証されない。 */
    private static final Rule DISCARDED_ASSERTION = new Rule(NAME, "testing.no-discarded-assert-that", "javac", 1,
            "AssertJのassertThatで作った検証オブジェクトを単独の文で捨てない",
            "isEqualToなどの検証を続けるか、検証オブジェクトをヘルパーに渡してください。",
            new RuleExample("java", "Assertions.assertThat(actual);", "Assertions.assertThat(actual).isEqualTo(expected);"));

    /**
     * Data JDBCテストの初期化を追えるよう、宣言されたSqlが参照する固定クラスパスリソースを確認する。
     * DDLはモジュールのリソースに置き、初期データが不要なテストへのSqlの追加は求めない。
     */
    private static final Rule DATA_JDBC_SQL = new Rule(NAME, "testing.data-jdbc-sql", "javac", 1,
            "DataJdbcTestの@Sqlはモジュールのリソースを参照し、DDLはリソースに置く",
            "初期データは@Sqlで指定し、DDLはリソースのSQLファイルに置いてください。",
            new RuleExample("java",
                "// クラスパスに seed/orders.sql が存在しない\n@DataJdbcTest\n@Sql(\"/seed/orders.sql\")",
                "// src/test/resources/seed/orders.sql に初期データを置く\n@DataJdbcTest\n@Sql(\"/seed/orders.sql\")"));

    private static final List<Rule> RULES = List.of(NO_INJECT_MOCKS, GIVEN_WHEN_THEN, USE_MOCKMVC_TESTER,
            DATA_JDBC_SQL, USE_ASSERTJ, DISCARDED_ASSERTION);

    public static final StaticRuleSet SET = new StaticRuleSet(NAME, RULES, Set.of(DataJdbcSql.RESOURCE_ROOTS),
            TestingRules::evaluate);

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) {
        Set<Rule> applicable = new HashSet<>();
        Map<Rule, JavaAnalysis.Check> checks = Map.of(
                NO_INJECT_MOCKS, TestingRules::noInjectMocks,
                USE_MOCKMVC_TESTER, checkMethodUse(USE_MOCKMVC_TESTER, MOCK_MVC, Set.of("perform"), "MockMvc.performを直接参照しています"),
                USE_ASSERTJ, checkMethodUse(USE_ASSERTJ, JUPITER_ASSERTIONS, REPLACEABLE_ASSERTIONS, "JUnit JupiterのAssertionsを参照しています"),
                DISCARDED_ASSERTION, TestingRules::discardedAssertion,
                GIVEN_WHEN_THEN, (unit, findings) -> {
                    if (givenWhenThen(unit, findings)) {
                        applicable.add(GIVEN_WHEN_THEN);
                    }
                },
                DATA_JDBC_SQL, (unit, findings) -> {
                    if (DataJdbcSql.inspect(DATA_JDBC_SQL, unit, findings)) {
                        applicable.add(DATA_JDBC_SQL);
                    }
                });
        return JavaAnalysis.evaluate(inputs, enabled, true, checks).stream().map(result -> {
            if (result.status() == CheckResult.Status.PASS && !applicable.contains(result.rule())) {
                if (GIVEN_WHEN_THEN.equals(result.rule())) {
                    return CheckResult.skipped(result.rule(), NO_JUNIT_TESTS);
                }
                if (DATA_JDBC_SQL.equals(result.rule())) {
                    return CheckResult.skipped(result.rule(), NO_JDBC_SQL);
                }
            }
            return result;
        }).toList();
    }

    private static void noInjectMocks(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree tree, Void unused) {
                TreePath modifiers = new TreePath(getCurrentPath(), tree.getModifiers());
                for (AnnotationTree annotation : tree.getModifiers().getAnnotations()) {
                    TreePath annotationType = new TreePath(new TreePath(modifiers, annotation), annotation.getAnnotationType());
                    if (unit.trees().getElement(annotationType) instanceof TypeElement type
                            && type.getQualifiedName().contentEquals(INJECT_MOCKS)) {
                        findings.add(unit.finding(NO_INJECT_MOCKS, annotation, "Mockitoの@InjectMocksが使われています"));
                    }
                }
                return super.visitVariable(tree, unused);
            }
        }.scan(unit.tree(), null);
    }

    private static boolean givenWhenThen(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        class TestMethods extends TreePathScanner<Void, Void> {
            private boolean found;

            @Override
            public Void visitMethod(MethodTree method, Void unused) {
                Element element = unit.trees().getElement(getCurrentPath());
                if (method.getBody() != null && element != null && matchesAnnotation(element.getAnnotationMirrors(), JUNIT_TESTS)) {
                    found = true;
                    if (!TestComments.inOrder(unit, method.getBody())) {
                        findings.add(unit.finding(GIVEN_WHEN_THEN, method, "Given・When・Thenの構造コメントが不足、または順序が異なります"));
                    }
                }
                return super.visitMethod(method, unused);
            }
        }
        TestMethods tests = new TestMethods();
        tests.scan(unit.tree(), null);
        return tests.found;
    }

    static boolean matchesAnnotation(List<? extends AnnotationMirror> annotations, Set<String> names) {
        return matchesAnnotation(annotations, names, new HashSet<>());
    }

    private static boolean matchesAnnotation(List<? extends AnnotationMirror> annotations, Set<String> names, Set<TypeElement> visited) {
        for (AnnotationMirror mirror : annotations) {
            if (mirror.getAnnotationType().asElement() instanceof TypeElement type
                    && (names.contains(type.getQualifiedName().toString())
                        || (visited.add(type) && matchesAnnotation(type.getAnnotationMirrors(), names, visited)))) {
                return true;
            }
        }
        return false;
    }

    private static void discardedAssertion(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitExpressionStatement(ExpressionStatementTree statement, Void unused) {
                if (statement.getExpression() instanceof MethodInvocationTree call
                        && unit.trees().getElement(new TreePath(getCurrentPath(), call)) instanceof ExecutableElement method
                        && method.getSimpleName().contentEquals("assertThat")
                        && unit.elements().getPackageOf(method).getQualifiedName().contentEquals(ASSERTJ_API)) {
                    findings.add(unit.finding(DISCARDED_ASSERTION, call, "assertThatの戻り値を検証せずに捨てています"));
                }
                return super.visitExpressionStatement(statement, unused);
            }
        }.scan(unit.tree(), null);
    }

    private static JavaAnalysis.Check checkMethodUse(Rule rule, String qualifiedOwner, Set<String> methods, String message) {
        return (unit, findings) -> new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                inspect(call);
                return super.visitMethodInvocation(call, unused);
            }

            @Override
            public Void visitMemberReference(MemberReferenceTree reference, Void unused) {
                inspect(reference);
                return super.visitMemberReference(reference, unused);
            }

            private void inspect(Tree expression) {
                if (unit.trees().getElement(getCurrentPath()) instanceof ExecutableElement method
                        && methods.contains(method.getSimpleName().toString())
                        && method.getEnclosingElement() instanceof TypeElement owner
                        && owner.getQualifiedName().contentEquals(qualifiedOwner)) {
                    findings.add(unit.finding(rule, expression, message));
                }
            }
        }.scan(unit.tree(), null);
    }

    private TestingRules() {}
}
