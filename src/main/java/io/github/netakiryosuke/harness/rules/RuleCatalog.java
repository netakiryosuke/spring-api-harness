package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;
import io.github.netakiryosuke.harness.rules.ddd.DomainRules;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.java.JavaRules;
import io.github.netakiryosuke.harness.rules.layered.LayeredRules;
import io.github.netakiryosuke.harness.rules.openapi.OpenApiRules;
import io.github.netakiryosuke.harness.rules.sql.SqlRules;
import io.github.netakiryosuke.harness.rules.spring.SpringRules;
import io.github.netakiryosuke.harness.rules.testing.TestingRules;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** 組み込みの規約セットを登録し、カタログと例外台帳で使うIDを索引化する。 */
public final class RuleCatalog {
    private static final Set<String> RETIRED_IDS = Set.of("checkstyle.AvoidStarImport");
    private static final List<StaticRuleSet> STATIC_SETS = List.of(TestingRules.SET, SpringRules.SET, DomainRules.SET,
            JavaQualityRules.SET, JavaRules.SET, LayeredRules.SET);
    private static final List<Rule> RULES = Stream.concat(STATIC_SETS.stream().flatMap(set -> set.rules().stream()),
            Stream.of(DependencyRules.RULES, SqlRules.RULES, OpenApiRules.RULES).flatMap(List::stream)).toList();
    private static final Map<String, Rule> BY_ID = indexById();
    private static final Set<String> SETTING_NAMES = settingNames();

    public static List<Rule> rules() {
        return RULES;
    }

    public static List<StaticRuleSet> staticSets() {
        // SARIFの既存の並びに合わせ、layeredをjavaより先に検査する。
        return STATIC_SETS.reversed();
    }

    public static boolean isRetired(String id) {
        return id != null && RETIRED_IDS.contains(id);
    }

    public static void validateSettingKeys(Set<String> keys) {
        // 親POMからの継承とセット間の共有があるため、未選択のセットの設定も受け付ける。
        List<String> unknown = keys.stream().filter(key -> !SETTING_NAMES.contains(key)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("ruleSettingsに不明な設定キーがあります: " + unknown);
        }
    }

    private static Set<String> settingNames() {
        Set<String> names = new HashSet<>();
        for (StaticRuleSet set : STATIC_SETS) {
            for (RuleSettings.Key<?> key : set.settingKeys()) {
                if (!names.add(key.name())) {
                    throw new IllegalStateException("設定キーの定義が重複しています: " + key.name());
                }
            }
        }
        return Set.copyOf(names);
    }

    public static Rule byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    private static Map<String, Rule> indexById() {
        Map<String, Rule> active = new HashMap<>();
        for (Rule rule : RULES) {
            if (isRetired(rule.id()) || active.putIfAbsent(rule.id(), rule) != null) {
                throw new IllegalStateException("重複または廃止済みの規約ID: " + rule.id());
            }
        }
        return Map.copyOf(active);
    }

    private RuleCatalog() {}
}
