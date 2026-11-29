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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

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
        var results = new ArrayList<CheckResult>();
        Path base = project.getBasedir().toPath().toAbsolutePath().normalize();
        Path build = base.resolve(project.getBuild().getDirectory()).normalize();
        var inputs = Map.of("module", project.getArtifactId(), "javaVersion", System.getProperty("java.version"));
        try {
            var selected = ruleSets == null ? Set.of("java") : Set.copyOf(ruleSets);
            var disabled = disabledRules == null ? Set.<String>of() : Set.copyOf(disabledRules);
            if (selected.isEmpty() || !Set.of("java", "layered").containsAll(selected)) {
                throw new IllegalArgumentException("未対応または空の規約セット: " + selected);
            }
            var activeRules = List.of(Rule.IMPORTS, Rule.DOMAIN).stream()
                    .filter(rule -> selected.contains(rule.set)).toList();
            if (!activeRules.stream().map(rule -> rule.id).toList().containsAll(disabled)
                    || disabled.size() == activeRules.size()) {
                throw new IllegalArgumentException("無効なdisabledRules: " + disabled);
            }
            var roots = project.getCompileSourceRoots().stream().map(base::resolve).map(Path::normalize)
                    .filter(root -> !root.startsWith(build)).distinct().sorted().toList();
            for (Rule rule : activeRules) {
                if (project.getPackaging().equals("pom") || disabled.contains(rule.id)) {
                    results.add(CheckResult.skipped(rule, project.getPackaging().equals("pom") ? "POM module" : "disabledRules"));
                } else {
                    try {
                        List<Path> sources = sources(roots);
                        results.add(rule == Rule.IMPORTS ? ImportCheck.evaluate(base, sources)
                                : DomainCheck.evaluate(base, base.resolve(project.getBuild().getOutputDirectory()).normalize(),
                                        roots, sources, basePackage));
                    } catch (Exception e) {
                        results.add(CheckResult.error(rule, e.toString()));
                    }
                }
            }
        } catch (IllegalArgumentException e) {
            results.add(CheckResult.error(Rule.IMPORTS, e.toString()));
        }
        Reports.finish(build.resolve(Reports.DIRECTORY).resolve("results.sarif"), results, inputs, () -> Approvals.workingTree(base), getLog());
    }

    private List<Path> sources(List<Path> roots) throws IOException {
        Set<Path> sources = new TreeSet<>();
        for (Path root : roots) {
            if (Files.isDirectory(root)) {
                try (var paths = Files.walk(root)) {
                    paths.filter(Files::isRegularFile).filter(path -> path.toString().endsWith(".java"))
                            .forEach(sources::add);
                }
            }
        }
        return List.copyOf(sources);
    }
}
