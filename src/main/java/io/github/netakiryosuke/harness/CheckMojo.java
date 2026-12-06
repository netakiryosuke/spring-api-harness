package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 選択した規約セットをJavaソースとコンパイル出力に対して実行する。 */
@Mojo(name = "check", defaultPhase = LifecyclePhase.VERIFY, requiresDependencyResolution = ResolutionScope.TEST,
        threadSafe = true)
public final class CheckMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    private MavenSession session;

    /** 有効な静的規約セット。省略時はjava。 */
    @Parameter
    private List<String> ruleSets;

    /** レイヤーパッケージが属する親パッケージ。 */
    @Parameter
    private String basePackage;

    /** 有効なセットに含まれる規約の無効化。 */
    @Parameter
    private List<String> disabledRules;

    /** プロジェクト固有の命名や型の識別条件。キーは規約セット単位で定義する。 */
    @Parameter
    private Map<String, String> ruleSettings;

    @Parameter(defaultValue = "${project.build.sourceEncoding}")
    private String encoding;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        Path base = project.getBasedir().toPath().toAbsolutePath().normalize();
        Path build = base.resolve(project.getBuild().getDirectory()).normalize();
        Map<String, String> inputs = Map.of("module", project.getArtifactId(), "javaVersion", System.getProperty("java.version"));
        List<CheckResult> results;
        try {
            results = check(base, build);
        } catch (Exception e) {
            results = RuleCatalog.staticSets().stream().flatMap(set -> set.rules().stream())
                    .map(rule -> CheckResult.error(rule, e.toString())).toList();
        }
        Reports.finish(build.resolve(Reports.DIRECTORY).resolve("results.sarif"), results,
                inputs, () -> Approvals.workingTree(base), getLog());
    }

    private List<CheckResult> check(Path base, Path build) throws IOException {
        List<StaticRuleSet> configured = RuleCatalog.staticSets();
        Set<String> selected = ruleSets == null ? Set.of("java") : Set.copyOf(ruleSets);
        Set<String> known = configured.stream().map(StaticRuleSet::name).collect(Collectors.toSet());
        if (selected.isEmpty() || !known.containsAll(selected)) {
            throw new IllegalArgumentException("未対応または空の規約セット: " + selected);
        }
        Set<String> disabled = disabledRules == null ? Set.of() : Set.copyOf(disabledRules);
        Set<String> disableable = configured.stream().flatMap(set -> set.disableable().stream()).map(Rule::id)
                .collect(Collectors.toSet());
        boolean allDisabled = configured.stream().filter(set -> selected.contains(set.name())).flatMap(set -> set.rules().stream())
                .allMatch(rule -> disabled.contains(rule.id()));
        if (disabled.stream().anyMatch(id -> !RuleCatalog.isRetired(id) && !disableable.contains(id)) || allDisabled) {
            throw new IllegalArgumentException("静的検査の規約が不明、またはすべて無効です: " + disabled);
        }
        if (project.getPackaging().equals("pom")) {
            return configured.stream().flatMap(set -> set.rules().stream())
                    .map(rule -> CheckResult.skipped(rule, "POM module")).toList();
        }
        List<Path> roots = roots(base, build, project.getCompileSourceRoots());
        List<Path> sources = sources(roots);
        try (JavaAnalysis analysis = new JavaAnalysis()) {
            StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(base,
                    base.resolve(project.getBuild().getOutputDirectory()).normalize(), roots, sources, basePackage,
                    () -> javaInput(base, build, sources), ruleSettings == null ? Map.of() : Map.copyOf(ruleSettings), analysis);
            return configured.stream().flatMap(set -> selected.contains(set.name())
                    ? set.evaluate(inputs, disabled).stream()
                    : set.rules().stream().map(rule -> CheckResult.skipped(rule, set.name() + "規約セット未選択"))).toList();
        }
    }

    private StaticRuleSet.JavaInput javaInput(Path base, Path build, List<Path> main)
            throws IOException, DependencyResolutionRequiredException {
        Set<Path> mainFiles = Set.copyOf(main);
        List<Path> test = sources(roots(base, build, project.getTestCompileSourceRoots())).stream()
                .filter(file -> !mainFiles.contains(file)).toList();
        Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        return new StaticRuleSet.JavaInput(charset, List.of(
                new StaticRuleSet.SourceSet(main, JavaLanguage.options(project, session, false),
                        project.getCompileClasspathElements().stream().map(Path::of).toList()),
                new StaticRuleSet.SourceSet(test, JavaLanguage.options(project, session, true),
                        project.getTestClasspathElements().stream().map(Path::of).toList())));
    }

    private List<Path> roots(Path base, Path build, List<String> configured) {
        return configured.stream().map(base::resolve).map(Path::normalize)
                .filter(root -> !root.startsWith(build)).distinct().sorted().toList();
    }

    private List<Path> sources(List<Path> roots) throws IOException {
        Set<Path> sources = new TreeSet<>();
        for (Path root : roots) {
            if (Files.isDirectory(root)) {
                try (Stream<Path> paths = Files.walk(root)) {
                    paths.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".java"))
                            .forEach(sources::add);
                }
            }
        }
        return List.copyOf(sources);
    }
}
