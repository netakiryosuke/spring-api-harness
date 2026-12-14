package io.github.netakiryosuke.harness.rules.java;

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
import java.util.List;
import java.util.Set;

class JavaImportRulesTest {
    @TempDir Path base;

    @Test
    void rejectsSingleAndWildcardStaticImportsButKeepsOrdinaryImports() throws IOException {
        Path sample = source("Sample.java", """
                import java.util.*;
                import static java.util.Collections.emptyList;
                import static java.lang.Math.*;
                class Sample {
                    List<String> values = emptyList();
                    String text = "import static java.lang.Math.min;";
                    double limit = PI;
                }
                """);
        CheckResult result = check(JavaRules.SET, "java.no-static-import", "8", sample);
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of("java.util.Collections.emptyList", "java.lang.Math.*"),
                result.findings().stream().map(CheckResult.Finding::target).toList());
        Assertions.assertEquals(List.of(2, 3), result.findings().stream().map(CheckResult.Finding::line).toList());
        assertLocated(result);
    }

    @Test
    void findsRemovableQualifiersInTypesAnnotationsAndCalls() throws IOException {
        Path sample = source("Sample.java", """
                import java.util.*;
                class Sample {
                    java.io.File file;
                    java.util.Map.Entry<java.lang.String, Integer> entry;
                    List<String> list = java.util.Collections.emptyList();
                    Class<?> type = java.time.Instant.class;
                    @java.lang.Override public String toString() { return "java.util.Map"; }
                    void inferred() { var stamp = type.getName(); }
                }
                """);
        CheckResult result = check(JavaQualityRules.SET, "java.unnecessary-qualified-type", "21", sample);
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of("java.io.File", "java.util.Map", "java.lang.String", "java.util.Collections",
                        "java.time.Instant", "java.lang.Override"),
                result.findings().stream().map(finding -> finding.message().split(" ")[0]).toList());
        assertLocated(result);
    }

    @Test
    void keepsQualifiersThatDisambiguateNames() throws IOException {
        Path sample = source("Sample.java", """
                import java.util.Date;
                import java.util.function.Predicate;
                class Parent {
                    static class Map {}
                    Object Collections;
                }
                class Sample<List> extends Parent {
                    Date creationDate;
                    java.sql.Date billingDate;
                    java.util.Map.Entry<String, Integer> entry;
                    java.util.List<String> labels;
                    void useLocalType() {
                        class Vector {}
                        Vector local = new Vector();
                        java.util.Vector<String> vector = null;
                    }
                    Object useInheritedField() { return java.util.Collections.emptyList(); }
                    Predicate<Object> useLocalVariable() {
                        Object Objects = null;
                        return java.util.Objects::isNull;
                    }
                }
                """);
        CheckResult result = check(JavaQualityRules.SET, "java.unnecessary-qualified-type", "8", sample);
        Assertions.assertEquals(Status.PASS, result.status(), result.toString());
    }

    @Test
    void keepsAnUnqualifiedTypeBroughtIntoScopeByProjectWildcardImport() throws IOException {
        Path projectDate = source("example/Date.java", "package example; public class Date {}\n");
        Path sample = source("Sample.java", """
                import example.*;
                class Sample {
                    Date inProject;
                    java.util.Date fromLibrary;
                }
                """);
        CheckResult result = check(JavaQualityRules.SET, "java.unnecessary-qualified-type", "8", projectDate, sample);
        Assertions.assertEquals(Status.PASS, result.status(), result.toString());
    }

    @Test
    void checksLocalTypeConflictsOnlyWhereTheTypeIsInScope() throws IOException {
        Path sample = source("Sample.java", """
                class Sample {
                    java.util.Date field;
                    void example() {
                        class Date {}
                        Date local = new Date();
                        java.util.Date needsQualifier;
                    }
                }
                """);
        assertQualifiedTypeLines(sample, 2);
    }

    @Test
    void explicitTypeImportShadowsWildcardTypeButNotAnImportedVariable() throws IOException {
        Path constants = source("fixture/Constants.java", """
                package fixture;
                public class Constants { public static final Object Date = new Object(); }
                """);
        Path sample = source("Sample.java", """
                import java.util.Date;
                import java.sql.*;
                import java.util.function.ToLongFunction;
                import static fixture.Constants.*;
                class Sample {
                    java.util.Date field;
                    ToLongFunction<String> parser = java.util.Date::parse;
                }
                """);
        assertQualifiedTypeLines(List.of(constants, sample), 6);
    }

    @Test
    void checksMembersInRecordHeadersAndClassBodiesButNotInOwnExtendsClause() throws IOException {
        Path sample = source("Sample.java", """
                class Sample extends java.util.ArrayList<String> {
                    static class ArrayList {}
                    java.util.ArrayList<String> needsQualifier;
                }
                record Arguments(java.util.HashMap<String, String> value) {
                    static class HashMap {}
                }
                class Outer {
                    static class LinkedList {}
                    static class Nested extends java.util.LinkedList<String> {}
                }
                """);
        assertQualifiedTypeLines(sample, 1);
    }

    @Test
    void allowsShorteningConstructorReferencesDespiteSameNamedVariables() throws IOException {
        Path sample = source("Sample.java", """
                import java.util.function.Supplier;
                class Sample {
                    Supplier<?> factory() {
                        Object ArrayList = null;
                        return java.util.ArrayList::new;
                    }
                    Supplier<?> clock() {
                        Object Instant = null;
                        return java.time.Instant::now;
                    }
                }
                """);
        assertQualifiedTypeLines(sample, 5);
    }

    private void assertQualifiedTypeLines(Path sample, Integer... lines) {
        assertQualifiedTypeLines(List.of(sample), lines);
    }

    private void assertQualifiedTypeLines(List<Path> sources, Integer... lines) {
        CheckResult result = check(JavaQualityRules.SET, "java.unnecessary-qualified-type", "21",
                sources.toArray(Path[]::new));
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(lines), result.findings().stream().map(CheckResult.Finding::line).toList(),
                result.toString());
        assertLocated(result);
    }

    private static void assertLocated(CheckResult result) {
        Assertions.assertTrue(result.findings().stream()
                .allMatch(finding -> finding.line() > 0 && finding.column() > 0 && finding.fingerprint() != null));
    }

    private CheckResult check(StaticRuleSet set, String id, String release, Path... sources) {
        List<Path> files = List.of(sources);
        StaticRuleSet.Inputs input = new StaticRuleSet.Inputs(base, base.resolve("classes"), List.of(base), files, null,
                () -> new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                        List.of(new StaticRuleSet.SourceSet(files, List.of("--release", release)))));
        return set.evaluate(input, Set.of()).stream().filter(result -> result.rule().id().equals(id)).findFirst().orElseThrow();
    }

    private Path source(String name, String source) throws IOException {
        Path file = base.resolve(name);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, source);
    }
}
