package io.github.netakiryosuke.harness.rules.sql;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class JavaSqlScannerTest {
    @TempDir Path directory;

    @Test
    void foldsAdditiveSqlConstantsWithJavaNumericPromotion() throws IOException {
        Path jdbc = directory.resolve("JdbcClient.java");
        Files.writeString(jdbc, """
                package org.springframework.jdbc.core.simple;
                public interface JdbcClient { void sql(String query); }
                """);
        Path application = directory.resolve("Queries.java");
        Files.writeString(application, """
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
        JavaSqlScanner.Scan result = JavaSqlScanner.scan(directory, List.of(jdbc, application), List.of(),
                StandardCharsets.UTF_8, List.of());
        assertEquals(List.of("SELECT 21", "SELECT -2147483648", "SELECT 2147483648", "SELECT 66", "SELECT 3.5"),
                result.statements().stream().map(JavaSqlScanner.Statement::sql).toList());
        assertEquals(1, result.errors().size(), result.toString());
    }
}
