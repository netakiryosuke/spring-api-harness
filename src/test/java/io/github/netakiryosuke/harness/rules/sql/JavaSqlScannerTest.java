package io.github.netakiryosuke.harness.rules.sql;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class JavaSqlScannerTest {
    @TempDir Path directory;

    @Test
    void resolvesSourcesInANamedModuleWithoutSql() throws IOException {
        Path module = Files.writeString(directory.resolve("module-info.java"), "module example { requires java.sql; }");
        Path source = Files.writeString(directory.resolve("Client.java"),
                "package example; class Client { java.sql.Connection connection; }");
        StaticRuleSet.SourceSet sources = new StaticRuleSet.SourceSet(List.of(module, source), List.of("--release", "17"));
        JavaSqlScanner.Scan result = JavaSqlScanner.scan(directory, directory.resolve("classes"), sources,
                StandardCharsets.UTF_8);
        Assertions.assertTrue(result.errors().isEmpty(), result.errors().toString());
        Assertions.assertTrue(result.statements().isEmpty());
    }

    @Test
    void fingerprintsTheSqlCallAndDialectIndependentlyOfItsJavaLine() throws IOException {
        String source = """
                import org.springframework.jdbc.core.simple.JdbcClient;
                class Queries {
                    static final String SQL = "SELECT * FROM orders";
                    void run(JdbcClient client) { client.sql(SQL); }
                }
                """;
        CheckResult.Finding original = wildcard(source, "postgres");
        CheckResult.Finding moved = wildcard(source.replace("client.sql", "\r\n  client.sql"), "postgres");
        Assertions.assertNotNull(original.fingerprint());
        Assertions.assertNotEquals(original.line(), moved.line());
        Assertions.assertEquals(original.target(), moved.target());
        Assertions.assertEquals(original.fingerprint(), moved.fingerprint());
        Assertions.assertNotEquals(original.fingerprint(), wildcard(source, "mysql").fingerprint());
        for (String changed : List.of(source.replace("orders", "products"), source.replace("run", "find"))) {
            Assertions.assertNotEquals(original.fingerprint(), wildcard(changed, "postgres").fingerprint());
        }
    }

    private CheckResult.Finding wildcard(String source, String dialect) throws IOException {
        Rule rule = RuleCatalog.byId("sql.no-select-wildcard");
        return scan(source).statements().getFirst().finding(rule, dialect, 1, "1:8 *", rule.description());
    }

    @Test
    void bindsIdenticalSqlToEachNamedQueryAnnotation() throws IOException {
        String source = """
                package jakarta.persistence;
                @interface NamedNativeQuery { String name(); String query(); Class<?> resultClass(); }
                @interface NamedNativeQueries { NamedNativeQuery[] value(); }
                @NamedNativeQueries({
                    @NamedNativeQuery(name = "first", query = "SELECT * FROM orders", resultClass = String.class),
                    @NamedNativeQuery(name = "second", query = "SELECT * FROM orders", resultClass = String.class)
                })
                class Queries {}
                """;
        List<String> original = fingerprints(source);
        Assertions.assertEquals(2, original.size());
        Assertions.assertNotNull(original.getFirst());
        Assertions.assertNotNull(original.getLast());
        Assertions.assertNotEquals(original.getFirst(), original.getLast());
        Assertions.assertEquals(original, fingerprints("\r\n" + source.replace("\n", "\r\n")));
        Assertions.assertEquals(List.of(original.getFirst(), original.getFirst()), fingerprints(source.replace("second", "first")));
        for (String changed : List.of(source.replace("first", "other"), source.replaceFirst("String\\.class", "Long.class"))) {
            List<String> updated = fingerprints(changed);
            Assertions.assertNotEquals(original.getFirst(), updated.getFirst());
            Assertions.assertEquals(original.getLast(), updated.getLast());
        }
    }

    private List<String> fingerprints(String source) throws IOException {
        Rule rule = RuleCatalog.byId("sql.no-select-wildcard");
        JavaSqlScanner.Scan scan = scan(source);
        Assertions.assertTrue(scan.errors().isEmpty(), scan.errors().toString());
        return scan.statements().stream()
                .map(statement -> statement.finding(rule, "postgres", 1, "1:8 *", rule.description()).fingerprint()).toList();
    }

    @Test
    void foldsAdditiveSqlConstantsWithJavaNumericPromotion() throws IOException {
        JavaSqlScanner.Scan result = scan("""
                import org.springframework.jdbc.core.simple.JdbcClient;
                class Queries {
                    void run(JdbcClient client, int runtime) {
                        client.sql("SELECT " + (20 + 1));
                        client.sql("SELECT " + (2147483647 + 1));
                        client.sql("SELECT " + (2147483647 + 1L));
                        client.sql("SELECT " + ('A' + 1));
                        client.sql("SELECT " + (1.5F + 2));
                        client.sql("SELECT " + runtime);
                    }
                }
                """);
        Assertions.assertEquals(List.of("SELECT 21", "SELECT -2147483648", "SELECT 2147483648", "SELECT 66", "SELECT 3.5"),
                result.statements().stream().map(JavaSqlScanner.Statement::sql).toList());
        Assertions.assertEquals(1, result.errors().size(), result.toString());
    }

    @Test
    void appliesLocalVariableAssignmentConversionsBeforeSqlConcatenation() throws IOException {
        JavaSqlScanner.Scan result = scan("""
                import org.springframework.jdbc.core.simple.JdbcClient;
                class Queries {
                    void run(JdbcClient client) {
                        long offset = 2147483647;
                        float approximate = 16777217;
                        double widened = approximate;
                        char separator = 65;
                        Character boxedSeparator = 66;
                        Object stored = boxedSeparator;
                        final long fixed = 2147483647;
                        long reassigned = 10;
                        reassigned = 20;
                        client.sql("SELECT " + (offset + 1));
                        client.sql("SELECT " + (widened + 0.0d));
                        client.sql("SELECT '" + separator + stored + "'");
                        client.sql("SELECT " + (fixed + 1));
                        client.sql("SELECT " + reassigned);
                    }
                }
                """);

        Assertions.assertEquals(List.of("SELECT 2147483648", "SELECT 1.6777216E7", "SELECT 'AB'", "SELECT 2147483648"),
                result.statements().stream().map(JavaSqlScanner.Statement::sql).toList());
        Assertions.assertEquals(1, result.errors().size(), result.toString());
    }

    private JavaSqlScanner.Scan scan(String source) throws IOException {
        Path jdbc = Files.writeString(directory.resolve("JdbcClient.java"), """
                package org.springframework.jdbc.core.simple;
                public interface JdbcClient { void sql(String query); }
                """);
        Path application = Files.writeString(directory.resolve("Queries.java"), source);
        StaticRuleSet.SourceSet sources = new StaticRuleSet.SourceSet(List.of(jdbc, application), List.of());
        return JavaSqlScanner.scan(directory, directory.resolve("classes"), sources, StandardCharsets.UTF_8);
    }
}
