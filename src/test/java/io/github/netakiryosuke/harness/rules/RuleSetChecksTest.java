package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.ddd.DomainRules;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.layered.LayeredRules;
import io.github.netakiryosuke.harness.rules.spring.SpringRules;
import org.junit.jupiter.api.Assertions;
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
        Assertions.assertEquals(9, runs.size());
        for (CheckResult result : runs.values()) {
            Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
            Assertions.assertTrue(result.findings().stream().allMatch(finding -> finding.line() > 0 && finding.fingerprint() != null));
        }
        Assertions.assertEquals(1, runs.get("java.close-resource").findings().size());
    }

    @Test
    void textBlockRuleSkipsJava8Source() throws Exception {
        Path source = file("Legacy.java", "class Legacy { String words() { return \"a\\n\" + \"b\"; } }");
        Map<String, CheckResult> runs = run(JavaQualityRules.SET, List.of(source), Map.of(), List.of("--release", "8"));
        Assertions.assertEquals(Status.SKIPPED, runs.get("java.text-block").status());
        Assertions.assertFalse(runs.values().stream().anyMatch(result -> result.status() == Status.ERROR));
    }

    @Test
    void textBlockRuleOnlyChecksSourceSetsKnownToSupportTheSyntax() throws Exception {
        Path main = file("Legacy.java", "class Legacy { String message = \"a\\nb\"; }");
        Path test = file("Modern.java", "class Modern { String message = \"c\\nd\"; }");
        List<StaticRuleSet.SourceSet> groups = List.of(
                new StaticRuleSet.SourceSet(List.of(main), List.of()),
                new StaticRuleSet.SourceSet(List.of(test), List.of("--release", "17")));
        StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(base, base.resolve("classes"), List.of(base),
                List.of(main), "example", () -> new StaticRuleSet.JavaInput(StandardCharsets.UTF_8, groups));
        CheckResult result = JavaQualityRules.SET.evaluate(inputs, Set.of()).stream()
                .filter(check -> check.rule().id().equals("java.text-block")).findFirst().orElseThrow();
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of("Modern.java"), result.findings().stream().map(CheckResult.Finding::file).toList());
    }

    @Test
    void invalidStorageIsReportedOnlyByTheEnumRule() throws Exception {
        Path source = file("example/Order.java", "package example; class Order {}");
        Map<String, CheckResult> runs = run(DomainRules.SET, List.of(source),
                Map.of("ddd.enumStorage", "unsupported"), List.of());
        Assertions.assertEquals(Status.ERROR, runs.get("ddd.enum-persistence").status());
        Assertions.assertEquals(Status.PASS, runs.get("ddd.domain-model").status());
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
        Assertions.assertEquals(1, runs.get("ddd.domain-model").findings().size(), runs.toString());
        Assertions.assertEquals(1, runs.get("ddd.port-and-repository-placement").findings().size(), runs.toString());
        Assertions.assertEquals(2, runs.get("ddd.repository-signature").findings().size(), runs.toString());
        Assertions.assertEquals(1, runs.get("ddd.independent-contract").findings().size(), runs.toString());
        Assertions.assertEquals(1, runs.get("ddd.clock").findings().size(), runs.toString());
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
        Assertions.assertEquals(Status.PASS, runs.get("ddd.domain-model").status());
        CheckResult result = runs.get("ddd.enum-persistence");
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().target().contains("getPrevious"), result.toString());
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
        Assertions.assertEquals(1, converter.findings().size(), converter.toString());
        Assertions.assertEquals(4, converter.findings().getFirst().line(), converter.toString());
        CheckResult ordinal = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "ordinal"), List.of())
                .get("ddd.enum-persistence");
        Assertions.assertEquals(1, ordinal.findings().size(), ordinal.toString());
        Assertions.assertEquals(5, ordinal.findings().getFirst().line(), ordinal.toString());
    }

    @Test
    void dddRejectsJdbcTypesInBusinessContracts() throws Exception {
        List<Path> sources = List.of(
                file("example/application/port/Storage.java", """
                        package example.application.port;
                        interface Storage {
                            java.sql.Connection connection();
                            void configure(java.util.Optional<? extends javax.sql.DataSource> source);
                            java.time.Instant recordedAt();
                        }
                        """),
                file("example/domain/repository/Users.java", """
                        package example.domain.repository;
                        interface Users {
                            javax.sql.DataSource[] sources();
                        }
                        """));
        CheckResult result = run(DomainRules.SET, sources, Map.of(), List.of()).get("ddd.independent-contract");
        Assertions.assertEquals(3, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().stream().noneMatch(finding -> finding.target().contains("recordedAt")), result.toString());
    }

    @Test
    void dddAllowsDerivedDeletionCollectionsAndPrivateInheritedProperties() throws Exception {
        List<Path> sources = List.of(
                file("org/springframework/data/repository/Repository.java", """
                        package org.springframework.data.repository;
                        public interface Repository<T, ID> {}
                        """),
                annotation("org.springframework.data.repository.RepositoryDefinition",
                        "Class<?> domainClass(); Class<?> idClass();"),
                file("example/domain/entity/User.java", """
                        package example.domain.entity;
                        class BaseUser { private String label; }
                        public class User extends BaseUser { private String lastname; }
                        """),
                file("example/domain/entity/OtherUser.java", "package example.domain.entity; public class OtherUser {}"),
                file("example/infrastructure/SpringUsers.java", """
                        package example.infrastructure;
                        import java.util.List;
                        import example.domain.entity.User;
                        import org.springframework.data.repository.Repository;
                        interface SpringUsers extends Repository<User, Long> {
                            List<User> removeByLastname(String value);
                            List<User> findByLabel(String value);
                            long deleteByLabel(String value);
                            List<String> removeByLabel(String value);
                            List<User> findByUnknown(String value);
                        }
                        """),
                file("example/domain/repository/Users.java", """
                        package example.domain.repository;
                        import java.util.List;
                        import example.domain.entity.User;
                        import example.domain.entity.OtherUser;
                        import org.springframework.data.repository.RepositoryDefinition;
                        interface Users { List<User> removeByLastname(String value); }
                        @RepositoryDefinition(domainClass=User.class, idClass=Long.class)
                        interface DefinedUsers {
                            List<User> removeByLastname(String value);
                            List<OtherUser> removeByLabel(String value);
                        }
                        """));
        CheckResult result = run(DomainRules.SET, sources, Map.of(), List.of()).get("ddd.repository-signature");
        List<String> targets = result.findings().stream().map(CheckResult.Finding::target).toList();
        Assertions.assertEquals(3, targets.size(), result.toString());
        Assertions.assertTrue(targets.stream().anyMatch(target -> target.contains("SpringUsers#removeByLabel(")), result.toString());
        Assertions.assertTrue(targets.stream().anyMatch(target -> target.contains("DefinedUsers#removeByLabel(")), result.toString());
        Assertions.assertTrue(targets.stream().anyMatch(target -> target.contains("findByUnknown(")), result.toString());
    }

    @Test
    void dddChecksEnumPersistenceAndAllowsClassesForMappedSuperclasses() throws Exception {
        List<Path> sources = List.of(
                annotation("jakarta.persistence.Entity", ""),
                annotation("jakarta.persistence.Id", ""),
                annotation("jakarta.persistence.MappedSuperclass", ""),
                annotation("jakarta.persistence.Enumerated", "EnumType value() default EnumType.ORDINAL;"),
                file("jakarta/persistence/EnumType.java", "package jakarta.persistence; public enum EnumType { STRING, ORDINAL }"),
                file("example/domain/entity/Order.java", """
                        package example.domain.entity;
                        import jakarta.persistence.*;
                        @MappedSuperclass abstract class Base {
                            @Enumerated(EnumType.ORDINAL) State oldState;
                            @Enumerated(EnumType.STRING) State state;
                        }
                        @Entity class Order extends Base { @Id Long id; }
                        @MappedSuperclass abstract class PropertyBase {
                            private State internalCache;
                        }
                        @Entity class PropertyEntity extends PropertyBase { @Id Long getId() { return 1L; } }
                        enum State { OPEN }
                        """));
        Map<String, CheckResult> results = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "string"), List.of());
        Assertions.assertEquals(Status.PASS, results.get("ddd.domain-model").status(), results.toString());
        CheckResult persistence = results.get("ddd.enum-persistence");
        Assertions.assertEquals(1, persistence.findings().size(), persistence.toString());
        Assertions.assertEquals(4, persistence.findings().getFirst().line(), persistence.toString());
    }

    @Test
    void layeredRequiresFourSourceBackedLayersOnlyWhenEnabled() throws Exception {
        Path domain = file("example/domain/model/Order.java", "package example.domain.model; record Order() {}");
        Path application = file("example/application/UseCase.java", "package example.application; class UseCase {}");
        Path metadata = file("example/presentation/package-info.java", "@Deprecated package example.presentation;");
        Path controller = file("example/presentation/http/Controller.java", "package example.presentation.http; class Controller {}");
        Path adapter = file("example/infrastructure/Adapter.java", "package example.infrastructure; class Adapter {}");
        List<Path> complete = List.of(domain, application, metadata, controller, adapter);
        List<String> arguments = new ArrayList<>(List.of("-d", base.resolve("classes").toString()));
        complete.stream().map(Path::toString).forEach(arguments::add);
        Assertions.assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));

        String ruleId = "layered.four-layers";
        String option = "layered.requireFourLayers";
        List<Path> incomplete = List.of(domain, application, metadata);
        Assertions.assertEquals(Status.SKIPPED, run(LayeredRules.SET, incomplete, Map.of(), List.of()).get(ruleId).status());
        Assertions.assertEquals(Status.ERROR, run(LayeredRules.SET, complete, Map.of(option, "yes"), List.of()).get(ruleId).status());
        Assertions.assertEquals(Status.PASS, run(LayeredRules.SET, complete, Map.of(option, "true"), List.of()).get(ruleId).status());

        CheckResult missing = run(LayeredRules.SET, incomplete, Map.of(option, "true"), List.of()).get(ruleId);
        Assertions.assertEquals(Status.FAIL, missing.status(), missing.toString());
        Assertions.assertEquals(Set.of("example.presentation", "example.infrastructure"),
                missing.findings().stream().map(CheckResult.Finding::target).collect(Collectors.toSet()));
        Assertions.assertEquals(2, missing.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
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
        Assertions.assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
        Map<String, CheckResult> runs = run(LayeredRules.SET, sources, Map.of(
                "ddd.ports", "example.application.gateway",
                "ddd.portContracts", "example.application.contract",
                "layered.applicationDtoPackages", "example.application.contract"), List.of());
        CheckResult result = runs.get("layered.direction");
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().message().contains("example.application.Service"), result.toString());
        Assertions.assertEquals(Status.PASS, runs.get("layered.application-contract").status());
    }

    @Test
    void layeredFindsApplicationDtosAndCommandsOutsideDedicatedPackages() throws Exception {
        List<Path> sources = List.of(
                file("example/application/CreateOrderCommand.java", """
                        package example.application;
                        record CreateOrderCommand() {}
                        record OrderDto() {}
                        class CustomerDTO {}
                        class CommandHandler {}
                        class DtoMapper {}
                        """),
                file("example/application/usecase/ShipOrderCommand.java",
                        "package example.application.usecase; record ShipOrderCommand() {}"),
                file("example/application/payload/Payload.java", """
                        package example.application.payload;
                        record Payload() {}
                        record PayloadDto() {}
                        """),
                file("example/application/port/contract/PortCommand.java",
                        "package example.application.port.contract; record PortCommand() {}"),
                file("example/application/integration/PortDto.java",
                        "package example.application.integration; record PortDto() {}"),
                file("example/domain/DomainDto.java", "package example.domain; record DomainDto() {}"),
                file("example/presentation/ApiDto.java", "package example.presentation; record ApiDto() {}"));
        List<String> arguments = new ArrayList<>(List.of("-d", base.resolve("classes").toString()));
        sources.stream().map(Path::toString).forEach(arguments::add);
        Assertions.assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
        CheckResult result = run(LayeredRules.SET, sources, Map.of(
                "ddd.portContracts", "example.application.integration",
                "layered.applicationDtoPackages", "example.application.payload"), List.of()).get("layered.application-contract");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(6, result.findings().size(), result.toString());
        Set<String> names = result.findings().stream().map(CheckResult.Finding::message).collect(Collectors.toSet());
        for (String name : List.of("CreateOrderCommand", "OrderDto", "CustomerDTO", "ShipOrderCommand", "Payload", "PayloadDto")) {
            Assertions.assertTrue(names.stream().anyMatch(message -> message.endsWith("." + name)), names.toString());
        }
        Assertions.assertTrue(result.rule().waivable());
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
        Assertions.assertEquals(1, findings.size(), runs.toString());
        Assertions.assertTrue(findings.getFirst().target().contains("unguarded"), findings.toString());
        CheckResult proxy = runs.get("spring.proxy-boundary");
        Assertions.assertEquals(1, proxy.findings().size(), proxy.toString());
        Assertions.assertTrue(proxy.findings().getFirst().target().contains("finalUpdate"), proxy.toString());
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"), List.of())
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
                        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                        @jakarta.validation.Constraint @interface NotBlank {}
                        class BaseRequest { @NotBlank String name; }
                        class Request extends BaseRequest {}
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of(), List.of()).get("spring.rest-input");
        Assertions.assertEquals(1, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().target().contains("unchecked"), result.toString());
    }

    @Test
    void springRequiresActualConstraintsOnRequestBodyObjectsAndChecksActivationSeparately() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.PostMapping", ""),
                annotation("org.springframework.web.bind.annotation.RequestBody", ""),
                annotation("org.springframework.validation.annotation.Validated", ""),
                annotation("jakarta.validation.Constraint", ""),
                file("jakarta/validation/Valid.java", """
                        package jakarta.validation;
                        import java.lang.annotation.*;
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE_USE })
                        public @interface Valid {}
                        """),
                file("example/presentation/OrderController.java", """
                        package example.presentation;
                        import java.lang.annotation.*;
                        import java.util.List;
                        import java.util.Map;
                        import jakarta.validation.Valid;
                        import org.springframework.validation.annotation.Validated;
                        import org.springframework.web.bind.annotation.*;
                        @RestController class OrderController implements Api {
                            @PostMapping void empty(@RequestBody @Valid Empty input) {}
                            @PostMapping void loop(@RequestBody @Valid Loop input) {}
                            @PostMapping void notCascaded(@RequestBody @Valid NotCascaded input) {}
                            @PostMapping void keyNotCascaded(@RequestBody @Valid KeyNotCascaded input) {}
                            @PostMapping void wrapperNotCascaded(@RequestBody @Valid WrapperNotCascaded input) {}
                            @PostMapping void undeclared(@RequestBody Direct input) {}
                            @PostMapping void nested(@RequestBody @Validated Cascaded input) {}
                            @PostMapping void mapValues(@RequestBody @Valid MapValues input) {}
                            @PostMapping void mapKeys(@RequestBody @Valid MapKeys input) {}
                            @PostMapping void elements(@RequestBody @Valid Elements input) {}
                            @PostMapping void noActivationForElements(@RequestBody Elements input) {}
                            @PostMapping void raw(@RequestBody String input) {}
                            void unrelated(Empty input) {}
                        }
                        interface Api {
                            @PostMapping default void inherited(@RequestBody Empty input) {}
                        }
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target({ ElementType.FIELD, ElementType.TYPE_USE })
                        @jakarta.validation.Constraint @interface NotBlank {}
                        record Empty(String id) {}
                        record Loop(@Valid Loop child) {}
                        record NotCascaded(Direct child) {}
                        record KeyNotCascaded(@Valid Map<Direct, String> items) {}
                        record WrapperNotCascaded(@Valid Wrapper<Direct> wrapper) {}
                        record Wrapper<T>(T child) {}
                        record Direct(@NotBlank String id) {}
                        record Cascaded(List<@Valid Direct> items) {}
                        record MapValues(@Valid Map<String, Direct> items) {}
                        record MapKeys(Map<@Valid Direct, String> items) {}
                        record Elements(List<@NotBlank String> values) {}
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of(), List.of());
        CheckResult bodies = results.get("spring.request-body-constraints");
        Assertions.assertEquals(Status.FAIL, bodies.status(), bodies.toString());
        Assertions.assertTrue(bodies.rule().waivable());
        Assertions.assertEquals(6, bodies.findings().size(), bodies.toString());
        for (String method : List.of("empty(", "loop(", "notCascaded(", "keyNotCascaded(", "wrapperNotCascaded(", "inherited(")) {
            Assertions.assertTrue(bodies.findings().stream().anyMatch(finding -> finding.target().contains(method)
                    || finding.message().contains(method)), bodies.toString());
        }
        Assertions.assertEquals(6, bodies.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());

        CheckResult activation = results.get("spring.rest-input");
        Assertions.assertEquals(2, activation.findings().size(), activation.toString());
        for (String method : List.of("undeclared(", "noActivationForElements(")) {
            Assertions.assertTrue(activation.findings().stream().anyMatch(finding -> finding.target().contains(method)), activation.toString());
        }
    }

    @Test
    void springFollowsMultilevelCascadesAndTerminatesRecursiveTypes() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.PostMapping", ""),
                annotation("org.springframework.web.bind.annotation.RequestBody", ""),
                annotation("jakarta.validation.Valid", ""),
                annotation("jakarta.validation.Constraint", ""),
                file("example/presentation/Controller.java", """
                        package example.presentation;
                        import jakarta.validation.Valid;
                        import java.lang.annotation.*;
                        import java.util.List;
                        import org.springframework.web.bind.annotation.*;
                        @RestController class Controller {
                            @PostMapping void nestedHolders(@RequestBody @Valid Holder<Holder<Payload>> input) {}
                            @PostMapping void nestedHoldersWithoutValid(@RequestBody Holder<Holder<Payload>> input) {}
                            @PostMapping void nestedLists(@RequestBody @Valid Root input) {}
                            @PostMapping void nestedListsWithoutValid(@RequestBody Root input) {}
                            @PostMapping void recursive(@RequestBody @Valid Holder<Recursive> input) {}
                            @PostMapping void expanding(@RequestBody @Valid Expanding<String> input) {}
                        }
                        @Retention(RetentionPolicy.RUNTIME)
                        @jakarta.validation.Constraint @interface NotNull {}
                        record Payload(@NotNull String name) {}
                        record Holder<T>(@Valid T child) {}
                        record Root(@Valid List<Child> children) {}
                        record Child(@Valid List<Payload> leaves) {}
                        record Recursive(@Valid Holder<Recursive> child) {}
                        record Expanding<T>(@Valid Expanding<List<T>> child) {}
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of(), List.of());
        CheckResult bodies = results.get("spring.request-body-constraints");
        Assertions.assertEquals(Status.FAIL, bodies.status(), bodies.toString());
        Assertions.assertEquals(2, bodies.findings().size(), bodies.toString());
        for (String method : List.of("recursive(", "expanding(")) {
            Assertions.assertTrue(bodies.findings().stream().anyMatch(finding -> finding.target().contains(method)), bodies.toString());
        }

        CheckResult activation = results.get("spring.rest-input");
        Assertions.assertEquals(Status.FAIL, activation.status(), activation.toString());
        Assertions.assertEquals(2, activation.findings().size(), activation.toString());
        for (String method : List.of("nestedHoldersWithoutValid(", "nestedListsWithoutValid(")) {
            Assertions.assertTrue(activation.findings().stream().anyMatch(finding -> finding.target().contains(method)), activation.toString());
        }
    }

    @Test
    void springCountsOnlyRuntimeConstraintAnnotationsAndContainers() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.PostMapping", ""),
                annotation("org.springframework.web.bind.annotation.RequestBody", ""),
                annotation("jakarta.validation.Valid", ""),
                annotation("jakarta.validation.Constraint", ""),
                file("example/presentation/Controller.java", """
                        package example.presentation;
                        import jakarta.validation.Valid;
                        import java.lang.annotation.*;
                        import org.springframework.web.bind.annotation.*;
                        @RestController class Controller {
                            @PostMapping void classRetention(@RequestBody Hidden input) {}
                            @PostMapping void unmarkedComposition(@RequestBody Unmarked input) {}
                            @PostMapping void runtimeContainer(@RequestBody @Valid Visible input) {}
                            @PostMapping void markedComposition(@RequestBody @Valid Marked input) {}
                        }
                        @Retention(RetentionPolicy.RUNTIME)
                        @jakarta.validation.Constraint @interface NotNull {}
                        @Retention(RetentionPolicy.CLASS)
                        @Target(ElementType.FIELD)
                        @interface HiddenContainer { NotNull[] value(); }
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.FIELD)
                        @interface VisibleContainer { NotNull[] value() default { @NotNull }; }
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.FIELD)
                        @NotNull @interface Label {}
                        @Retention(RetentionPolicy.RUNTIME)
                        @Target(ElementType.FIELD)
                        @NotNull @jakarta.validation.Constraint @interface Composed {}
                        record Hidden(@HiddenContainer({ @NotNull }) String label) {}
                        record Unmarked(@Label String label) {}
                        record Visible(@VisibleContainer String label) {}
                        record Marked(@Composed String label) {}
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of(), List.of());
        CheckResult bodies = results.get("spring.request-body-constraints");
        Assertions.assertEquals(Status.FAIL, bodies.status(), bodies.toString());
        Assertions.assertEquals(2, bodies.findings().size(), bodies.toString());
        for (String method : List.of("classRetention(", "unmarkedComposition(")) {
            Assertions.assertTrue(bodies.findings().stream().anyMatch(finding -> finding.target().contains(method)), bodies.toString());
        }
        Assertions.assertEquals(Status.PASS, results.get("spring.rest-input").status(), results.toString());
    }

    @Test
    void springChecksInheritedSelfCallsAndWritesThroughSourceVisibleHelpers() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/domain/repository/Repo.java", "package example.domain.repository; public interface Repo { void save(); }"),
                file("example/application/Base.java", """
                        package example.application;
                        import org.springframework.transaction.annotation.Transactional;
                        class Base {
                            example.domain.repository.Repo repo;
                            @Transactional public void advised() {}
                            protected void write() { repo.save(); }
                        }
                        """),
                file("example/application/Svc.java", """
                        package example.application;
                        import org.springframework.stereotype.Component;
                        @Component class Svc extends Base {
                            public void implicitThis() { advised(); }
                            public void explicitThis() { this.advised(); }
                            public void callSuper() { super.advised(); }
                            public void other(Base other) { other.advised(); other.write(); }
                            public void unguarded() { write(); }
                        }
                        """));
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of(), List.of());
        List<CheckResult.Finding> proxy = runs.get("spring.proxy-boundary").findings();
        Assertions.assertEquals(3, proxy.size(), proxy.toString());
        Assertions.assertTrue(proxy.stream().noneMatch(finding -> finding.target().contains("other")), proxy.toString());
        List<CheckResult.Finding> transaction = runs.get("spring.transaction-boundary").findings();
        Assertions.assertEquals(1, transaction.size(), transaction.toString());
        Assertions.assertTrue(transaction.getFirst().target().contains("unguarded"), transaction.toString());
    }

    @Test
    void springHonorsAdviceOnTheOverriddenInterfaceMethod() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/domain/repository/Repo.java", "package example.domain.repository; public interface Repo { void save(); }"),
                file("example/application/Service.java", """
                        package example.application;
                        import org.springframework.stereotype.Component;
                        import org.springframework.transaction.annotation.Transactional;
                        interface Port<T> { @Transactional void update(T value); }
                        @Component class Service implements Port<String> {
                            example.domain.repository.Repo repo;
                            public void update(String value) { repo.save(); }
                            public void update(Integer value) {}
                            public void invokeAdviceDirectly() { update("value"); }
                            public void invokeOverload() { update(1); }
                        }
                        """));
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of(), List.of());
        for (String rule : List.of("spring.transaction-boundary", "spring.proxy-boundary")) {
            List<CheckResult.Finding> findings = runs.get(rule).findings();
            Assertions.assertEquals(1, findings.size(), runs.toString());
            Assertions.assertTrue(findings.getFirst().target().contains("invokeAdviceDirectly"), findings.toString());
        }
    }

    @Test
    void springFollowsOnlyKnownSynchronousCallbacksForDatabaseWrites() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/domain/repository/Repo.java",
                        "package example.domain.repository; public interface Repo { void save(String value); }"),
                file("example/application/Service.java", """
                        package example.application;
                        import java.util.*;
                        import java.util.concurrent.CompletableFuture;
                        import org.springframework.stereotype.Component;
                        import org.springframework.transaction.annotation.Transactional;
                        @Component class Service {
                            example.domain.repository.Repo repo;
                            public void byReference(List<String> items) { items.forEach(repo::save); }
                            public void byLambda(List<String> items) { items.forEach(item -> repo.save(item)); }
                            public void byMap(Map<String, String> items) { items.forEach((key, value) -> repo.save(value)); }
                            public void byHelper(List<String> items) { items.forEach(this::saveItem); }
                            @Transactional public void guarded(List<String> items) { items.forEach(repo::save); }
                            public void deferred(String item) { CompletableFuture.runAsync(() -> repo.save(item)); }
                            private void saveItem(String item) { repo.save(item); }
                        }
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of(), List.of()).get("spring.transaction-boundary");
        Assertions.assertEquals(4, result.findings().size(), result.toString());
        for (String name : List.of("byReference", "byLambda", "byMap", "byHelper")) {
            Assertions.assertTrue(result.findings().stream().anyMatch(finding -> finding.target().contains(name)), result.toString());
        }
    }

    @Test
    void inheritedAdviceUsesTheConcreteFinalBeanAndItsInterfaces() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/application/Services.java", """
                        package example.application;
                        import org.springframework.stereotype.Component;
                        import org.springframework.transaction.annotation.Transactional;
                        interface Port { void update(); }
                        class Base {
                            @Transactional public void update() {}
                            public void plain() {}
                        }
                        @Component final class Service extends Base implements Port {}
                        @Component final class Standalone extends Base {}
                        @Component class NonFinal extends Base {}
                        interface DefaultPort { @Transactional default void save() {} }
                        @Component final class DefaultService implements DefaultPort {}
                        class PlainBase { public void plain() {} }
                        @Component @Transactional final class PlainService extends PlainBase {}
                        @Component final class OverrideService extends Base implements Port {
                            @Override public void update() {}
                        }
                        """));
        String id = "spring.proxy-boundary";
        List<CheckResult.Finding> classProxy = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "true"), List.of()).get(id).findings();
        Assertions.assertEquals(4, classProxy.size(), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().anyMatch(f -> f.target().contains(".Service @")
                && f.message().contains("update()")), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().anyMatch(f -> f.target().contains(".DefaultService @")
                && f.message().contains("save()")), classProxy.toString());
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "false"), List.of()).get(id).findings();
        Assertions.assertEquals(1, jdk.size(), jdk.toString());
        Assertions.assertTrue(jdk.getFirst().target().contains("Standalone"));
        Assertions.assertTrue(run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"), List.of())
                .get(id).findings().isEmpty());
    }

    @Test
    void springBootClassProxyAndJdkProxyCheckFinalMethodsAgainstTheActualInterfaceSignature() throws Exception {
        List<Path> sources = List.of(
                file("org/springframework/boot/SpringApplication.java",
                        "package org.springframework.boot; public class SpringApplication {}"),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/application/Svc.java", """
                        package example.application;
                        import org.springframework.transaction.annotation.Transactional;
                        interface Port<T> { void change(T input); }
                        interface PublicPort extends Port<String> {}
                        class Svc implements PublicPort, java.io.Serializable {
                            @Transactional public final void change(String input) {}
                            @Transactional public final void change(Integer input) {}
                            @Transactional public final void markerOnly() {}
                        }
                        """));
        String id = "spring.proxy-boundary";
        Assertions.assertEquals(3, run(SpringRules.SET, sources, Map.of(), List.of()).get(id).findings().size());
        file("src/main/resources/application.properties", """
                spring.aop.proxy-target-class=true
                #---
                spring.aop.proxy-target-class=false
                """);
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources, Map.of(), List.of()).get(id).findings();
        Assertions.assertEquals(2, jdk.size(), jdk.toString());
        Assertions.assertTrue(jdk.stream().noneMatch(finding -> finding.target().contains("java.lang.String")), jdk.toString());
        file("src/main/resources/application.properties", "spring.aop.proxy-target-class=${CLASS_PROXY:false}");
        Assertions.assertEquals(2, run(SpringRules.SET, sources, Map.of(), List.of()).get(id).findings().size());
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"), List.of()).get(id).status());
    }

    @Test
    void finalClassesNeedAnExposedInterfaceMethodAndAnInterfaceProxy() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/application/Services.java", """
                        package example.application;
                        import org.springframework.transaction.annotation.Transactional;
                        interface Port { void update(); }
                        final class Service implements Port {
                            @Transactional public void update() {}
                            public void plain() {}
                        }
                        @Transactional final class Standalone {
                            public void write() {}
                        }
                        """));
        String id = "spring.proxy-boundary";
        List<CheckResult.Finding> classProxy = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "true"), List.of()).get(id).findings();
        Assertions.assertEquals(2, classProxy.size(), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().allMatch(finding -> finding.message().contains("finalクラス")));
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "false"), List.of()).get(id).findings();
        Assertions.assertEquals(1, jdk.size());
        Assertions.assertTrue(jdk.getFirst().target().contains("write"));
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources,
                Map.of("spring.adviceMode", "aspectj"), List.of()).get(id).status());
    }

    @Test
    void typedSpringPropertiesAllowClassesAndKeepConfiguredFieldChecks() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.boot.context.properties.ConfigurationProperties", """
                        String value() default "";
                        String prefix() default "";
                        """),
                file("org/springframework/util/unit/DataSize.java",
                        "package org.springframework.util.unit; public final class DataSize {}"),
                file("example/OrderProperties.java", """
                        package example;
                        import java.time.Duration;
                        import org.springframework.boot.context.properties.ConfigurationProperties;
                        import org.springframework.util.unit.DataSize;
                        @ConfigurationProperties("orders")
                        class OrderProperties {
                            Duration timeout;
                            DataSize uploadLimit;
                        }
                        @ConfigurationProperties(prefix = "legacyPrefix")
                        record LegacyProperties(Duration timeout, DataSize uploadLimit) {}
                        @ConfigurationProperties("other")
                        class UntypedProperties {
                            String timeout;
                            long uploadLimit;
                        }
                        """));
        String id = "spring.structured-properties";
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of(), List.of()).get(id).status());

        CheckResult typed = run(SpringRules.SET, sources,
                Map.of("spring.durationProperties", "delay, timeout", "spring.sizeProperties", "quota, uploadLimit"), List.of()).get(id);
        Assertions.assertEquals(Status.FAIL, typed.status());
        Assertions.assertEquals(Set.of(14, 15),
                typed.findings().stream().map(CheckResult.Finding::line).collect(Collectors.toSet()), typed.toString());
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
            Assertions.assertEquals(Status.FAIL, runs.get(id).status(), runs.toString());
        }
    }

    @Test
    void springResolvesComposedMappingsAndSpringAliasesAcrossAnnotationLevels() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.core.annotation.AliasFor", """
                        Class<? extends java.lang.annotation.Annotation> annotation() default java.lang.annotation.Annotation.class;
                        String attribute() default "";
                        String value() default "";
                        """),
                file("org/springframework/web/bind/annotation/RequestMapping.java", """
                        package org.springframework.web.bind.annotation;
                        import org.springframework.core.annotation.AliasFor;
                        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                        public @interface RequestMapping {
                            @AliasFor("path") String[] value() default {};
                            @AliasFor("value") String[] path() default {};
                        }
                        """),
                file("org/springframework/web/bind/annotation/GetMapping.java", """
                        package org.springframework.web.bind.annotation;
                        import org.springframework.core.annotation.AliasFor;
                        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                        @RequestMapping public @interface GetMapping {
                            @AliasFor(annotation=RequestMapping.class, attribute="value") String[] value() default {};
                            @AliasFor(annotation=RequestMapping.class, attribute="path") String[] path() default {};
                        }
                        """),
                file("example/presentation/OrderController.java", """
                        package example.presentation;
                        import java.lang.annotation.*;
                        import org.springframework.core.annotation.AliasFor;
                        import org.springframework.web.bind.annotation.*;
                        @Retention(RetentionPolicy.RUNTIME) @RequestMapping("/Bad")
                        @interface FixedPrefix {}
                        @Retention(RetentionPolicy.CLASS) @RequestMapping("/CompileOnly")
                        @interface CompileOnly {}
                        @Retention(RetentionPolicy.RUNTIME) @RequestMapping("/Overridden")
                        @interface Prefix {
                            @AliasFor(annotation=RequestMapping.class, attribute="path") String[] api() default "/clean";
                        }
                        @Retention(RetentionPolicy.RUNTIME) @GetMapping
                        @interface Orders {
                            @AliasFor(annotation=GetMapping.class, attribute="path") String[] route() default "/orders";
                        }
                        @RestController @FixedPrefix class Fixed {
                            @GetMapping("/orders") void get() {}
                        }
                        @RestController @Prefix @CompileOnly class Dynamic {
                            @Orders void get() {}
                            @Orders(route="/BadMethod") void bad() {}
                        }
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"), List.of())
                .get("spring.rest-path");
        List<String> messages = result.findings().stream().map(CheckResult.Finding::message).toList();
        Assertions.assertEquals(2, messages.size(), result.toString());
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("/Bad/orders")), result.toString());
        Assertions.assertTrue(messages.stream().anyMatch(message -> message.endsWith("/clean/BadMethod")), result.toString());
    }

    @Test
    void springUsesControllerInterfaceMappingsForMatchingOverridesOnly() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.RequestMapping", "String[] value() default {};"),
                file("example/presentation/Controllers.java", """
                        package example.presentation;
                        import org.springframework.web.bind.annotation.*;
                        @RequestMapping("/Orders") interface Orders<T> {
                            @GetMapping("/list") void list(T input);
                        }
                        @RestController class OrdersController implements Orders<Integer> {
                            public void list(Integer input) {}
                            public void list(String other) {}
                        }
                        @RequestMapping("/Ignored") interface Other {
                            @GetMapping("/Ignored") void get();
                        }
                        @RestController @RequestMapping("/orders") class DirectController implements Other {
                            @GetMapping("/safe") public void get() {}
                        }
                        @RequestMapping("/Legacy") interface Defaults {
                            @GetMapping("/health") default String health() { return "ok"; }
                        }
                        @RestController class DefaultController implements Defaults {}
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"), List.of());
        CheckResult paths = results.get("spring.rest-path");
        Assertions.assertEquals(2, paths.findings().size(), paths.toString());
        for (String path : List.of("/Orders/list", "/Legacy/health")) {
            Assertions.assertTrue(paths.findings().stream().anyMatch(finding -> finding.message().endsWith(path)), paths.toString());
        }
        CheckResult methods = results.get("spring.http-method-name");
        Assertions.assertEquals(2, methods.findings().size(), methods.toString());
        Assertions.assertTrue(methods.findings().stream().anyMatch(finding -> finding.target().contains("list(java.lang.Integer)")), methods.toString());
        Assertions.assertTrue(methods.findings().stream().anyMatch(finding -> finding.message().startsWith("health():")), methods.toString());
    }

    @Test
    void springKeepsSeparateFindingsForParametersOnAnInheritedHandler() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.PathVariable", "String value();"),
                file("example/presentation/Controller.java", """
                        package example.presentation;
                        import org.springframework.web.bind.annotation.*;
                        interface Api {
                            @GetMapping("/orders/{customer}/{order}")
                            default String get(@PathVariable("customer") String customer, @PathVariable("order") String order) {
                                return customer + order;
                            }
                        }
                        @RestController class Controller implements Api {}
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of("spring.pathVariablePattern", ".*Id"), List.of())
                .get("spring.rest-input");
        Assertions.assertEquals(2, result.findings().size(), result.toString());
        Assertions.assertEquals(2, result.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
    }

    @Test
    void springRejectsCircularReferencesInPropertiesAndFlowYaml() throws Exception {
        file("src/main/resources/application.properties", "spring.main.allow-circular-references=true");
        file("src/main/resources/application-dev.yml", "spring: { main: { allow-circular-references: true } }");
        Map<String, CheckResult> runs = run(SpringRules.SET, List.of(), Map.of(), List.of());
        Assertions.assertEquals(2, runs.get("spring.no-circular-references").findings().size());
    }

    @Test
    void springReadsPropertiesPerBootDocumentWithoutTreatingCommentsOrContinuationsAsSeparators() throws Exception {
        file("src/main/resources/application.properties", """
                spring.main.allow-circular-references=true
                #---\s
                spring.main.allow-circular-references=false
                !---
                spring.main.allow-circular-references=true
                """);
        file("src/main/resources/application-dev.properties", """
                spring.main.allow-circular-references=true
                # ordinary comment
                #---
                spring.main.allow-circular-references=false
                """);
        file("src/main/resources/application-staging.properties", """
                spring.main.allow-circular-references=true
                unrelated=continued\\
                #---
                spring.main.allow-circular-references=false
                """);
        file("src/main/resources/application-test.properties", """
                spring.main.allow-circular-references=true
                 #---
                spring.main.allow-circular-references=false
                """);
        CheckResult result = run(SpringRules.SET, List.of(), Map.of(), List.of()).get("spring.no-circular-references");
        Assertions.assertEquals(2, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().stream().allMatch(finding -> finding.file().endsWith("application.properties")), result.toString());
        Assertions.assertEquals(2, result.findings().stream().map(CheckResult.Finding::target).distinct().count());
    }

    @Test
    void springReportsAnEnabledCircularSettingEvenWithAnotherRelaxedSpelling() throws Exception {
        file("src/main/resources/application.yml", """
                spring:
                  main:
                    allowCircularReferences: false
                    allow-circular-references: true
                """);
        CheckResult result = run(SpringRules.SET, List.of(), Map.of(), List.of()).get("spring.no-circular-references");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
    }

    private Path annotation(String type, String methods) throws Exception {
        int dot = type.lastIndexOf('.');
        String name = type.substring(dot + 1);
        return file(type.replace('.', '/') + ".java", "package " + type.substring(0, dot)
                + "; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) public @interface "
                + name + " {" + methods + "}");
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
