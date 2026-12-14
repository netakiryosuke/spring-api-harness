package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class JdbcUpdateCountCheckTest extends RuleSetTestSupport {
    @Test
    void reportsDiscardedDmlCountsForJdbcClientAndOperations() throws Exception {
        List<Path> sources = List.of(
                file("org/springframework/jdbc/support/KeyHolder.java",
                        "package org.springframework.jdbc.support; public interface KeyHolder {}"),
                file("org/springframework/jdbc/core/simple/JdbcClient.java", """
                        package org.springframework.jdbc.core.simple;
                        public interface JdbcClient {
                            StatementSpec sql(String sql);
                            interface StatementSpec {
                                StatementSpec param(Object value);
                                int update();
                                int update(org.springframework.jdbc.support.KeyHolder keys);
                            }
                        }
                        """),
                file("org/springframework/jdbc/core/JdbcOperations.java", """
                        package org.springframework.jdbc.core;
                        public interface JdbcOperations {
                            int update(String sql, Object... args);
                            int[] batchUpdate(String sql);
                        }
                        """),
                file("org/springframework/jdbc/core/namedparam/NamedParameterJdbcOperations.java", """
                        package org.springframework.jdbc.core.namedparam;
                        public interface NamedParameterJdbcOperations {
                            int update(String sql, Object args);
                            int update(String sql, Object args, org.springframework.jdbc.support.KeyHolder keys);
                        }
                        """),
                file("example/Store.java", """
                        package example;
                        class Store {
                            static final String INSERT = "INSERT INTO orders VALUES (?)";
                            org.springframework.jdbc.core.simple.JdbcClient client;
                            org.springframework.jdbc.core.JdbcOperations jdbc;
                            org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations named;
                            int save(int id, String sql, org.springframework.jdbc.support.KeyHolder keys) {
                                client.sql(" delete FROM orders WHERE id = ?").param(id).update();
                                jdbc.update(INSERT, id);
                                named.update("UPDATE orders SET state = :state", id);
                                client.sql(INSERT).update(keys);
                                named.update(INSERT, id, keys);
                                jdbc.batchUpdate(INSERT);
                                jdbc.update("CREATE TABLE orders (id int)");
                                client.sql(sql).update();
                                jdbc.update(sql);
                                update(INSERT);
                                int rows = jdbc.update(INSERT, id);
                                return client.sql(INSERT).param(id).update();
                            }
                            int update(String sql) { return 1; }
                        }
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of()).get("spring.jdbc-update-count");
        Assertions.assertEquals(CheckResult.Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(8, 9, 10), result.findings().stream().map(CheckResult.Finding::line).toList());
        Assertions.assertTrue(result.findings().stream().allMatch(finding -> finding.fingerprint() != null));
    }
}
