package io.github.netakiryosuke.harness.rules.java;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleSetTestSupport;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

class JavaQualityRulesTest extends RuleSetTestSupport {
    @Test
    void followsExceptionConstructorsButNotMessageOrDataArguments() throws Exception {
        Path source = file("Errors.java", """
                class Errors {
                    record Message(Throwable error) {}
                    static class Failure extends RuntimeException { Failure(Message message) {} }
                    void translate(int n) {
                        try { throw new IllegalArgumentException(); }
                        catch (RuntimeException original) {
                            if (n == 1) throw new RuntimeException(original);
                            if (n == 2) throw new RuntimeException("outer", new IllegalStateException("inner", original));
                            if (n == 3) throw new RuntimeException((Throwable) (original));
                            if (n == 4) throw new RuntimeException(new IllegalStateException(original.getMessage()));
                            if (n == 5) throw new Failure(new Message(original));
                            throw new RuntimeException(new IllegalArgumentException("other"));
                        }
                    }
                }
                """);
        CheckResult result = run(JavaQualityRules.SET, List.of(source), Map.of()).get("java.exception-cause");
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(List.of(10, 11, 12), result.findings().stream().map(CheckResult.Finding::line).toList());
    }

    @Test
    void checksTheSelectedConstructorParameterForDirectAndNestedCauses() throws Exception {
        Path source = file("Errors.java", """
                class Errors {
                    static class Failure extends RuntimeException {
                        Failure(Object data) {}
                        Failure(IllegalArgumentException cause) { super(cause); }
                    }
                    void translate(int n) {
                        try { throw new IllegalArgumentException(); }
                        catch (IllegalArgumentException original) {
                            if (n == 1) throw new Failure(original);
                            if (n == 2) throw new Failure((Object) original);
                            if (n == 3) throw new Failure(new RuntimeException(original));
                            throw new RuntimeException(new javax.management.BadAttributeValueExpException(original));
                        }
                    }
                }
                """);
        CheckResult result = run(JavaQualityRules.SET, List.of(source), Map.of()).get("java.exception-cause");
        Assertions.assertEquals(List.of(10, 11, 12), result.findings().stream().map(CheckResult.Finding::line).toList(),
                result.toString());
    }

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
}
