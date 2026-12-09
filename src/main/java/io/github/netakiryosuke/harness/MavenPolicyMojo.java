package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.DependencyManagement;
import org.apache.maven.model.InputLocation;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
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
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** 有効なMavenモデルと元のPOMを照合し、利用側が採用するビルド規約を確認する。 */
@Mojo(name = "check-build", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
@SuppressWarnings("deprecation")
public final class MavenPolicyMojo extends RuleMojo {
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
        List<CheckResult> checks;
        try {
            Set<String> disabled = disabledRuleIds();
            checks = List.of(evaluate(DependencyRules.MANAGED_VERSIONS, disabled, this::managedVersions),
                    evaluate(DependencyRules.PLUGIN_VERSIONS, disabled, this::pluginVersions),
                    evaluate(DependencyRules.VERSION_PROPERTIES, disabled, this::versionProperties));
        } catch (IllegalArgumentException e) {
            checks = DependencyRules.POM.stream().map(rule -> CheckResult.error(rule, e.toString())).toList();
        }
        Reports.finish(Path.of(buildDirectory).resolve(Reports.DIRECTORY).resolve("maven.sarif"), checks,
                Map.of("module", project.getArtifactId()), () -> Approvals.workingTree(project.getBasedir().toPath()), getLog());
    }

    private static CheckResult evaluate(Rule rule, Set<String> disabled, Supplier<CheckResult> check) {
        if (disabled.contains(rule.id())) {
            return CheckResult.skipped(rule, "disabledRules");
        }
        try {
            return check.get();
        } catch (IllegalArgumentException e) {
            return CheckResult.error(rule, e.toString());
        }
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
        Map<String, Plugin> managed = project.getPluginManagement() == null
                ? Map.of() : project.getPluginManagement().getPluginsAsMap();
        return CheckResult.completed(rule, project.getBuildPlugins().stream()
                .filter(plugin -> declaredPlugin(plugin, managed.get(plugin.getKey())))
                .filter(plugin -> !present(plugin.getVersion()) || !declaredInPom(plugin.getLocation("version")))
                .map(Plugin::getKey).sorted()
                .map(key -> finding(rule, key, "MavenプラグインのバージョンをPOMで管理してください")).toList());
    }

    private static boolean declaredPlugin(Plugin plugin, Plugin managed) {
        InputLocation declaration = plugin.getLocation("");
        if (!declaredInPom(declaration)) {
            return false;
        }
        InputLocation management = managed == null ? null : managed.getLocation("");
        // A management-only entry can be copied into the effective build for lifecycle plugins.
        return management == null || management.getSource() == null
                || declaration.getLineNumber() != management.getLineNumber()
                || declaration.getColumnNumber() != management.getColumnNumber()
                || !Objects.equals(declaration.getSource().getModelId(), management.getSource().getModelId())
                || !Objects.equals(declaration.getSource().getLocation(), management.getSource().getLocation());
    }

    private static boolean declaredInPom(InputLocation location) {
        // Maven keeps the originating location when inheriting or managing a version.
        // Lifecycle defaults and versions resolved from repositories are not POM declarations.
        return location != null && location.getLineNumber() > 0 && location.getSource() != null
                && !Objects.toString(location.getSource().getModelId(), "").endsWith(":super-pom");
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
