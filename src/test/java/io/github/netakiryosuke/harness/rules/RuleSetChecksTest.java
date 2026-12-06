package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.ddd.DomainRules;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.layered.LayeredRules;
import io.github.netakiryosuke.harness.rules.spring.SpringRules;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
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
                    void leakingResource() throws Exception { java.io.InputStream input = Files.newInputStream(Path.of("x")); if (input != null) input.read(); }
                    void withTry() throws Exception { java.io.InputStream input = Files.newInputStream(Path.of("x")); try (input) { input.read(); } }
                    java.io.InputStream withReturn() throws Exception { java.io.InputStream input = Files.newInputStream(Path.of("x")); return input; }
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
        assertEquals(1, runs.get("java.close-resource").findings().size());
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
                            example.domain.entity.Order findByName(String name);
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
                            public example.domain.entity.Order findByName(String name) { return new example.domain.entity.Order(); }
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
    void dddUsesJpaIdPlacementToCheckOnlyThePersistentSide() throws Exception {
        List<Path> sources = List.of(
                annotation("jakarta.persistence.Entity", ""),
                annotation("jakarta.persistence.Id", ""),
                annotation("jakarta.persistence.Enumerated", "EnumType value() default EnumType.ORDINAL;"),
                file("jakarta/persistence/EnumType.java", "package jakarta.persistence; public enum EnumType { STRING, ORDINAL }"),
                file("example/domain/entity/Order.java", """
                        package example.domain.entity;
                        import jakarta.persistence.*;
                        @Entity class Order {
                            State state;
                            @Id public long getId() { return 1; }
                            @Enumerated(EnumType.STRING) public State getState() { return state; }
                            public State getPrevious() { return state; }
                        }
                        enum State { OPEN }
                        @interface EntityMarker {}
                        """));
        Map<String, CheckResult> runs = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "string"), List.of());
        assertEquals("PASS", runs.get("ddd.domain-model").status());
        CheckResult result = runs.get("ddd.enum-persistence");
        assertEquals(1, result.findings().size(), result.toString());
        assertTrue(result.findings().getFirst().target().contains("getPrevious"), result.toString());
    }

    @Test
    void dddRecognizesExplicitlyDisabledConversion() throws Exception {
        List<Path> sources = List.of(
                annotation("jakarta.persistence.Entity", ""),
                annotation("jakarta.persistence.Convert", "boolean disableConversion() default false;"),
                file("example/domain/entity/Order.java", """
                        package example.domain.entity;
                        import jakarta.persistence.*;
                        @Entity class Order {
                            @Convert(disableConversion = true) State disabled;
                            @Convert State enabled;
                        }
                        enum State { OPEN }
                        """));
        CheckResult converter = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "converter"), List.of())
                .get("ddd.enum-persistence");
        assertEquals(1, converter.findings().size(), converter.toString());
        assertEquals(4, converter.findings().getFirst().line(), converter.toString());
        CheckResult ordinal = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "ordinal"), List.of())
                .get("ddd.enum-persistence");
        assertEquals(1, ordinal.findings().size(), ordinal.toString());
        assertEquals(5, ordinal.findings().getFirst().line(), ordinal.toString());
    }

    @Test
    void layeredAllowsOnlyConfiguredApplicationPortsAndContractsFromInfrastructure() throws Exception {
        List<Path> sources = List.of(
                file("example/application/gateway/Port.java", "package example.application.gateway; public interface Port {}"),
                file("example/application/contract/Reply.java", "package example.application.contract; public record Reply() {}"),
                file("example/application/Service.java", "package example.application; public class Service {}"),
                file("example/infrastructure/Adapter.java", """
                        package example.infrastructure;
                        class Adapter implements example.application.gateway.Port {
                            example.application.contract.Reply reply;
                            example.application.Service service;
                        }
                        """));
        List<String> arguments = new ArrayList<>(List.of("-d", base.resolve("classes").toString()));
        sources.stream().map(Path::toString).forEach(arguments::add);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
        Map<String, CheckResult> runs = run(LayeredRules.SET, sources, Map.of(
                "ddd.ports", "example.application.gateway",
                "ddd.portContracts", "example.application.contract",
                "layered.applicationDtoPackages", "example.application.contract"), List.of());
        CheckResult result = runs.get("layered.direction");
        assertEquals(1, result.findings().size(), result.toString());
        assertTrue(result.findings().getFirst().message().contains("example.application.Service"), result.toString());
        assertEquals("PASS", runs.get("layered.application-contract").status());
    }

    @Test
    void springDistinguishesPublicUseCasesFromPrivateHelpersAndExternalPorts() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                file("org/springframework/transaction/annotation/Transactional.java", """
                        package org.springframework.transaction.annotation;
                        @java.lang.annotation.Inherited public @interface Transactional {}
                        """),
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
                        @Transactional class TransactionalBase {}
                        @Component class InheritedService extends TransactionalBase {
                            Repo repo;
                            public void inheritedUpdate() { repo.save(); }
                            @Transactional public final void finalUpdate() { repo.save(); }
                        }
                        interface Update { void update(); }
                        @Component class InterfaceService implements Update {
                            Repo repo;
                            @Transactional public final void update() { repo.save(); }
                        }
                        class Client { void save() {} }
                        """));
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of(), List.of());
        List<CheckResult.Finding> findings = runs.get("spring.transaction-boundary").findings();
        assertEquals(1, findings.size(), runs.toString());
        assertTrue(findings.getFirst().target().contains("unguarded"), findings.toString());
        CheckResult proxy = runs.get("spring.proxy-boundary");
        assertEquals(1, proxy.findings().size(), proxy.toString());
        assertTrue(proxy.findings().getFirst().target().contains("finalUpdate"), proxy.toString());
        assertEquals("PASS", run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"), List.of())
                .get("spring.proxy-boundary").status());
    }

    @Test
    void springRequiresValidForConstraintsDeclaredByTheRequestParent() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.PostMapping", ""),
                annotation("org.springframework.web.bind.annotation.RequestBody", ""),
                annotation("jakarta.validation.Valid", ""),
                annotation("jakarta.validation.Constraint", ""),
                file("example/presentation/OrderController.java", """
                        package example.presentation;
                        import org.springframework.web.bind.annotation.*;
                        @RestController class OrderController {
                            @PostMapping void unchecked(@RequestBody Request request) {}
                            @PostMapping void checked(@RequestBody @jakarta.validation.Valid Request request) {}
                        }
                        @jakarta.validation.Constraint @interface NotBlank {}
                        class BaseRequest { @NotBlank String name; }
                        class Request extends BaseRequest {}
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of(), List.of()).get("spring.rest-input");
        assertEquals(1, result.findings().size(), result.toString());
        assertTrue(result.findings().getFirst().target().contains("unchecked"), result.toString());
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
