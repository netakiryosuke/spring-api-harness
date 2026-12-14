package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.java.JavaRules;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

class StaticRuleSetTest {
    private static final Rule FIRST = rule("test.first");
    private static final Rule SECOND = rule("test.second");

    @Test
    void sharesInputAcrossSetsWithoutForcingTypeAnalysisForSyntaxChecks(@TempDir Path base) throws IOException {
        Path file = Files.writeString(base.resolve("Client.java"), "class Client { MissingType dependency; }");
        AtomicInteger loads = new AtomicInteger();
        StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(base, base, List.of(base), List.of(file), null, () -> {
            loads.incrementAndGet();
            return new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                    List.of(new StaticRuleSet.SourceSet(List.of(file), List.of("--release", "17"))));
        });
        JavaRules.SET.evaluate(inputs, Set.of("java.no-var", "java.no-static-import"));
        Assertions.assertEquals(0, loads.get());
        Assertions.assertTrue(JavaRules.SET.evaluate(inputs, Set.of()).stream().allMatch(r -> r.status() == Status.PASS));
        Assertions.assertTrue(JavaQualityRules.SET.evaluate(inputs, Set.of()).stream().allMatch(r -> r.status() == Status.ERROR));
        Assertions.assertEquals(1, loads.get());
    }

    @Test
    void sharesInputFailureAcrossSets(@TempDir Path base) {
        AtomicInteger loads = new AtomicInteger();
        StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(base, base, List.of(), List.of(), null, () -> {
            loads.incrementAndGet();
            throw new IOException("ソース取得失敗");
        });
        for (StaticRuleSet set : List.of(JavaRules.SET, JavaQualityRules.SET)) {
            Assertions.assertTrue(set.evaluate(inputs, Set.of()).stream()
                    .allMatch(r -> r.status() == Status.ERROR && r.reason().contains("ソース取得失敗")));
        }
        Assertions.assertEquals(1, loads.get());
    }

    @Test
    void acceptsSharedAndInheritedSettingsAndListsOnlyUnknownKeys() {
        RuleCatalog.validateSettingKeys(Set.of("layered.requireFourLayers", "ddd.ports", "ddd.repositories",
                "spring.proxyTargetClass", "testing.resourceRoots"));
        IllegalArgumentException error = Assertions.assertThrows(IllegalArgumentException.class,
                () -> RuleCatalog.validateSettingKeys(Set.of("spring.pathPatterns", "layered.requireFourLayer", "ddd.ports")));
        Assertions.assertTrue(error.getMessage().contains("[layered.requireFourLayer, spring.pathPatterns]"));
    }

    @Test
    void reportsEveryDeclaredRuleEvenWhenNothingIsFound() {
        StaticRuleSet set = new StaticRuleSet("test", List.of(FIRST, SECOND),
                (inputs, enabled) -> enabled.reversed().stream().map(rule -> CheckResult.completed(rule, List.of())).toList());

        List<CheckResult> results = set.evaluate(null, Set.of(SECOND.id()));
        Assertions.assertEquals(List.of(FIRST, SECOND), results.stream().map(CheckResult::rule).toList());
        Assertions.assertEquals(List.of(Status.PASS, Status.SKIPPED), results.stream().map(CheckResult::status).toList());
    }

    @Test
    void failsIfADeclaredRuleProducesNoResult() {
        assertInvalid(List.of(CheckResult.completed(FIRST, List.of())), SECOND.id());
    }

    @Test
    void failsIfADeclaredRuleProducesMoreThanOneResult() {
        CheckResult first = CheckResult.completed(FIRST, List.of());
        assertInvalid(List.of(first, first, CheckResult.completed(SECOND, List.of())), FIRST.id());
    }

    @Test
    void failsIfAnUndeclaredRuleProducesAResult() {
        CheckResult unexpected = CheckResult.completed(rule("test.unexpected"), List.of());
        assertInvalid(List.of(unexpected), unexpected.rule().id());
    }

    private static void assertInvalid(List<CheckResult> reported, String id) {
        StaticRuleSet set = new StaticRuleSet("test", List.of(FIRST, SECOND), (inputs, enabled) -> reported);
        List<CheckResult> results = set.evaluate(null, Set.of());
        Assertions.assertEquals(List.of(FIRST, SECOND), results.stream().map(CheckResult::rule).toList());
        Assertions.assertTrue(results.stream().allMatch(result -> result.status() == Status.ERROR && result.reason().contains(id)));
    }

    private static Rule rule(String id) {
        return new Rule("test", id, "fixture", 1, "説明", "修正指針",
                new RuleExample("text", "検出例", "準拠例"));
    }
}
