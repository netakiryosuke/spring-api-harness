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

class HttpHandlerCheckTest extends RuleSetTestSupport {
    @Test
    void matchesRequiredVariablesAgainstBothPathLevelsAndInheritedDeclarations() throws Exception {
        CheckResult result = pathVariables("""
                @RequestMapping("/stores/{store}") interface Orders {
                    @GetMapping("/orders/{id}") void get(@PathVariable("store") long a,
                        @PathVariable(name = "id") long b, @PathVariable("missing") long c);
                }
                @RestController class Api implements Orders {
                    public void get(long a, long b, long c) {}
                    @GetMapping("/orders/{id}") void byId(@PathVariable long id, @PathVariable String other) {}
                    @GetMapping("/files/{*path}") void files(@PathVariable String path) {}
                }
                """);
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(2, result.findings().size(), result.toString());
        Assertions.assertTrue(result.findings().getFirst().message().endsWith("missing"));
        Assertions.assertTrue(result.findings().getLast().message().endsWith("other"));
        Assertions.assertTrue(result.findings().stream().allMatch(f -> f.line() > 0 && f.fingerprint() != null));
    }

    @Test
    void skipsFlexibleMappingsAndOptionalOrAllVariableArguments() throws Exception {
        CheckResult result = pathVariables("""
                @RestController class Api {
                    @GetMapping("/orders") void get(@PathVariable Map<String, String> all,
                        @PathVariable(required = false) String maybe, @PathVariable("id") Optional<Long> id) {}
                    @GetMapping({"/first", "/second"}) void choices(@PathVariable String name) {}
                    @GetMapping("/${path}") void dynamic(@PathVariable String name) {}
                    @GetMapping("/{id:[0-9]{2}}") void regex(@PathVariable String name) {}
                }
                """);
        Assertions.assertEquals(Status.PASS, result.status(), result.toString());
    }

    @Test
    void respectsNullableParametersAndTopLevelJSpecifyTypesOnly() throws Exception {
        CheckResult result = pathVariables("""
                @RestController class Api {
                    @GetMapping("/orders") void get(
                        @PathVariable @org.springframework.lang.Nullable String legacy,
                        @PathVariable @org.jspecify.annotations.Nullable String annotated,
                        @PathVariable List<@org.jspecify.annotations.Nullable String> items,
                        @PathVariable @local.Nullable String hidden,
                        @PathVariable @org.jspecify.annotations.Nullable int count) {}
                }
                """);
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(8, 9, 10), result.findings().stream().map(CheckResult.Finding::line).toList(),
                result.toString());
    }

    private CheckResult pathVariables(String controller) throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.lang.Nullable", ""),
                file("org/jspecify/annotations/Nullable.java", """
                        package org.jspecify.annotations;
                        import java.lang.annotation.*;
                        @Target(ElementType.TYPE_USE) @Retention(RetentionPolicy.RUNTIME) public @interface Nullable {}
                        """),
                file("local/Nullable.java", "package local; public @interface Nullable {}"),
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.RequestMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.PathVariable", """
                        String value() default "";
                        String name() default "";
                        boolean required() default true;
                        """),
                file("example/Api.java", """
                        package example;
                        import java.util.*;
                        import org.springframework.web.bind.annotation.*;
                        """ + controller));
        return run(SpringRules.SET, sources, Map.of()).get("spring.required-path-variable");
    }

    @Test
    void resolvesTheSameInheritedMethodInEachControllersTypeAndPath() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.RequestMapping", "String[] value() default {};"),
                file("example/presentation/Controllers.java", """
                        package example.presentation;
                        import org.springframework.web.bind.annotation.*;
                        interface Api<T> {
                            @GetMapping("/current") default T get() { return null; }
                        }
                        record Reply(String name) {}
                        @RestController @RequestMapping("/valid") class Orders implements Api<Reply> {}
                        @RestController @RequestMapping("/Bad") class Customers implements Api<String> {}
                        """));
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"));
        CheckResult contracts = results.get("spring.rest-domain-contract");
        Assertions.assertEquals(1, contracts.findings().size(), contracts.toString());
        Assertions.assertTrue(contracts.findings().getFirst().target().contains("Orders"), contracts.toString());
        CheckResult paths = results.get("spring.rest-path");
        Assertions.assertEquals(1, paths.findings().size(), paths.toString());
        Assertions.assertTrue(paths.findings().getFirst().message().endsWith("/Bad/current"), paths.toString());
    }

    @Test
    void checksAllFixedPathCombinationsAfterNormalizingSlashes() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                annotation("org.springframework.web.bind.annotation.RequestMapping", "String[] path() default {};"),
                file("example/Orders.java", """
                        package example;
                        import org.springframework.web.bind.annotation.*;
                        @RestController @RequestMapping(path = {"/orders/", "/Legacy/", "${prefix}"})
                        class Orders {
                            @GetMapping({"/items/", "Latest"}) void get() {}
                        }
                        """));
        CheckResult paths = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+")).get("spring.rest-path");
        Assertions.assertEquals(3, paths.findings().size(), paths.toString());
        for (String path : List.of("/orders/Latest", "/Legacy/items", "/Legacy/Latest")) {
            Assertions.assertTrue(paths.findings().stream().anyMatch(finding -> finding.message().endsWith(path)), paths.toString());
        }
    }

    @Test
    void mappingChecksKeepIndependentFailuresAndRespectDisabledRules() throws Exception {
        List<Path> sources = List.of(
                annotation("org.springframework.web.bind.annotation.RestController", ""),
                annotation("org.springframework.web.bind.annotation.GetMapping", "String[] value() default {};"),
                file("example/Orders.java", """
                        package example;
                        import org.springframework.web.bind.annotation.*;
                        @RestController class Orders {
                            @GetMapping("/orders") void list() {}
                        }
                        """));
        Map<String, String> settings = Map.of("spring.pathPattern", "[", "spring.proxyTargetClass", "invalid");
        Map<String, CheckResult> results = run(SpringRules.SET, sources, settings);
        Assertions.assertEquals(Status.ERROR, results.get("spring.rest-path").status());
        Assertions.assertEquals(Status.ERROR, results.get("spring.proxy-boundary").status());
        Assertions.assertEquals(Status.FAIL, results.get("spring.http-method-name").status());
        Assertions.assertEquals(Status.PASS, results.get("spring.rest-input").status());

        Set<String> disabled = Set.of("spring.rest-path", "spring.proxy-boundary", "spring.http-method-name");
        for (CheckResult result : SpringRules.SET.evaluate(inputs(sources, settings, List.of()), disabled)) {
            if (disabled.contains(result.rule().id())) {
                Assertions.assertEquals(Status.SKIPPED, result.status(), result.toString());
                Assertions.assertEquals("disabledRules", result.reason());
            } else {
                Assertions.assertNotEquals(Status.ERROR, result.status(), result.toString());
            }
        }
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
        Map<String, CheckResult> runs = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"));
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
        CheckResult result = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"))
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
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of("spring.pathPattern", "/[a-z/]+"));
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
        CheckResult result = run(SpringRules.SET, sources, Map.of("spring.pathVariablePattern", ".*Id"))
                .get("spring.rest-input");
        Assertions.assertEquals(2, result.findings().size(), result.toString());
        Assertions.assertEquals(2, result.findings().stream().map(CheckResult.Finding::fingerprint).distinct().count());
    }
}
