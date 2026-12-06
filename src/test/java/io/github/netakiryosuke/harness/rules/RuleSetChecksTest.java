package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.ddd.DomainRules;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.spring.SpringRules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleSetChecksTest {
    @TempDir Path base;

    @Test
    void javaQualityDistinguishesTypedCallsAndReportsIndividualViolations() throws Exception {
        Path source = file("example/Client.java", """
                package example;
                import java.util.Optional;
                import java.util.List;
                import java.util.Map;
                import java.util.ArrayList;
                import java.nio.file.Files;
                import java.nio.file.Path;
                class Client {
                    Optional<String> field = null;
                    static java.text.SimpleDateFormat formatter = new java.text.SimpleDateFormat();
                    Map<ArrayList<String>, Integer> keys;
                    List<String> empty() { return null; }
                    String optional(Optional<String> input) { return input.get(); }
                    boolean compare(String name) { return "fixed" == name; }
                    String multiline() { return "a\\n" + "b"; }
                    void leakingResource() throws Exception { java.io.InputStream input = Files.newInputStream(Path.of("x")); input.read(); }
                    void cause() {
                        try { throw new IllegalArgumentException(); }
                        catch (RuntimeException e) { throw new IllegalStateException(e.getMessage()); }
                    }
                    @SuppressWarnings("java.value-comparison") void suppression() {}
                }
                """);
        Map<String, CheckResult> runs = run(JavaQualityRules.SET, List.of(source), Map.of(), List.of("--release", "21"));
        assertEquals(8, runs.size());
        for (CheckResult result : runs.values()) {
            assertEquals("FAIL", result.status(), result.toString());
            assertTrue(result.findings().stream().allMatch(finding -> finding.line() > 0 && finding.fingerprint() != null));
        }
    }

    @Test
    void textBlockRuleSkipsJava8Source() throws Exception {
        Path source = file("Legacy.java", "class Legacy { String words() { return \"a\\n\" + \"b\"; } }");
        Map<String, CheckResult> runs = run(JavaQualityRules.SET, List.of(source), Map.of(), List.of("--release", "8"));
        assertEquals("SKIPPED", runs.get("java.text-block").status());
        assertFalse(runs.values().stream().anyMatch(result -> result.status().equals("ERROR")));
    }

    @Test
    void dddReportsConfiguredRolesAndKeepsPortContracts() throws Exception {
        List<Path> sources = List.of(
                file("example/domain/entity/Order.java", "package example.domain.entity; public class Order {}"),
                file("example/domain/valueobject/Name.java", "package example.domain.valueobject; public record Name(String value) {}"),
                file("example/domain/repository/OrderRepo.java", """
                        package example.domain.repository;
                        public interface OrderRepo {
                            void approveOrders();
                            int countByName(String name);
                            java.util.Optional<String> findById(String id);
                        }
                        """),
                file("example/application/gateway/Remote.java", """
                        package example.application.gateway;
                        public interface Remote { java.net.http.HttpRequest outgoing(); }
                        """),
                file("example/application/Service.java", """
                        package example.application;
                        public class Service implements example.domain.repository.OrderRepo {
                            public void approveOrders() {}
                            public int countByName(String name) { return 0; }
                            public java.util.Optional<String> findById(String id) { return java.util.Optional.empty(); }
                            java.time.LocalDateTime current() { return java.time.LocalDateTime.now(); }
                            void time(java.time.Clock clock) { java.time.LocalDateTime.now(clock); }
                        }
                        """),
                file("example/application/gateway/contract/Reply.java", """
                        package example.application.gateway.contract;
                        public record Reply(String value) {}
                        """));
        Map<String, CheckResult> runs = run(DomainRules.SET, sources, Map.of("ddd.ports", "example.application.gateway",
                "ddd.portContracts", "example.application.gateway.contract"), List.of());
        assertEquals(1, runs.get("ddd.domain-model").findings().size(), runs.toString());
        assertEquals(1, runs.get("ddd.port-and-repository-placement").findings().size(), runs.toString());
        assertEquals(2, runs.get("ddd.repository-signature").findings().size(), runs.toString());
        assertEquals(1, runs.get("ddd.independent-contract").findings().size(), runs.toString());
        assertEquals(1, runs.get("ddd.clock").findings().size(), runs.toString());
    }

    @Test
    void springDistinguishesPublicUseCasesFromPrivateHelpersAndExternalPorts() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/domain/repository/Repo.java", "package example.domain.repository; public interface Repo { void save(); }"),
                file("example/application/Service.java", """
                        package example.application;
                        import org.springframework.stereotype.Component;
                        import org.springframework.transaction.annotation.Transactional;
                        import example.domain.repository.Repo;
                        @Component class Service {
                            Repo repo;
                            @Transactional public void update() { helper(); }
                            public void unguarded() { helper(); }
                            public void external() { new Client().save(); }
                            private void helper() { repo.save(); }
                        }
                        class Client { void save() {} }
                        """));
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of(), List.of());
        List<CheckResult.Finding> findings = runs.get("spring.transaction-boundary").findings();
        assertEquals(1, findings.size(), runs.toString());
        assertTrue(findings.getFirst().target().contains("unguarded"), findings.toString());
        assertEquals("PASS", runs.get("spring.proxy-boundary").status());
    }

    @Test
    void springUsesFullMappingAndRecognizesEnvironmentReceiver() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.RequestMapping", "String[] value() default {};"),
                file("org/springframework/core/env/PropertyResolver.java",
                        "package org.springframework.core.env; public interface PropertyResolver { String getProperty(String key); }"),
                file("org/springframework/core/env/Environment.java",
                        "package org.springframework.core.env; public interface Environment extends PropertyResolver {}"),
                file("example/presentation/OrderController.java", """
                        package example.presentation;
                        import org.springframework.web.bind.annotation.*;
                        import org.springframework.core.env.Environment;
                        @RestController @RequestMapping("/Bad") class OrderController {
                            Environment environment;
                            @GetMapping("/orders") Reply list() { return new Reply(environment.getProperty("app.setting")); }
                        }
                        record Reply(String value) {}
                        """));
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"), List.of());
        for (String id : List.of("spring.http-method-name", "spring.rest-path", "spring.rest-domain-contract",
                "spring.structured-properties")) {
            assertEquals("FAIL", runs.get(id).status(), runs.toString());
        }
    }

    @Test
    void springRejectsCircularReferencesInPropertiesAndFlowYaml() throws Exception {
        file("src/main/resources/application.properties", "spring.main.allow-circular-references=true");
        file("src/main/resources/application-dev.yml", "spring: { main: { allow-circular-references: true } }");
        Map<String, CheckResult> runs = run(SpringRules.SET, List.of(), Map.of(), List.of());
        assertEquals(2, runs.get("spring.no-circular-references").findings().size());
    }

    private Path annotation(String type, String methods) throws Exception {
        int dot = type.lastIndexOf('.');
        String name = type.substring(dot + 1);
        return file(type.replace('.', '/') + ".java", "package " + type.substring(0, dot)
                + "; public @interface " + name + " {" + methods + "}");
    }

    private Path file(String path, String source) throws Exception {
        Path file = base.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, source);
        return file;
    }

    private Map<String, CheckResult> run(StaticRuleSet set, List<Path> files, Map<String, String> settings, List<String> options) {
        StaticRuleSet.Inputs input = new StaticRuleSet.Inputs(base, base.resolve("classes"), List.of(base), new ArrayList<>(files),
                "example", () -> new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                List.of(new StaticRuleSet.SourceSet(files, options))), settings);
        return set.evaluate(input, Set.of()).stream().collect(Collectors.toMap(result -> result.rule().id(), result -> result));
    }
}
