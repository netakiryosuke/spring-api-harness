package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class AdviceBoundaryTest extends RuleSetTestSupport {
    @Test
    void proxyableOnlyExposesSelectedInterfacesAndAsyncDoesNotStartATransaction() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.scheduling.annotation.Async", ""),
                annotation("org.springframework.context.annotation.Proxyable", "Class<?>[] interfaces() default {};"),
                file("example/domain/repository/Repo.java", "package example.domain.repository; public interface Repo { void save(); }"),
                file("example/application/Writer.java", """
                        package example.application;
                        import org.springframework.stereotype.Component;
                        import org.springframework.scheduling.annotation.Async;
                        import org.springframework.context.annotation.Proxyable;
                        interface Exposed { void update(); }
                        interface Hidden { void reset(); }
                        @Component @Proxyable(interfaces = Exposed.class)
                        final class Writer implements Exposed, Hidden {
                            example.domain.repository.Repo repo;
                            @Async public void update() { repo.save(); }
                            @Async public void reset() {}
                        }
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of("spring.proxyTargetClass", "true"));
        CheckResult proxy = results.get("spring.proxy-boundary");
        Assertions.assertEquals(1, proxy.findings().size(), proxy.toString());
        Assertions.assertTrue(proxy.findings().getFirst().target().contains("reset()"), proxy.toString());
        CheckResult transaction = results.get("spring.transaction-boundary");
        Assertions.assertEquals(1, transaction.findings().size(), transaction.toString());
        Assertions.assertTrue(transaction.findings().getFirst().target().contains("update()"), transaction.toString());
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
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of());
        List<CheckResult.Finding> findings = runs.get("spring.transaction-boundary").findings();
        Assertions.assertEquals(1, findings.size(), runs.toString());
        Assertions.assertTrue(findings.getFirst().target().contains("unguarded"), findings.toString());
        CheckResult proxy = runs.get("spring.proxy-boundary");
        Assertions.assertEquals(1, proxy.findings().size(), proxy.toString());
        Assertions.assertTrue(proxy.findings().getFirst().target().contains("finalUpdate"), proxy.toString());
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"))
                .get("spring.proxy-boundary").status());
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
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of());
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
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of());
        for (String rule : List.of("spring.transaction-boundary", "spring.proxy-boundary")) {
            List<CheckResult.Finding> findings = runs.get(rule).findings();
            Assertions.assertEquals(1, findings.size(), runs.toString());
            Assertions.assertTrue(findings.getFirst().target().contains("invokeAdviceDirectly"), findings.toString());
        }
    }

    @Test
    void followsSequentialStreamWritesOnlyWhenTheirExecutionModeIsKnown() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.stereotype.Component", ""),
                annotation("org.springframework.transaction.annotation.Transactional", ""),
                file("example/domain/repository/Repo.java",
                        "package example.domain.repository; public interface Repo { void save(String item); }"),
                file("example/application/Writer.java", """
                        package example.application;
                        import java.util.List;
                        import java.util.stream.Stream;
                        import org.springframework.stereotype.Component;
                        import org.springframework.transaction.annotation.Transactional;
                        @Component class Writer {
                            example.domain.repository.Repo repo;
                            void direct(List<String> xs) { xs.stream().forEach(repo::save); }
                            void filtered(List<String> xs) { xs.stream().filter(s -> !s.isEmpty()).forEachOrdered(s -> repo.save(s)); }
                            void explicit(Stream<String> xs) { xs.sequential().forEach(repo::save); }
                            void factory() { Stream.of("a").forEach(repo::save); }
                            void parallel(List<String> xs) { xs.parallelStream().forEach(repo::save); }
                            void switched(List<String> xs) { xs.stream().parallel().forEachOrdered(repo::save); }
                            void unknown(Stream<String> xs) { xs.forEach(repo::save); }
                            void lazy(List<String> xs) { xs.stream().peek(repo::save); }
                            @Transactional void guarded(List<String> xs) { xs.stream().forEach(repo::save); }
                        }
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of()).get("spring.transaction-boundary");
        Assertions.assertEquals(4, result.findings().size(), result.toString());
        for (String name : List.of("direct", "filtered", "explicit", "factory")) {
            Assertions.assertTrue(result.findings().stream().anyMatch(finding -> finding.target().contains(name)), result.toString());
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
        CheckResult result = run(SpringRules.SET, sources, Map.of()).get("spring.transaction-boundary");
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
                Map.of("spring.proxyTargetClass", "true")).get(id).findings();
        Assertions.assertEquals(4, classProxy.size(), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().anyMatch(f -> f.target().contains(".Service @")
                && f.message().contains("update()")), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().anyMatch(f -> f.target().contains(".DefaultService @")
                && f.message().contains("save()")), classProxy.toString());
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "false")).get(id).findings();
        Assertions.assertEquals(1, jdk.size(), jdk.toString());
        Assertions.assertTrue(jdk.getFirst().target().contains("Standalone"));
        Assertions.assertTrue(run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj"))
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
        Assertions.assertEquals(3, run(SpringRules.SET, sources, Map.of()).get(id).findings().size());
        file("src/main/resources/application.properties", """
                spring.aop.proxy-target-class=true
                #---
                spring.aop.proxy-target-class=false
                """);
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources, Map.of()).get(id).findings();
        Assertions.assertEquals(2, jdk.size(), jdk.toString());
        Assertions.assertTrue(jdk.stream().noneMatch(finding -> finding.target().contains("java.lang.String")), jdk.toString());
        file("src/main/resources/application.properties", "spring.aop.proxy-target-class=${CLASS_PROXY:false}");
        Assertions.assertEquals(2, run(SpringRules.SET, sources, Map.of()).get(id).findings().size());
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of("spring.adviceMode", "aspectj")).get(id).status());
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
                Map.of("spring.proxyTargetClass", "true")).get(id).findings();
        Assertions.assertEquals(2, classProxy.size(), classProxy.toString());
        Assertions.assertTrue(classProxy.stream().allMatch(finding -> finding.message().contains("finalクラス")));
        List<CheckResult.Finding> jdk = run(SpringRules.SET, sources,
                Map.of("spring.proxyTargetClass", "false")).get(id).findings();
        Assertions.assertEquals(1, jdk.size());
        Assertions.assertTrue(jdk.getFirst().target().contains("write"));
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources,
                Map.of("spring.adviceMode", "aspectj")).get(id).status());
    }
}
