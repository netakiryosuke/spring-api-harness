package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Parameter;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** すべての検査Goalで同じ規約IDを使って検証対象を設定する。 */
abstract class RuleMojo extends AbstractMojo {
    @Parameter(defaultValue = "${mojoExecution.executionId}", readonly = true, required = true)
    private String executionId;

    @Parameter(property = "harness.disabledRules")
    private List<String> disabledRules;

    final Set<String> disabledRuleIds() {
        Set<String> ids = disabledRules == null ? Set.of() : Set.copyOf(disabledRules);
        List<String> unknown = ids.stream()
                .filter(id -> RuleCatalog.byId(id) == null && !RuleCatalog.isRetired(id)).sorted().toList();
        if (!unknown.isEmpty()) {
            throw new IllegalArgumentException("disabledRulesに不明な規約IDがあります: " + unknown);
        }
        return ids;
    }

    static List<Rule> enabledRules(List<Rule> rules, Set<String> disabled) {
        return rules.stream().filter(rule -> !disabled.contains(rule.id())).toList();
    }

    final void finishModule(Path base, Path build, String name, List<CheckResult> checks, Map<String, String> inputs)
            throws MojoExecutionException, MojoFailureException {
        Map<String, String> properties = new HashMap<>(inputs);
        properties.put("executionId", executionId);
        Reports.finish(nextReport(build, name), checks, properties, () -> Approvals.workingTree(base), getLog());
    }

    final Path nextReport(Path build, String name) {
        // Mavenのプラグインコンテキストは同一セッション・同一モジュールの実行間で共有される。
        // 前回のビルドのファイルや、パスに使えない文字を含むexecution IDには依存しない。
        @SuppressWarnings("unchecked")
        Map<String, Object> context = getPluginContext();
        AtomicInteger counter = (AtomicInteger) context.computeIfAbsent("report." + name, key -> new AtomicInteger());
        int number = counter.incrementAndGet();
        String suffix = number == 1 ? "" : "-" + number;
        return build.resolve(Reports.DIRECTORY).resolve(name + suffix + ".sarif");
    }
}
