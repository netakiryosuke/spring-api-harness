package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.RuleSettings;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 選択した規約セットをJavaソースとコンパイル出力に対して実行する。 */
@Mojo(name = "check", defaultPhase = LifecyclePhase.VERIFY, requiresDependencyResolution = ResolutionScope.TEST,
        threadSafe = true)
public final class CheckMojo extends RuleMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    @Inject
    private MavenPluginManager plugins;

    /** 有効な静的規約セット。省略時はjava。 */
    @Parameter
    private List<String> ruleSets;

    /** レイヤーパッケージが属する親パッケージ。 */
    @Parameter
    private String basePackage;

    /** プロジェクト固有の命名や型の識別条件。キーは規約セット単位で定義する。 */
    @Parameter
    private Map<String, String> ruleSettings;

    @Parameter(defaultValue = "${project.build.sourceEncoding}")
    private String encoding;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        MavenJavaSources projectSources = new MavenJavaSources(project, session, plugins, encoding);
        Path base = projectSources.base();
        Path build = projectSources.build();
        Map<String, String> inputs = Map.of("module", project.getArtifactId(), "javaVersion", System.getProperty("java.version"));
        List<CheckResult> results;
        try {
            results = check(projectSources);
        } catch (Exception e) {
            results = RuleCatalog.staticSets().stream().flatMap(set -> set.rules().stream())
                    .map(rule -> CheckResult.error(rule, e.toString())).toList();
        }
        finishModule(base, build, "results", results, inputs);
    }

    private List<CheckResult> check(MavenJavaSources projectSources) throws IOException {
        List<StaticRuleSet> configured = RuleCatalog.staticSets();
        Set<String> selected = ruleSets == null ? Set.of("java") : Set.copyOf(ruleSets);
        Set<String> known = configured.stream().map(StaticRuleSet::name).collect(Collectors.toSet());
        if (selected.isEmpty() || !known.containsAll(selected)) {
            throw new IllegalArgumentException("未対応または空の規約セット: " + selected);
        }
        Map<String, String> settings = ruleSettings == null ? Map.of() : ruleSettings;
        RuleCatalog.validateSettingKeys(settings.keySet());
        Set<String> disabled = disabledRuleIds();
        if (project.getPackaging().equals("pom")) {
            return configured.stream().flatMap(set -> set.rules().stream())
                    .map(rule -> CheckResult.skipped(rule, "POM module")).toList();
        }
        boolean enabled = configured.stream().filter(set -> selected.contains(set.name())).flatMap(set -> set.rules().stream())
                .anyMatch(rule -> !disabled.contains(rule.id()));
        List<Path> roots = enabled ? projectSources.mainRoots() : List.of();
        List<Path> sources = MavenJavaSources.files(roots);
        try (JavaAnalysis analysis = new JavaAnalysis()) {
            StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(projectSources.base(), projectSources.output(), roots, sources,
                    basePackage, () -> projectSources.withTests(sources), new RuleSettings(settings), analysis);
            return configured.stream().flatMap(set -> selected.contains(set.name())
                    ? set.evaluate(inputs, disabled).stream()
                    : set.rules().stream().map(rule -> CheckResult.skipped(rule, set.name() + "規約セット未選択"))).toList();
        }
    }
}
