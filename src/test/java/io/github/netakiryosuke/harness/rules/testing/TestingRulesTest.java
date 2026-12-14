package io.github.netakiryosuke.harness.rules.testing;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

class TestingRulesTest {
    private static final String NO_INJECT_MOCKS = "testing.no-inject-mocks";
    private static final String GIVEN_WHEN_THEN = "testing.given-when-then";
    private static final String USE_MOCKMVC_TESTER = "testing.use-mockmvc-tester";
    private static final String DATA_JDBC_SQL = "testing.data-jdbc-sql";
    private static final String USE_ASSERTJ = "testing.use-assertj";
    private static final String DISCARDED_ASSERTION = "testing.no-discarded-assert-that";

    @TempDir
    Path base;
    private final List<Path> mainSources = new ArrayList<>();
    private final List<Path> testSources = new ArrayList<>();

    @Test
    void prefersAssertJForValueAndExceptionAssertionsInTestSources() throws IOException {
        testSource("org/junit/jupiter/api/Assertions.java", """
                package org.junit.jupiter.api;
                import java.time.Duration;
                public final class Assertions {
                    public static void assertEquals(int expected, int actual) {}
                    public static void assertArrayEquals(int[] expected, int[] actual) {}
                    public static void assertIterableEquals(Iterable<?> expected, Iterable<?> actual) {}
                    public static void assertTrue(boolean actual) {}
                    public static void assertThrows(Class<? extends Throwable> type, Runnable action) {}
                    public static void assertAll(Runnable... actions) {}
                    public static void assertTimeout(Duration duration, Runnable action) {}
                }
                """);
        testSource("org/junit/jupiter/api/Assumptions.java", """
                package org.junit.jupiter.api;
                public final class Assumptions {
                    public static void assumeTrue(boolean condition) {}
                }
                """);
        testSource("org/assertj/core/api/Assertions.java", """
                package org.assertj.core.api;
                public final class Assertions {
                    public static Assertions assertThat(int actual) { return new Assertions(); }
                    public void isEqualTo(int expected) {}
                }
                """);
        mainSources.add(write("src/main/java/example/MainCode.java", """
                package example;
                class MainCode {
                    void check() { org.junit.jupiter.api.Assertions.assertTrue(true); }
                }
                """));
        testSource("example/AssertionsTest.java", """
                package example;
                import java.time.Duration;
                import java.util.function.BiConsumer;
                import org.junit.jupiter.api.Assertions;
                import org.junit.jupiter.api.Assumptions;
                import static org.junit.jupiter.api.Assertions.assertTrue;
                class AssertionsTest {
                    void checks() {
                        Assertions.assertEquals(1, 1);
                        Assertions.assertArrayEquals(new int[]{1}, new int[]{1});
                        Assertions.assertIterableEquals(java.util.List.of(1), java.util.List.of(1));
                        assertTrue(true);
                        Assertions.assertThrows(IllegalArgumentException.class, () -> {});
                        BiConsumer<Integer, Integer> comparator = Assertions::assertEquals;
                        org.assertj.core.api.Assertions.assertThat(1).isEqualTo(1);
                        Assumptions.assumeTrue(true);
                        Assertions.assertAll(() -> {});
                        Assertions.assertTimeout(Duration.ofSeconds(1), () -> {});
                        assertEquals(1, 1);
                    }
                    void assertEquals(int first, int second) {}
                }
                """);

        CheckResult outcome = result(USE_ASSERTJ);

        Assertions.assertEquals(Status.FAIL, outcome.status(), outcome.toString());
        Assertions.assertEquals(6, outcome.findings().size(), outcome.toString());
        for (int index = 0; index < outcome.findings().size(); index++) {
            assertLocated(outcome.findings().get(index), "src/test/java/example/AssertionsTest.java", 9 + index);
        }
        Assertions.assertTrue(results(Map.of(), Set.of(USE_ASSERTJ)).stream()
                .anyMatch(result -> result.rule().id().equals(USE_ASSERTJ) && result.status() == Status.SKIPPED));
    }

