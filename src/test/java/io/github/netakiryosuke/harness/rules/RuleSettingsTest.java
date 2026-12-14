package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.ddd.DomainSettings;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

class RuleSettingsTest {
    @Test
    void parsesOnlyRequestedValuesOncePerModule() {
        AtomicInteger calls = new AtomicInteger();
        RuleSettings.Key<Integer> limit = new RuleSettings.Key<>("example.limit", value -> {
            calls.incrementAndGet();
            return Integer.parseInt(value);
        });
        RuleSettings first = new RuleSettings(Map.of("example.limit", "10"));
        Assertions.assertTrue(first.contains(limit));
        Assertions.assertEquals(0, calls.get());
        Assertions.assertEquals(10, first.get(limit));
        Assertions.assertEquals(10, first.getOrDefault(limit, 20));
        Assertions.assertEquals(1, calls.get());
        RuleSettings second = new RuleSettings(Map.of("example.limit", "30"));
        Assertions.assertEquals(30, second.get(limit));
        Assertions.assertEquals(2, calls.get());
    }

    @Test
    void normalizesSharedPackageListsAndKeepsDefaultsSpecificToTheCaller() {
        RuleSettings configured = new RuleSettings(Map.of("ddd.repositories", " app.orders, , app.billing "));
        Assertions.assertEquals(List.of("app.orders", "app.billing"), DomainSettings.repositories(configured, null));
        RuleSettings defaults = new RuleSettings(Map.of());
        Assertions.assertEquals(List.of(), DomainSettings.repositories(defaults, null));
        Assertions.assertEquals(List.of("app.domain.repository"), DomainSettings.repositories(defaults, "app"));
    }
}
