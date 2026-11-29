package io.github.netakiryosuke.harness;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** 選択した規約セットをmainソース・コンパイル出力に対して実行する。 */
@Mojo(name = "check", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
public final class CheckMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    /** 有効な静的規約セット。省略時はjava。 */
    @Parameter
    private List<String> ruleSets;

    /** レイヤーパッケージが属する親パッケージ。 */
    @Parameter
    private String basePackage;

    /** 有効なセットに含まれる規約の無効化。 */
    @Parameter
    private List<String> disabledRules;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        Path base = project.getBasedir().toPath().toAbsolutePath().normalize();
        Path build = base.resolve(project.getBuild().getDirectory()).normalize();
        Map<String, String> inputs = Map.of("module", project.getArtifactId(), "javaVersion", System.getProperty("java.version"));
        CheckResult result;
        try {
            result = check(base, build);
        } catch (Exception e) {
            result = CheckResult.error(Rule.DOMAIN, e.toString());
        }
        Reports.finish(build.resolve(Reports.DIRECTORY).resolve("results.sarif"), List.of(result),
                inputs, () -> Approvals.workingTree(base), getLog());
    }

    private CheckResult check(Path base, Path build) throws IOException {
        Set<String> selected = ruleSets == null ? Set.of("java") : Set.copyOf(ruleSets);
        if (selected.isEmpty() || !Set.of("java", "layered").containsAll(selected)) {
            throw new IllegalArgumentException("未対応または空の規約セット: " + selected);
        }
        if (disabledRules != null && disabledRules.stream().anyMatch(id -> !Rule.RETIRED_IMPORT_RULE.equals(id))) {
            throw new IllegalArgumentException("静的検査の規約が不明、またはすべて無効です: " + disabledRules);
        }
        if (!selected.contains(Rule.DOMAIN.set)) {
            return CheckResult.skipped(Rule.DOMAIN, "layered規約セット未選択");
        }
        if (project.getPackaging().equals("pom")) {
            return CheckResult.skipped(Rule.DOMAIN, "POM module");
        }
        List<Path> roots = project.getCompileSourceRoots().stream().map(base::resolve).map(Path::normalize)
                .filter(root -> !root.startsWith(build)).distinct().sorted().toList();
        return DomainCheck.evaluate(base, base.resolve(project.getBuild().getOutputDirectory()).normalize(),
                roots, sources(roots), basePackage);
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
