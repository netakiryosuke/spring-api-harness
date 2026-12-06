package io.github.netakiryosuke.harness.rules;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StaticRuleSetTest {
    private static final Rule FIRST = rule("test.first");
    private static final Rule SECOND = rule("test.second");

    @Test
    void reportsEveryDeclaredRuleEvenWhenNothingIsFound() {
        StaticRuleSet set = new StaticRuleSet("test", List.of(FIRST, SECOND), Set.of(SECOND),
                (inputs, enabled) -> enabled.reversed().stream().map(rule -> CheckResult.completed(rule, List.of())).toList());

        List<CheckResult> results = set.evaluate(null, Set.of(SECOND.id()));
        assertEquals(List.of(FIRST, SECOND), results.stream().map(CheckResult::rule).toList());
        assertEquals(List.of("PASS", "SKIPPED"), results.stream().map(CheckResult::status).toList());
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
        StaticRuleSet set = new StaticRuleSet("test", List.of(FIRST, SECOND), Set.of(), (inputs, enabled) -> reported);
        List<CheckResult> results = set.evaluate(null, Set.of());
        assertEquals(List.of(FIRST, SECOND), results.stream().map(CheckResult::rule).toList());
        assertTrue(results.stream().allMatch(result -> "ERROR".equals(result.status()) && result.reason().contains(id)));
    }

    private static Rule rule(String id) {
        return new Rule("test", id, "fixture", 1, "説明", "修正指針");
    }
}
