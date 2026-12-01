package io.github.netakiryosuke.harness;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.SourceCodeLocation;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;

import javax.lang.model.SourceVersion;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

final class DomainCheck {
    /** domainからの参照を検査する、アプリケーションのベースパッケージ直下の層。 */
    static final List<String> FORBIDDEN_TARGET_LAYERS = List.of("application", "infrastructure", "presentation");

    static CheckResult evaluate(Path base, Path output, List<Path> roots, List<Path> sources, String basePackage)
            throws IOException {
        if (basePackage == null || !SourceVersion.isName(basePackage)) {
            return CheckResult.error(Rule.DOMAIN, "layeredセットにはJavaパッケージ名のbasePackageが必要です");
        }
        JavaClasses classes = new ClassFileImporter().importPath(output);
        Set<Path> imported = new HashSet<>();
        Set<Path> coveredSources = new HashSet<>();
        for (JavaClass type : classes) {
            type.getSource().ifPresent(source -> {
                imported.add(Path.of(source.getUri()).normalize());
                source.getFileName().ifPresent(name -> {
                    Path relative = Path.of(type.getPackageName().replace('.', '/')).resolve(name);
                    roots.stream().map(root -> root.resolve(relative)).filter(Files::isRegularFile)
                            .forEach(coveredSources::add);
                });
            });
        }
        try (Stream<Path> files = Files.walk(output)) {
            if (files.filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> !path.getFileName().toString().equals("module-info.class"))
                    .anyMatch(path -> !imported.contains(path))) {
                return CheckResult.error(Rule.DOMAIN, "読み取れないクラスがあります");
            }
        }
        if (sources.isEmpty() || sources.stream()
                .filter(path -> !Set.of("package-info.java", "module-info.java").contains(path.getFileName().toString()))
                .anyMatch(path -> !coveredSources.contains(path))) {
            return CheckResult.error(Rule.DOMAIN, "Javaソースとコンパイル結果を対応付けられません");
        }
        String domain = basePackage + ".domain";
        if (classes.stream().noneMatch(type -> type.getPackageName().equals(domain)
                || type.getPackageName().startsWith(domain + "."))) {
            return CheckResult.error(Rule.DOMAIN, "対象のDomainクラスがありません: " + domain);
        }
        String[] targets = FORBIDDEN_TARGET_LAYERS.stream()
                .map(layer -> basePackage + "." + layer + "..").toArray(String[]::new);
        ArchRule rule = noClasses().that().resideInAPackage(domain + "..").should()
                .dependOnClassesThat().resideInAnyPackage(targets)
                .as(Rule.DOMAIN.description);
        EvaluationResult result = rule.evaluate(classes);
        List<CheckResult.Finding> findings = new ArrayList<>();
        result.handleViolations((Collection<Dependency> dependencies, String message) -> {
            for (Dependency dependency : dependencies) {
                SourceCodeLocation location = dependency.getSourceCodeLocation();
                Path relative = Path.of(dependency.getOriginClass().getPackageName().replace('.', '/'))
                        .resolve(location.getSourceFileName());
                String file = roots.stream().map(root -> root.resolve(relative)).filter(Files::isRegularFile)
                        .map(base::relativize).map(Path::toString).map(s -> s.replace(File.separatorChar, '/'))
                        .findFirst().orElse("");
                findings.add(new CheckResult.Finding(file, location.getLineNumber(), 0, dependency.getDescription()));
            }
        }, new Dependency[0]);
        if (result.hasViolation() && findings.isEmpty()) {
            return CheckResult.error(Rule.DOMAIN, "依存違反の診断を取得できません");
        }
        return CheckResult.completed(Rule.DOMAIN, findings);
    }

    private DomainCheck() {}
}
