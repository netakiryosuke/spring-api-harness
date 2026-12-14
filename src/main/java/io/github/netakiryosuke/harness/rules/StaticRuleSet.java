package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

/** Javaの静的検査で、選択された規約と解析結果を一対一に対応付ける。 */
public record StaticRuleSet(String name, List<Rule> rules, Set<RuleSettings.Key<?>> settingKeys, Evaluator evaluator) {
    public StaticRuleSet(String name, List<Rule> rules, Evaluator evaluator) {
        this(name, rules, Set.of(), evaluator);
    }

    public StaticRuleSet {
        rules = List.copyOf(rules);
        settingKeys = Set.copyOf(settingKeys);
        if (rules.isEmpty() || rules.stream().anyMatch(rule -> !name.equals(rule.set()))) {
            throw new IllegalArgumentException("規約セットの定義が不正です: " + name);
        }
    }

    public record Inputs(Path base, Path output, List<Path> roots, List<Path> sources, String basePackage,
                         Callable<JavaInput> javaInput, RuleSettings settings, JavaAnalysis analysis) {
        public Inputs {
            javaInput = new LazyJavaInput(javaInput);
        }

        public Inputs(Path base, Path output, List<Path> roots, List<Path> sources, String basePackage,
                      Callable<JavaInput> javaInput) {
            this(base, output, roots, sources, basePackage, javaInput, Map.of());
        }

        public Inputs(Path base, Path output, List<Path> roots, List<Path> sources, String basePackage,
                      Callable<JavaInput> javaInput, Map<String, String> settings) {
            this(base, output, roots, sources, basePackage, javaInput, new RuleSettings(settings), null);
        }
    }

    /** 型解析を必要としないセットもあり、入力の取得と型解析は別々に遅延させる。 */
    private static final class LazyJavaInput implements Callable<JavaInput> {
        private final Callable<JavaInput> loader;
        private JavaInput value;
        private Exception failure;

        private LazyJavaInput(Callable<JavaInput> loader) {
            this.loader = loader;
        }

        @Override
        public JavaInput call() throws Exception {
            if (failure != null) {
                throw failure;
            }
            if (value == null) {
                try {
                    value = loader.call();
                } catch (Exception e) {
                    failure = e;
                    throw e;
                }
            }
            return value;
        }
    }

    public record JavaInput(Charset encoding, List<SourceSet> sourceSets) {
        public JavaInput {
            sourceSets = List.copyOf(sourceSets);
        }
    }

    public record SourceSet(List<Path> files, List<String> languageOptions, List<Path> classpath) {
        public SourceSet {
            files = List.copyOf(files);
            languageOptions = List.copyOf(languageOptions);
            classpath = List.copyOf(classpath);
        }

        public SourceSet(List<Path> files, List<String> languageOptions) {
            this(files, languageOptions, List.of());
        }
    }

    @FunctionalInterface
    public interface Evaluator {
        List<CheckResult> evaluate(Inputs inputs, List<Rule> enabled) throws Exception;
    }

    public List<CheckResult> evaluate(Inputs inputs, Set<String> disabled) {
        List<Rule> enabled = rules.stream().filter(rule -> !disabled.contains(rule.id())).toList();
        Map<Rule, CheckResult> results;
        try {
            results = enabled.isEmpty() ? Map.of() : resultsByRule(enabled, evaluator.evaluate(inputs, enabled));
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return rules.stream().map(rule -> disabled.contains(rule.id()) ? CheckResult.skipped(rule, "disabledRules")
                    : CheckResult.error(rule, e.toString())).toList();
        }
        return rules.stream().map(rule -> disabled.contains(rule.id()) ? CheckResult.skipped(rule, "disabledRules")
                : results.get(rule)).toList();
    }

    private static Map<Rule, CheckResult> resultsByRule(List<Rule> enabled, List<CheckResult> checks) throws IOException {
        Set<Rule> expected = Set.copyOf(enabled);
        Map<Rule, CheckResult> results = new HashMap<>();
        for (CheckResult check : checks) {
            if (!expected.contains(check.rule()) || results.putIfAbsent(check.rule(), check) != null) {
                throw new IOException("予定外または重複した規約結果: " + check.rule().id());
            }
        }
        for (Rule rule : enabled) {
            if (!results.containsKey(rule)) {
                throw new IOException("検査結果がありません: " + rule.id());
            }
        }
        return results;
    }
}