    @Test
    void reportsOnlyDiscardedAssertJEntryPointsInTests() throws IOException {
        testSource("org/assertj/core/api/Assertions.java", """
                package org.assertj.core.api;
                public class Assertions {
                    public static Assertions assertThat(int actual) { return new Assertions(); }
                    public Assertions isPositive() { return this; }
                }
                """);
        mainSources.add(write("src/main/java/example/Main.java", """
                package example;
                class Main { void check() { org.assertj.core.api.Assertions.assertThat(1); } }
                """));
        testSource("example/Checks.java", """
                package example;
                import org.assertj.core.api.Assertions;
                import static org.assertj.core.api.Assertions.assertThat;
                class Checks {
                    void check(int n) {
                        assertThat(n);
                        Assertions.assertThat(n);
                        assertThat(n).isPositive();
                        Assertions value = assertThat(n);
                        verify(assertThat(n));
                        Other.assertThat(n);
                    }
                    Assertions delegate(int n) { return assertThat(n); }
                    void verify(Assertions value) { value.isPositive(); }
                }
                class Other { static void assertThat(int n) {} }
                """);
        CheckResult outcome = result(DISCARDED_ASSERTION);
        Assertions.assertEquals(2, outcome.findings().size(), outcome.toString());
        assertLocated(outcome.findings().getFirst(), "src/test/java/example/Checks.java", 6);
        assertLocated(outcome.findings().getLast(), "src/test/java/example/Checks.java", 7);
        Assertions.assertTrue(results(Map.of(), Set.of(DISCARDED_ASSERTION)).stream()
                .anyMatch(result -> result.rule().id().equals(DISCARDED_ASSERTION) && result.status() == Status.SKIPPED));
    }

    @Test
    void detectsMockitoAnnotationOnlyInTestSources() throws IOException {
        testSource("org/mockito/InjectMocks.java", "package org.mockito; public @interface InjectMocks {}");
        mainSources.add(write("src/main/java/example/Application.java", """
                package example;
                class Application {
                    @org.mockito.InjectMocks Object collaborator;
                }
                """));
        testSource("example/UnitTests.java", """
                package example;
                import org.mockito.InjectMocks;
                class UnitTests {
                    @InjectMocks Object service;
                    @example.OtherTests.InjectMocks Object helper;
                    void manualSetup() { Object direct = new Object(); }
                }
                class OtherTests {
                    @interface InjectMocks {}
                }
                """);

        CheckResult outcome = result(NO_INJECT_MOCKS);

        Assertions.assertEquals(Status.FAIL, outcome.status());
        Assertions.assertEquals(1, outcome.findings().size());
        assertLocated(outcome.findings().getFirst(), "src/test/java/example/UnitTests.java", 4);
    }

    @Test
    void countsOnlyStandalonePhaseMarkersAtTheTopLevelOfJUnitTests() throws IOException {
        testSource("org/junit/jupiter/api/Test.java", "package org.junit.jupiter.api; public @interface Test {}");
        testSource("org/junit/jupiter/params/ParameterizedTest.java", """
                package org.junit.jupiter.params;
                public @interface ParameterizedTest {}
                """);
        testSource("example/PhaseTests.java", """
                package example;
                import org.junit.jupiter.api.Test;
                import org.junit.jupiter.params.ParameterizedTest;
                class PhaseTests {
                    @Test @interface Scenario {}
                    @Test void threePhases() {
                        // Given
                        int before = 0, next = 1;
                        // When
                        int actual = before + next;
                        // Then
                        if (actual != 1) throw new AssertionError();
                    }
                    @ParameterizedTest void combined() {
                        // Given
                        int before = 1;
                        // When・Then
                        if (before != 1) throw new AssertionError();
                    }
                    @Scenario void wrongOrder() {
                        // Given
                        // Then
                        // When
                    }
                    @Test void fakeComments() {
                        String banner = \"""
                                // Given
                                // When・Then
                                \""";
                        Runnable callback = () -> {
                            // Given
                            // When・Then
                        };
                        /*
                        // Given
                        // When・Then
                        */
                        callback.run(); // Given
                        // When・Then
                    }
                    void helper() {}
                }
                """);

        CheckResult outcome = result(GIVEN_WHEN_THEN);

        Assertions.assertEquals(Status.FAIL, outcome.status());
        Assertions.assertEquals(2, outcome.findings().size());
        assertLocated(outcome.findings().get(0), "src/test/java/example/PhaseTests.java", 20);
        assertLocated(outcome.findings().get(1), "src/test/java/example/PhaseTests.java", 25);
    }

