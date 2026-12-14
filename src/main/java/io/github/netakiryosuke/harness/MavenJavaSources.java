package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Mavenで選択されたソースとコンパイラ設定を検査用の入力に変換する。 */
record MavenJavaSources(MavenProject project, MavenSession session, MavenPluginManager plugins, String encoding) {
    Path base() {
        return project.getBasedir().toPath().toAbsolutePath().normalize();
    }

    Path build() {
        return base().resolve(project.getBuild().getDirectory()).normalize();
    }

    Path output() {
        return base().resolve(project.getBuild().getOutputDirectory()).normalize();
    }

    Charset charset() {
        return encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
    }

    List<Path> mainRoots() {
        return roots(project.getCompileSourceRoots());
    }

    private List<Path> roots(List<String> configured) {
        Path build = build();
        return configured.stream().map(base()::resolve).map(Path::normalize)
                .filter(root -> !root.startsWith(build)).distinct().sorted().toList();
    }

    static List<Path> files(List<Path> roots) throws IOException {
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

    StaticRuleSet.SourceSet mainSourceSet(List<Path> files) throws IOException, DependencyResolutionRequiredException {
        return new StaticRuleSet.SourceSet(files, JavaLanguage.options(project, session, plugins, false),
                project.getCompileClasspathElements().stream().map(Path::of).toList());
    }

    StaticRuleSet.JavaInput withTests(List<Path> mainFiles) throws IOException, DependencyResolutionRequiredException {
        Set<Path> production = Set.copyOf(mainFiles);
        List<Path> testFiles = files(roots(project.getTestCompileSourceRoots())).stream()
                .filter(file -> !production.contains(file)).toList();
        return new StaticRuleSet.JavaInput(charset(), List.of(mainSourceSet(mainFiles),
                new StaticRuleSet.SourceSet(testFiles, JavaLanguage.options(project, session, plugins, true),
                        project.getTestClasspathElements().stream().map(Path::of).toList())));
    }
}
