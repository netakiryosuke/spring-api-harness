package io.github.netakiryosuke.harness.rules.ddd;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class DomainRulesTest extends RuleSetTestSupport {
    @Test
    void checksTheResolvedOverloadOfNowInBusinessMethodReferences() throws Exception {
        List<Path> sources = List.of(
                file("example/application/Time.java", """
                        package example.application;
                        import java.time.*;
                        import java.util.function.*;
                        class Time {
                            Supplier<Instant> current = Instant::now;
                            Function<ZoneId, LocalDate> zoned = LocalDate::now;
                            Function<Clock, LocalDate> fixed = LocalDate::now;
                            Supplier<Instant> custom = Time::now;
                            static Instant now() { return Instant.EPOCH; }
                            Supplier<Instant> using(Clock clock) { return clock::instant; }
                        }
                        """),
                file("example/infrastructure/Timer.java", """
                        package example.infrastructure;
                        class Timer { java.util.function.Supplier<java.time.Instant> now = java.time.Instant::now; }
                        """));
        CheckResult result = run(DomainRules.SET, sources, Map.of()).get("ddd.clock");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(5, 6), result.findings().stream().map(CheckResult.Finding::line).toList());
    }

    @Test
    void invalidStorageIsReportedOnlyByTheEnumRule() throws Exception {
        Path source = file("example/Order.java", "package example; class Order {}");
        Map<String, CheckResult> runs = run(DomainRules.SET, List.of(source),
                Map.of("ddd.enumStorage", "unsupported"));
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
                "ddd.portContracts", "example.application.gateway.contract"));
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
        Map<String, CheckResult> runs = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "string"));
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
        CheckResult converter = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "converter"))
                .get("ddd.enum-persistence");
        Assertions.assertEquals(1, converter.findings().size(), converter.toString());
        Assertions.assertEquals(4, converter.findings().getFirst().line(), converter.toString());
        CheckResult ordinal = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "ordinal"))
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
        CheckResult result = run(DomainRules.SET, sources, Map.of()).get("ddd.independent-contract");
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
        CheckResult result = run(DomainRules.SET, sources, Map.of()).get("ddd.repository-signature");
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
        Map<String, CheckResult> results = run(DomainRules.SET, sources, Map.of("ddd.enumStorage", "string"));
        Assertions.assertEquals(Status.PASS, results.get("ddd.domain-model").status(), results.toString());
        CheckResult persistence = results.get("ddd.enum-persistence");
        Assertions.assertEquals(1, persistence.findings().size(), persistence.toString());
        Assertions.assertEquals(4, persistence.findings().getFirst().line(), persistence.toString());
    }
}
