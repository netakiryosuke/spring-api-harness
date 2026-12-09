package io.github.netakiryosuke.harness.rules.sql;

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
        return JavaSqlScanner.scan(directory, List.of(jdbc, application), List.of(), StandardCharsets.UTF_8, List.of());
    }
}
