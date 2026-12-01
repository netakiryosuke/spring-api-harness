package io.github.netakiryosuke.harness;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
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
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/** 選択した規約セットをJavaソースとコンパイル出力に対して実行する。 */
@Mojo(name = "check", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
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
            results = List.of(CheckResult.error(Rule.DOMAIN, e.toString()), CheckResult.error(Rule.NO_VAR, e.toString()));
        }
        Reports.finish(build.resolve(Reports.DIRECTORY).resolve("results.sarif"), results,
                inputs, () -> Approvals.workingTree(base), getLog());
    }

    private List<CheckResult> check(Path base, Path build) throws IOException {
        Set<String> selected = ruleSets == null ? Set.of("java") : Set.copyOf(ruleSets);
        if (selected.isEmpty() || !Set.of("java", "layered").containsAll(selected)) {
            throw new IllegalArgumentException("未対応または空の規約セット: " + selected);
        }
        Set<String> disabled = disabledRules == null ? Set.of() : Set.copyOf(disabledRules);
        if (disabled.stream().anyMatch(id -> !Rule.isRetired(id) && !Rule.NO_VAR.id.equals(id))
                || !selected.contains("layered") && disabled.contains(Rule.NO_VAR.id)) {
            throw new IllegalArgumentException("静的検査の規約が不明、またはすべて無効です: " + disabled);
        }
        if (project.getPackaging().equals("pom")) {
            return List.of(CheckResult.skipped(Rule.DOMAIN, "POM module"), CheckResult.skipped(Rule.NO_VAR, "POM module"));
        }
        List<Path> roots = roots(base, build, project.getCompileSourceRoots());
        List<Path> sources = sources(roots);
        return List.of(
                evaluate(Rule.DOMAIN, selected, disabled, () -> DomainCheck.evaluate(base,
                        base.resolve(project.getBuild().getOutputDirectory()).normalize(), roots, sources, basePackage)),
                evaluate(Rule.NO_VAR, selected, disabled, () -> explicitTypes(base, build, sources)));
    }

    private CheckResult explicitTypes(Path base, Path build, List<Path> main) throws IOException {
        Set<Path> mainFiles = Set.copyOf(main);
        List<Path> test = sources(roots(base, build, project.getTestCompileSourceRoots())).stream()
                .filter(file -> !mainFiles.contains(file)).toList();
        Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
        return ExplicitTypeCheck.evaluate(base, charset,
                new ExplicitTypeCheck.SourceSet(main, JavaLanguage.options(project, session, false)),
                new ExplicitTypeCheck.SourceSet(test, JavaLanguage.options(project, session, true)));
    }

    private List<Path> roots(Path base, Path build, List<String> configured) {
        return configured.stream().map(base::resolve).map(Path::normalize)
                .filter(root -> !root.startsWith(build)).distinct().sorted().toList();
    }

    private CheckResult evaluate(Rule rule, Set<String> selected, Set<String> disabled, Callable<CheckResult> check) {
        if (!selected.contains(rule.set)) {
            return CheckResult.skipped(rule, rule.set + "規約セット未選択");
        }
        if (disabled.contains(rule.id)) {
            return CheckResult.skipped(rule, "disabledRules");
        }
        try {
            return check.call();
        } catch (Exception e) {
            return CheckResult.error(rule, e.toString());
        }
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
