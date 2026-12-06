package io.github.netakiryosuke.harness.rules.layered;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;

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
import java.util.function.BiFunction;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** レイヤー間の静的依存に関する規約を、同じクラス集合に適用する。 */
public final class LayeredRules {
    private static final String NAME = "layered";
    /** domainからの参照を検査する、アプリケーションのベースパッケージ直下の層。 */
    private static final List<String> FORBIDDEN_TARGET_LAYERS = List.of("application", "infrastructure", "presentation");

    private static final List<DependencyCheck> CHECKS = List.of(new DependencyCheck(
            new Rule(NAME, "layered.domain-dependency", "ArchUnit", false, 1,
                    "同じベースパッケージ内でdomainから" + String.join("・", FORBIDDEN_TARGET_LAYERS) + "への静的依存を禁止する",
                    "Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。"),
            LayeredRules::checkDomainDependencies));

    public static final StaticRuleSet SET = new StaticRuleSet(NAME,
            CHECKS.stream().map(DependencyCheck::rule).toList(), Set.of(), LayeredRules::evaluate);

    private record DependencyCheck(Rule rule, BiFunction<Rule, CompiledSources, CheckResult> check) {}

    private record CompiledSources(Path base, List<Path> roots, String basePackage, JavaClasses classes) {}

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) throws IOException {
        String basePackage = inputs.basePackage();
        if (basePackage == null || !SourceVersion.isName(basePackage)) {
            return errors(enabled, "layeredセットにはJavaパッケージ名のbasePackageが必要です");
        }
        JavaClasses classes = new ClassFileImporter().importPath(inputs.output());
        String error = validateSources(inputs, classes);
        if (error != null) {
            return errors(enabled, error);
        }
        CompiledSources binaries = new CompiledSources(inputs.base(), inputs.roots(), basePackage, classes);
        Set<Rule> active = Set.copyOf(enabled);
        return CHECKS.stream().filter(check -> active.contains(check.rule()))
                .map(check -> check.check().apply(check.rule(), binaries)).toList();
    }

    private static String validateSources(StaticRuleSet.Inputs inputs, JavaClasses classes) throws IOException {
        Set<Path> imported = new HashSet<>();
        Set<Path> coveredSources = new HashSet<>();
        for (JavaClass type : classes) {
            type.getSource().ifPresent(source -> {
                imported.add(Path.of(source.getUri()).normalize());
                source.getFileName().ifPresent(name -> {
                    Path relative = Path.of(type.getPackageName().replace('.', '/')).resolve(name);
                    inputs.roots().stream().map(root -> root.resolve(relative)).filter(Files::isRegularFile)
                            .forEach(coveredSources::add);
                });
            });
        }
        try (Stream<Path> files = Files.walk(inputs.output())) {
            if (files.filter(path -> path.toString().endsWith(".class"))
                    .filter(path -> !path.getFileName().toString().equals("module-info.class"))
                    .anyMatch(path -> !imported.contains(path))) {
                return "読み取れないクラスがあります";
            }
        }
        if (inputs.sources().isEmpty() || inputs.sources().stream()
                .filter(path -> !Set.of("package-info.java", "module-info.java").contains(path.getFileName().toString()))
                .anyMatch(path -> !coveredSources.contains(path))) {
            return "Javaソースとコンパイル結果を対応付けられません";
        }
        return null;
    }

    private static List<CheckResult> errors(List<Rule> enabled, String detail) {
        return enabled.stream().map(rule -> CheckResult.error(rule, detail)).toList();
    }

    /** ドメインモデルを外側の層の実装から独立させるため、domainから外側の層への型参照を禁止する。 */
    private static CheckResult checkDomainDependencies(Rule definition, CompiledSources input) {
        String domain = input.basePackage() + ".domain";
        if (input.classes().stream().noneMatch(type -> type.getPackageName().equals(domain)
                || type.getPackageName().startsWith(domain + "."))) {
            return CheckResult.error(definition, "対象のDomainクラスがありません: " + domain);
        }
        String[] targets = FORBIDDEN_TARGET_LAYERS.stream()
                .map(layer -> input.basePackage() + "." + layer + "..").toArray(String[]::new);
        ArchRule rule = noClasses().that().resideInAPackage(domain + "..").should()
                .dependOnClassesThat().resideInAnyPackage(targets)
                .as(definition.description());
        return evaluateDependencyRule(definition, rule, input);
    }

    private static CheckResult evaluateDependencyRule(Rule definition, ArchRule rule, CompiledSources input) {
        EvaluationResult result = rule.evaluate(input.classes());
        List<CheckResult.Finding> findings = new ArrayList<>();
        result.handleViolations((Collection<Dependency> dependencies, String message) -> {
            for (Dependency dependency : dependencies) {
                SourceCodeLocation location = dependency.getSourceCodeLocation();
                Path relative = Path.of(dependency.getOriginClass().getPackageName().replace('.', '/'))
                        .resolve(location.getSourceFileName());
                String file = input.roots().stream().map(root -> root.resolve(relative)).filter(Files::isRegularFile)
                        .map(input.base()::relativize).map(Path::toString).map(s -> s.replace(File.separatorChar, '/'))
                        .findFirst().orElse("");
                findings.add(new CheckResult.Finding(file, location.getLineNumber(), 0, dependency.getDescription()));
            }
        }, new Dependency[0]);
        if (result.hasViolation() && findings.isEmpty()) {
            return CheckResult.error(definition, "依存違反の診断を取得できません");
        }
        return CheckResult.completed(definition, findings);
    }

    private LayeredRules() {}
}
