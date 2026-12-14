package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

class SpringConfigurationTest extends RuleSetTestSupport {
    @Test
    void detectsRequiredPropertyReadsOnEnvironmentOnlyForLiteralBusinessKeys() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.context.annotation.Configuration", ""),
                annotation("org.springframework.context.annotation.Bean", ""),
                file("org/springframework/core/env/PropertyResolver.java", """
                        package org.springframework.core.env;
                        public interface PropertyResolver {
                            String getRequiredProperty(String key);
                            <T> T getRequiredProperty(String key, Class<T> type);
                        }
                        """),
                file("org/springframework/core/env/Environment.java",
                        "package org.springframework.core.env; public interface Environment extends PropertyResolver {}"),
                file("example/Client.java", """
                        package example;
                        import org.springframework.core.env.*;
                        import org.springframework.context.annotation.*;
                        class Client {
                            String read(Environment env, PropertyResolver other, String key) {
                                env.getRequiredProperty("orders.limit", Integer.class);
                                other.getRequiredProperty("orders.limit");
                                env.getRequiredProperty(key);
                                return env.getRequiredProperty("orders.url");
                            }
                            @Bean String url(Environment env) { return env.getRequiredProperty("orders.url"); }
                        }
                        @Configuration class Config {
                            String url(Environment env) { return env.getRequiredProperty("orders.url"); }
                        }
                        """));
        CheckResult result = run(SpringRules.SET, sources, Map.of()).get("spring.structured-properties");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(6, 9), result.findings().stream().map(CheckResult.Finding::line).toList());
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
        Assertions.assertEquals(Status.PASS, run(SpringRules.SET, sources, Map.of()).get(id).status());

        CheckResult typed = run(SpringRules.SET, sources,
                Map.of("spring.durationProperties", "delay, timeout", "spring.sizeProperties", "quota, uploadLimit")).get(id);
        Assertions.assertEquals(Status.FAIL, typed.status());
        Assertions.assertEquals(Set.of(14, 15),
                typed.findings().stream().map(CheckResult.Finding::line).collect(Collectors.toSet()), typed.toString());
    }

    @Test
    void circularReferenceApprovalsIgnoreLineEndingsButRetainTheConfiguration() throws Exception {
        String content = "spring.config.activate.on-profile=dev\nspring.main.allow-circular-references=true\n";
        CheckResult.Finding original = circularFinding(content);
        Assertions.assertNotNull(original.fingerprint());
        Assertions.assertEquals(original, circularFinding(content.replace("\n", "\r\n")));
        Assertions.assertNotEquals(original.fingerprint(), circularFinding(content.replace("dev", "test")).fingerprint());
    }

    private CheckResult.Finding circularFinding(String content) throws Exception {
        file("src/main/resources/application.properties", content);
        return run(SpringRules.SET, List.of(), Map.of()).get("spring.no-circular-references").findings().getFirst();
    }

    @Test
    void springRejectsCircularReferencesInPropertiesAndFlowYaml() throws Exception {
        file("src/main/resources/application.properties", "spring.main.allow-circular-references=true");
        file("src/main/resources/application-dev.yml", "spring: { main: { allow-circular-references: true } }");
        Map<String, CheckResult> runs = run(SpringRules.SET, List.of(), Map.of());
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
        CheckResult result = run(SpringRules.SET, List.of(), Map.of()).get("spring.no-circular-references");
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
        CheckResult result = run(SpringRules.SET, List.of(), Map.of()).get("spring.no-circular-references");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
    }
}
