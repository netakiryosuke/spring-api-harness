package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

class StaticRuleSetTest {
    private static final Rule FIRST = rule("test.first");
    private static final Rule SECOND = rule("test.second");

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
        return new Rule("test", id, "fixture", 1, "説明", "修正指針", "text", "検出例", "準拠例");
    }
}
