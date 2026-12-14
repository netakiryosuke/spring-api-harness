package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class RequestBodyConstraintsTest extends RuleSetTestSupport {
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
        CheckResult result = run(SpringRules.SET, sources, Map.of()).get("spring.rest-input");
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
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of());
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
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of());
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
        Map<String, CheckResult> results = run(SpringRules.SET, sources, Map.of());
        CheckResult bodies = results.get("spring.request-body-constraints");
        Assertions.assertEquals(Status.FAIL, bodies.status(), bodies.toString());
        Assertions.assertEquals(2, bodies.findings().size(), bodies.toString());
        for (String method : List.of("classRetention(", "unmarkedComposition(")) {
            Assertions.assertTrue(bodies.findings().stream().anyMatch(finding -> finding.target().contains(method)), bodies.toString());
        }
        Assertions.assertEquals(Status.PASS, results.get("spring.rest-input").status(), results.toString());
    }
}
