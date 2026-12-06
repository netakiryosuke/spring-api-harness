package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;

import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.Profile;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 有効なMavenモデルと元のPOMを照合し、利用側が採用するビルド規約を確認する。 */
@Mojo(name = "check-build", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
@SuppressWarnings("deprecation")
public final class MavenPolicyMojo extends AbstractMojo {
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{[^{}]+}");
    private static final String BOOT_GROUP = "org.springframework.boot";
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private String buildDirectory;
    @Parameter(property = "harness.requireSpringBootManagement", defaultValue = "false")
    private boolean requireSpringBootManagement;
    @Parameter
    private List<String> versionPropertyCoordinates;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        List<CheckResult> checks = List.of(managedVersions(), pluginVersions(), versionProperties());
        Reports.finish(Path.of(buildDirectory).resolve(Reports.DIRECTORY).resolve("maven.sarif"), checks,
                Map.of("module", project.getArtifactId()), () -> Approvals.workingTree(project.getBasedir().toPath()), getLog());
    }

    private CheckResult managedVersions() {
        Rule rule = DependencyRules.MANAGED_VERSIONS;
        List<CheckResult.Finding> findings = new ArrayList<>();
        if (requireSpringBootManagement && !hasSpringBootManagement()) {
            findings.add(finding(rule, "Spring Boot dependency management", "Spring Bootの親POMまたはBOMを指定してください"));
        }
        Map<String, String> managed = new HashMap<>();
        if (project.getDependencyManagement() != null) {
            for (Dependency dependency : project.getDependencyManagement().getDependencies()) {
                managed.put(dependency.getManagementKey(), dependency.getVersion());
            }
        }
        Set<String> explicitlyVersioned = new HashSet<>();
        for (Dependency declared : declaredDependencies()) {
            if (present(declared.getVersion())) {
                explicitlyVersioned.add(declared.getManagementKey());
            }
        }
        for (Dependency dependency : project.getDependencies()) {
            String key = dependency.getManagementKey();
            if (explicitlyVersioned.contains(key) && dependency.getVersion() != null
                    && dependency.getVersion().equals(managed.get(key))) {
                findings.add(finding(rule, key, "管理版と同じ明示バージョン " + dependency.getVersion() + " を省略してください"));
            }
        }
        return CheckResult.completed(rule, findings);
    }

    private List<Dependency> declaredDependencies() {
        List<Dependency> dependencies = new ArrayList<>(project.getOriginalModel().getDependencies());
        project.getActiveProfiles().forEach(profile -> dependencies.addAll(profile.getDependencies()));
        return dependencies;
    }

    private boolean hasSpringBootManagement() {
        for (MavenProject current = project; current != null; current = current.getParent()) {
            Model model = current.getOriginalModel();
            if (model.getParent() != null && BOOT_GROUP.equals(model.getParent().getGroupId())
                    && Set.of("spring-boot-starter-parent", "spring-boot-dependencies").contains(model.getParent().getArtifactId())) {
                return true;
            }
            if (importsSpringBoot(model.getDependencyManagement()) || current.getActiveProfiles().stream()
                    .anyMatch(profile -> importsSpringBoot(profile.getDependencyManagement()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean importsSpringBoot(DependencyManagement management) {
        return management != null && management.getDependencies().stream().anyMatch(dep ->
                BOOT_GROUP.equals(dep.getGroupId()) && "spring-boot-dependencies".equals(dep.getArtifactId())
                        && "pom".equals(dep.getType()) && "import".equals(dep.getScope()));
    }

    private CheckResult pluginVersions() {
        Rule rule = DependencyRules.PLUGIN_VERSIONS;
        Set<String> declarations = new HashSet<>();
        Set<String> pinned = new HashSet<>();
        for (MavenProject current = project; current != null; current = current.getParent()) {
            Build build = current.getOriginalModel().getBuild();
            addPlugins(build, declarations, pinned);
            for (Profile profile : current.getActiveProfiles()) {
                if (profile.getBuild() != null) {
                    profile.getBuild().getPlugins().forEach(plugin -> {
                        declarations.add(plugin.getKey());
                        if (present(plugin.getVersion())) {
                            pinned.add(plugin.getKey());
                        }
                    });
                    if (profile.getBuild().getPluginManagement() != null) {
                        profile.getBuild().getPluginManagement().getPlugins().stream().filter(plugin -> present(plugin.getVersion()))
                                .map(Plugin::getKey).forEach(pinned::add);
                    }
                }
            }
        }
        return CheckResult.completed(rule, declarations.stream().filter(key -> !pinned.contains(key)).sorted()
                .map(key -> finding(rule, key, "MavenプラグインのバージョンをPOMで管理してください")).toList());
    }

    private static void addPlugins(Build build, Set<String> declarations, Set<String> pinned) {
        if (build == null) {
            return;
        }
        for (Plugin plugin : build.getPlugins()) {
            declarations.add(plugin.getKey());
            if (present(plugin.getVersion())) {
                pinned.add(plugin.getKey());
            }
        }
        if (build.getPluginManagement() != null) {
            build.getPluginManagement().getPlugins().stream().filter(plugin -> present(plugin.getVersion()))
                    .map(Plugin::getKey).forEach(pinned::add);
        }
    }

    private CheckResult versionProperties() {
        Rule rule = DependencyRules.VERSION_PROPERTIES;
        if (versionPropertyCoordinates == null || versionPropertyCoordinates.isEmpty()) {
            return CheckResult.skipped(rule, "versionPropertyCoordinatesが未設定");
        }
        Set<String> selected = Set.copyOf(versionPropertyCoordinates);
        return CheckResult.completed(rule, declaredDependencies().stream().filter(dep ->
                selected.contains(dep.getGroupId() + ":" + dep.getArtifactId()) && present(dep.getVersion())
                        && !PROPERTY.matcher(dep.getVersion()).matches())
                .map(dep -> finding(rule, dep.getManagementKey(), "明示バージョンをプロパティへ移してください: " + dep.getVersion()))
                .toList());
    }

    private CheckResult.Finding finding(Rule rule, String target, String message) {
        String file = project.getFile().getName();
        return new CheckResult.Finding(file, 0, 0, target + ": " + message)
                .identifiedBy(target, rule.fingerprint(file, target, message));
    }

    private static boolean present(String input) {
        return input != null && !input.isBlank();
    }
}