    @Test
    void recognizesJavaUnicodeCommentDelimitersWithCrLfLineEndings() throws IOException {
        testSource("org/junit/jupiter/api/Test.java", "package org.junit.jupiter.api; public @interface Test {}");
        testSource("example/PhaseTests.java", """
                package example;
                import org.junit.jupiter.api.Test;
                class PhaseTests {
                    @Test void combined() {
                        COMMENT Given
                        int before = 1;
                        COMMENT When・Then
                        if (before != 1) throw new AssertionError();
                    }
                }
                """.replace("COMMENT", "\\u002f\\u002f").replace("\n", "\r\n"));

        CheckResult outcome = result(GIVEN_WHEN_THEN);

        Assertions.assertEquals(Status.PASS, outcome.status(), outcome.toString());
    }

    @Test
    void distinguishesMockMvcCallsFromTesterSetupAndUnrelatedMethods() throws IOException {
        testSource("org/springframework/test/web/servlet/MockMvc.java", """
                package org.springframework.test.web.servlet;
                public final class MockMvc {
                    public Object perform(Object request) { return request; }
                }
                """);
        testSource("org/springframework/test/web/servlet/assertj/MockMvcTester.java", """
                package org.springframework.test.web.servlet.assertj;
                import org.springframework.test.web.servlet.MockMvc;
                public final class MockMvcTester {
                    public static MockMvcTester create(MockMvc mvc) { return new MockMvcTester(); }
                }
                """);
        testSource("example/ControllerTests.java", """
                package example;
                import java.util.function.Function;
                import org.springframework.test.web.servlet.MockMvc;
                import org.springframework.test.web.servlet.assertj.MockMvcTester;
                class ControllerTests {
                    void calls(MockMvc mvc) {
                        MockMvcTester tester = MockMvcTester.create(mvc);
                        perform("unrelated");
                        mvc.perform("request");
                        Function<Object, Object> direct = mvc::perform;
                    }
                    Object perform(Object request) { return request; }
                }
                """);

        CheckResult outcome = result(USE_MOCKMVC_TESTER);

        Assertions.assertEquals(Status.FAIL, outcome.status());
        Assertions.assertEquals(2, outcome.findings().size());
        assertLocated(outcome.findings().get(0), "src/test/java/example/ControllerTests.java", 9);
        assertLocated(outcome.findings().get(1), "src/test/java/example/ControllerTests.java", 10);
    }

