package io.github.netakiryosuke.harness.rules;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class RuleTest {
    @Test
    void requiresBothExamplesAndTheirLanguage() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> new RuleExample(" ", "検出例", "準拠例"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new RuleExample("java", "\n", "準拠例"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> new RuleExample("java", "検出例", null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> rule(null));
    }

    @Test
    void editingExamplesDoesNotInvalidateApprovals() {
        Rule original = rule(new RuleExample("java", "int a;", "long a;"));
        Rule revised = rule(new RuleExample("java", "int b;", "long b;"));
        Assertions.assertEquals(original.fingerprint("Order.java", "amount"),
                revised.fingerprint("Order.java", "amount"));
    }

    private static Rule rule(RuleExample example) {
        return new Rule("test", "test.amount", "fixture", 1, "説明", "修正指針", example);
    }
}