    @Test
    void acceptsDataJdbcSqlWithExplicitAndImplicitClasspathResources() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                @DataJdbcTest
                @Sql
                @Sql(scripts = {"relative.sql", "/schema.sql", "classpath:/tables.sql"})
                class RepositoryTests {
                    @Sql void saves() {}
                    @Sql(statements = "INSERT INTO events VALUES ('abc; DROP TABLE events'); /* ; DROP */ INSERT INTO events VALUES ('d''; ALTER')") void loads() {}
                }
                """);
        for (String script : List.of("example/RepositoryTests.sql", "example/RepositoryTests.saves.sql",
                "example/relative.sql", "schema.sql", "tables.sql")) {
            write("fixtures/" + script, "SELECT 1;");
        }

        CheckResult outcome = result(DATA_JDBC_SQL, Map.of("testing.resourceRoots", "fixtures"));

        Assertions.assertEquals(Status.PASS, outcome.status(), outcome.toString());
    }

    @Test
    void resolvesComposedSqlRelativeToTheTestPackage() throws IOException {
        sqlAnnotations();
        testSource("shared/RepositorySlice.java", """
                package shared;
                import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                @DataJdbcTest @Sql("data.sql")
                public @interface RepositorySlice {}
                """);
        testSource("example/RepositoryTests.java", """
                package example;
                import shared.RepositorySlice;
                @RepositorySlice class RepositoryTests {}
                """);
        write("src/main/resources/example/data.sql", "INSERT INTO events VALUES (1);");

        CheckResult outcome = result(DATA_JDBC_SQL);

        Assertions.assertEquals(Status.PASS, outcome.status(), outcome.toString());
    }

    @Test
    void resolvesComposedSqlAliasesIncludingDefaultsAndAnEmptyOverride() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import java.lang.annotation.*;
                import org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest;
                import org.springframework.core.annotation.AliasFor;
                import org.springframework.test.context.jdbc.Sql;
                @Retention(RetentionPolicy.RUNTIME) @Sql("/missing-meta.sql")
                @interface Seed {
                    @AliasFor(annotation=Sql.class, attribute="scripts") String[] paths() default "/default.sql";
                }
                @Retention(RetentionPolicy.RUNTIME) @Sql("/missing-meta.sql")
                @interface LocalScript {
                    @AliasFor(annotation=Sql.class, attribute="value") String[] value() default {};
                }
                @DataJdbcTest class RepositoryTests {
                    @Seed void withDefault() {}
                    @Seed(paths="/chosen.sql") void withValue() {}
                    @LocalScript void withEmptyOverride() {}
                    @LocalScript("/missing-explicit.sql") void missing() {}
                }
                """);
        for (String script : List.of("default.sql", "chosen.sql", "example/RepositoryTests.withEmptyOverride.sql")) {
            write("src/test/resources/" + script, "SELECT 1;");
        }
        CheckResult result = result(DATA_JDBC_SQL);
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().message().endsWith("/missing-explicit.sql"), result.toString());
    }

    @Test
    void rejectsConflictingDefaultsForAliasesToTheSameSqlAttribute() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import java.lang.annotation.*;
                import org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest;
                import org.springframework.core.annotation.AliasFor;
                import org.springframework.test.context.jdbc.Sql;
                @Retention(RetentionPolicy.RUNTIME) @Sql
                @interface Seed {
                    @AliasFor(annotation=Sql.class, attribute="scripts") String[] first() default "/one.sql";
                    @AliasFor(annotation=Sql.class, attribute="value") String[] second() default "/two.sql";
                }
                @DataJdbcTest @Seed class RepositoryTests {}
                """);
        CheckResult result = result(DATA_JDBC_SQL);
        Assertions.assertEquals(Status.ERROR, result.status(), result.toString());
        Assertions.assertTrue(result.reason().contains("AliasFor"), result.toString());
    }

    @Test
    void detectsDdlUsingInheritedAndLocallyOverriddenSqlStatementSeparators() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                import org.springframework.test.context.jdbc.SqlConfig;
                @SqlConfig(separator="@@", commentPrefixes="##")
                class FixtureConfig {}
                @SqlConfig(separator="%%") interface SharedSql {}
                @DataJdbcTest class RepositoryTests extends FixtureConfig {
                    @Sql(statements="INSERT INTO events VALUES (1) @@ CREATE TABLE scratch (id INTEGER)")
                    void inheritedSeparator() {}
                    @Sql(statements="INSERT INTO events VALUES (1); ALTER TABLE events ADD COLUMN note VARCHAR",
                            config=@SqlConfig(separator=";"))
                    void localSeparator() {}
                    @Sql(statements="INSERT INTO events VALUES ('@@ CREATE TABLE example') @@ ## ignore @@ DROP\\n"
                            + "INSERT INTO events VALUES (2)")
                    void textAndComment() {}
                }
                @DataJdbcTest class InterfaceTests implements SharedSql {
                    @Sql(statements="INSERT INTO events VALUES (1) %% TRUNCATE TABLE events")
                    void interfaceSeparator() {}
                }
                """);
        CheckResult result = result(DATA_JDBC_SQL);
        Assertions.assertEquals(3, result.findings().size(), result.toString());
        List<String> messages = result.findings().stream().map(CheckResult.Finding::message).toList();
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("CREATE")), result.toString());
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("ALTER")), result.toString());
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("TRUNCATE")), result.toString());
    }

    @Test
    void evaluatesInheritedSqlAgainstTheConcreteTestPackageAndDefaultScript() throws IOException {
        sqlAnnotations();
        testSource("shared/BaseFixtures.java", """
                package shared;
                import org.springframework.test.context.jdbc.Sql;
                @Sql("seed.sql")
                @Sql("/missing.sql")
                @Sql(statements="CREATE TABLE scratch (id INTEGER)")
                public abstract class BaseFixtures {}
                """);
        testSource("shared/BaseDefault.java", """
                package shared;
                import org.springframework.test.context.jdbc.Sql;
                @Sql public abstract class BaseDefault {}
                """);
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.test.autoconfigure.data.jdbc.DataJdbcTest;
                @DataJdbcTest class RepositoryTests extends shared.BaseFixtures {}
                @DataJdbcTest class DefaultTests extends shared.BaseDefault {}
                """);
        write("src/test/resources/example/seed.sql", "INSERT INTO events VALUES (1);");
        write("src/test/resources/example/DefaultTests.sql", "INSERT INTO events VALUES (1);");

        CheckResult result = result(DATA_JDBC_SQL);
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(2, result.findings().size(), result.toString());
        List<String> messages = result.findings().stream().map(CheckResult.Finding::message).toList();
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("/missing.sql")), result.toString());
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("CREATE")), result.toString());
        Assertions.assertTrue(messages.stream().allMatch(message -> message.contains("shared.BaseFixtures")), result.toString());
        Assertions.assertEquals(2, result.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
        for (CheckResult.Finding finding : result.findings()) {
            assertLocated(finding, "src/test/java/example/RepositoryTests.java", 3);
        }
    }

    @Test
    void resolvesNearestSqlAndSqlGroupSeparatelyAndIgnoresInterfaceDeclarations() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                @Sql("/shadowed.sql") abstract class Base {}
                @Sql("/present.sql") @Sql("/missing-from-group.sql") abstract class Group {}
                @Sql("/ignored-interface.sql") interface Ignored {}
                @DataJdbcTest @Sql("/present.sql") class Replaced extends Base implements Ignored {}
                @DataJdbcTest @Sql("/present.sql") class RetainedGroup extends Group {}
                """);
        write("src/test/resources/present.sql", "SELECT 1;");

        CheckResult result = result(DATA_JDBC_SQL);
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().message().endsWith("/missing-from-group.sql"), result.toString());
        assertLocated(result.findings().getFirst(), "src/test/java/example/RepositoryTests.java", 8);
    }

    @Test
    void inheritedDdlFingerprintChangesWhenTheParentSqlChanges() throws IOException {
        sqlAnnotations();
        String parent = """
                package shared;
                import org.springframework.test.context.jdbc.Sql;
                @Sql(statements="CREATE TABLE %s (id INTEGER)")
                public abstract class Base {}
                """;
        testSource("shared/Base.java", parent.formatted("initial_table"));
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
                @DataJdbcTest class RepositoryTests extends shared.Base {}
                """);
        CheckResult.Finding before = result(DATA_JDBC_SQL).findings().getFirst();
        write("src/test/java/shared/Base.java", parent.formatted("updated_table"));
        CheckResult.Finding after = result(DATA_JDBC_SQL).findings().getFirst();

        Assertions.assertEquals(before.target(), after.target());
        Assertions.assertNotEquals(before.fingerprint(), after.fingerprint());
    }

    @Test
    void reportsMissingResourcesAndInlineDdlInComposedDataJdbcTests() throws IOException {
        sqlAnnotations();
        testSource("example/RepositoryTests.java", """
                package example;
                import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                import org.springframework.test.context.jdbc.SqlGroup;
                @DataJdbcTest @interface RepositorySlice {}
                @RepositorySlice class RepositoryTests {
                    @SqlGroup({@Sql("/missing.sql"), @Sql("/missing.sql"),
                            @Sql(statements = "INSERT INTO events VALUES (1); -- setup\\nDROP TABLE events")})
                    void loads() {}
                }
                class OtherTests {
                    @Sql("/other.sql") void ignored() {}
                }
                """);

        CheckResult outcome = result(DATA_JDBC_SQL);

        Assertions.assertEquals(Status.FAIL, outcome.status(), outcome.toString());
        Assertions.assertEquals(3, outcome.findings().size());
        for (CheckResult.Finding finding : outcome.findings()) {
            assertLocated(finding, "src/test/java/example/RepositoryTests.java", 7);
        }
        List<String> messages = outcome.findings().stream().map(CheckResult.Finding::message).toList();
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.contains("/missing.sql")));
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.contains("DROP")));
        Assertions.assertEquals(3, outcome.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
    }

    @Test
    void skipsStructureCommentsWithoutDisablingOtherTestingRules() throws IOException {
        testSource("org/junit/jupiter/api/Test.java", "package org.junit.jupiter.api; public @interface Test {}\n");
        testSource("org/mockito/InjectMocks.java", "package org.mockito; public @interface InjectMocks {}\n");
        testSource("example/UnitTests.java", """
                package example;
                import org.junit.jupiter.api.Test;
                import org.mockito.InjectMocks;
                class UnitTests {
                    @InjectMocks Object collaborator;
                    @Test void checksTheResult() {}
                }
                """);
        Assertions.assertEquals(Status.FAIL, result(GIVEN_WHEN_THEN).status());

        List<CheckResult> checks = results(Map.of(), Set.of(GIVEN_WHEN_THEN));
        Assertions.assertTrue(checks.stream().anyMatch(result -> result.rule().id().equals(GIVEN_WHEN_THEN)
                && result.status() == Status.SKIPPED && result.reason().equals("disabledRules")));
        Assertions.assertTrue(checks.stream().anyMatch(result -> result.rule().id().equals(NO_INJECT_MOCKS)
                && result.status() == Status.FAIL));
    }

    @Test
    void distinguishesNoTargetsFromBrokenTypeResolution() throws IOException {
        Assertions.assertTrue(results(Map.of()).stream().allMatch(result -> result.status() == Status.SKIPPED));

        sqlAnnotations();
        testSource("example/Helper.java", """
                package example;
                import org.springframework.boot.data.jdbc.test.autoconfigure.DataJdbcTest;
                import org.springframework.test.context.jdbc.Sql;
                @DataJdbcTest class Helper { void noFixtures() {} }
                class Other { @Sql("/irrelevant.sql") void helper() {} }
                """);
        Assertions.assertEquals(Status.SKIPPED, result(GIVEN_WHEN_THEN).status());
        Assertions.assertEquals(Status.SKIPPED, result(DATA_JDBC_SQL).status());
        Assertions.assertEquals(Status.PASS, result(NO_INJECT_MOCKS).status());
        Assertions.assertEquals(Status.PASS, result(USE_MOCKMVC_TESTER).status());

        testSource("example/Broken.java", "package example; class Broken { Missing dependency; }");
        Assertions.assertTrue(results(Map.of()).stream().allMatch(result -> result.status() == Status.ERROR));
    }

    private static void assertLocated(CheckResult.Finding finding, String file, int line) {
        Assertions.assertEquals(file, finding.file());
        Assertions.assertEquals(line, finding.line());
        Assertions.assertTrue(finding.column() > 0);
        Assertions.assertNotNull(finding.target());
        Assertions.assertNotNull(finding.fingerprint());
    }

    private void sqlAnnotations() throws IOException {
        testSource("org/springframework/core/annotation/AliasFor.java", """
                package org.springframework.core.annotation;
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                public @interface AliasFor {
                    Class<? extends java.lang.annotation.Annotation> annotation() default java.lang.annotation.Annotation.class;
                    String attribute() default "";
                    String value() default "";
                }
                """);
        for (String boot : List.of("org.springframework.boot.test.autoconfigure.data.jdbc",
                "org.springframework.boot.data.jdbc.test.autoconfigure")) {
            testSource(boot.replace('.', '/') + "/DataJdbcTest.java", "package " + boot + "; public @interface DataJdbcTest {}");
        }
        testSource("org/springframework/test/context/jdbc/Sql.java", """
                package org.springframework.test.context.jdbc;
                import java.lang.annotation.*;
                import org.springframework.core.annotation.AliasFor;
                @Inherited
                @Retention(RetentionPolicy.RUNTIME)
                @Repeatable(SqlGroup.class)
                public @interface Sql {
                    @AliasFor("scripts") String[] value() default {};
                    @AliasFor("value") String[] scripts() default {};
                    String[] statements() default {};
                    SqlConfig config() default @SqlConfig;
                }
                """);
        testSource("org/springframework/test/context/jdbc/SqlConfig.java", """
                package org.springframework.test.context.jdbc;
                @java.lang.annotation.Inherited
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                public @interface SqlConfig {
                    String separator() default "";
                    String commentPrefix() default "";
                    String[] commentPrefixes() default {};
                    String blockCommentStartDelimiter() default "";
                    String blockCommentEndDelimiter() default "";
                }
                """);
        testSource("org/springframework/test/context/jdbc/SqlGroup.java", """
                package org.springframework.test.context.jdbc;
                @java.lang.annotation.Inherited
                @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                public @interface SqlGroup { Sql[] value(); }
                """);
    }

    private CheckResult result(String rule) {
        return result(rule, Map.of());
    }

    private CheckResult result(String rule, Map<String, String> settings) {
        return results(settings).stream().filter(result -> result.rule().id().equals(rule)).findFirst().orElseThrow();
    }

    private List<CheckResult> results(Map<String, String> settings) {
        return results(settings, Set.of());
    }

    private List<CheckResult> results(Map<String, String> settings, Set<String> disabled) {
        StaticRuleSet.JavaInput javaInput = new StaticRuleSet.JavaInput(StandardCharsets.UTF_8, List.of(
                new StaticRuleSet.SourceSet(mainSources, List.of()), new StaticRuleSet.SourceSet(testSources, List.of())));
        return TestingRules.SET.evaluate(new StaticRuleSet.Inputs(base, base.resolve("target/classes"), List.of(),
                List.of(), "example", () -> javaInput, settings), disabled);
    }

    private void testSource(String name, String body) throws IOException {
        testSources.add(write("src/test/java/" + name, body));
    }

    private Path write(String name, String body) throws IOException {
        Path path = base.resolve(name);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, body);
    }
}
