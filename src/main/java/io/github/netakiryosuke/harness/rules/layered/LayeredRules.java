package io.github.netakiryosuke.harness.rules.layered;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.RuleSettings;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.ddd.DomainSettings;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.SourceCodeLocation;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Stream;

/** レイヤー間の静的依存に関する規約を、同じクラス集合に適用する。 */
public final class LayeredRules {
    private static final String NAME = "layered";
    /** domainからの参照を検査する、アプリケーションのベースパッケージ直下の層。 */
    private static final List<String> FORBIDDEN_TARGET_LAYERS = List.of("application", "infrastructure", "presentation");
    private static final List<String> DTO_SUFFIXES = List.of("Dto", "DTO", "Command");
    private static final Key<Boolean> REQUIRE_FOUR_LAYERS = new Key<>("layered.requireFourLayers", value -> switch (value) {
        case "true" -> true;
        case "false" -> false;
        default -> throw new IllegalArgumentException("layered.requireFourLayersにはtrueまたはfalseを指定してください");
    });
    private static final Key<List<String>> APPLICATION_DTOS = Key.list("layered.applicationDtoPackages");
    private static final Key<List<String>> FOREIGN_INTERNALS = Key.list("layered.foreignInternalPackages");
    private static final Key<String> SLICE_PATTERN = Key.text("layered.slicePattern");
    /** 四層構成を採用したモジュールで、各層に本番ソースの型があるか検査する。 */
    private static final DependencyCheck FOUR_LAYERS = check("four-layers",
            "presentation・application・domain・infrastructureの四層に本番の型を置く",
            "不足したパッケージに、その層の責務を持つ本番型を配置してください。",
            """
            layered.requireFourLayers=true
            src/main/java/example/
              presentation/OrderController.java
              application/PlaceOrder.java
              domain/Order.java
            """,
            """
            layered.requireFourLayers=true
            src/main/java/example/
              presentation/OrderController.java
              application/PlaceOrder.java
              domain/Order.java
              infrastructure/JdbcOrderRepository.java
            """,
            LayeredRules::checkFourLayers);

    private static final List<DependencyCheck> CHECKS = List.of(new DependencyCheck(
            new Rule(NAME, "layered.domain-dependency", "ArchUnit", false, 1,
                    "同じベースパッケージ内でdomainから" + String.join("・", FORBIDDEN_TARGET_LAYERS) + "への静的依存を禁止する",
                    "Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。",
                    new RuleExample("text",
                        "example.domain.Order -> example.infrastructure.OrderRecord",
                        "example.infrastructure.OrderRecordMapper -> example.domain.Order")),
            LayeredRules::checkDomainDependencies),
            check("direction", "レイヤー間の依存方向を守る", "許可されたレイヤーまたはPortを経由してください。",
                    "application.PlaceOrder -> infrastructure.JdbcOrderRepository",
                    "application.PlaceOrder -> domain.repository.OrderRepository",
                    LayeredRules::checkDirection),
            check("cycles", "レイヤー間の循環依存を禁止する", "依存を整理して循環を解消してください。",
                    "application.PlaceOrder -> infrastructure.JdbcOrderRepository\n"
                            + "infrastructure.JdbcOrderRepository -> application.PlaceOrder",
                    "application.PlaceOrder -> domain.repository.OrderRepository\n"
                            + "infrastructure.JdbcOrderRepository -> domain.repository.OrderRepository",
                    LayeredRules::checkCycles),
            check("module-internals", "他モジュールの非公開パッケージへの依存を禁止する",
                    "他モジュールの公開APIを参照してください。",
                    "layered.foreignInternalPackages=com.example.orders.internal\n"
                            + "billing.application.InvoiceOrder -> com.example.orders.internal.OrderLoader",
                    "billing.application.InvoiceOrder -> com.example.orders.api.OrderLookup", LayeredRules::checkModuleInternals),
            check("controller-repository", "ControllerからRepositoryに直接依存しない",
                    "ApplicationServiceを経由してください。",
                    "@RestController OrderController -> domain.repository.OrderRepository",
                    "@RestController OrderController -> application.PlaceOrder -> domain.repository.OrderRepository",
                    LayeredRules::checkControllerRepository),
            check("domain-technology", "DomainからWeb・SQL・ファイルI/O・通信に依存しない",
                    "処理をInfrastructure等へ移してください。",
                    "domain.OrderPolicy -> java.nio.file.Files.readString(path)",
                    "infrastructure.OrderPolicyLoader -> java.nio.file.Files.readString(path)\n"
                            + "infrastructure.OrderPolicyLoader -> domain.OrderPolicy.parse(text)", LayeredRules::checkTechnology),
            check("application-contract", "ApplicationのHTTP型と独自DTO・Commandを禁止する",
                    "Domain型または正式に定義したPortの契約を使ってください。専用パッケージと、Dto・DTO・Commandで終わる型名を検査します。",
                    "application/CreateOrderCommand.java: record CreateOrderCommand(String name) {}",
                    "application/PlaceOrder.java: void place(Order order)",
                    LayeredRules::checkApplicationContract), FOUR_LAYERS);

    private static DependencyCheck check(String id, String description, String guidance,
                                         String detectionExample, String complianceExample,
                                         BiFunction<Rule, CompiledSources, CheckResult> evaluation) {
        return new DependencyCheck(new Rule(NAME, "layered." + id, "ArchUnit", 1, description, guidance,
                new RuleExample("text", detectionExample, complianceExample)), evaluation);
    }

    public static final StaticRuleSet SET = new StaticRuleSet(NAME,
            CHECKS.stream().map(DependencyCheck::rule).toList(),
            Set.of(REQUIRE_FOUR_LAYERS, APPLICATION_DTOS, FOREIGN_INTERNALS, SLICE_PATTERN), LayeredRules::evaluate);

    private record DependencyCheck(Rule rule, BiFunction<Rule, CompiledSources, CheckResult> check) {}

    private record CompiledSources(Path base, List<Path> roots, String basePackage, JavaClasses classes,
                                   RuleSettings settings, Set<Path> sources) {
        List<String> portPackages() {
            return Stream.concat(DomainSettings.ports(settings, basePackage).stream(),
                    DomainSettings.portContracts(settings, basePackage).stream()).toList();
        }

        boolean in(JavaClass type, String layer) {
            return belongs(type.getPackageName(), basePackage + "." + layer);
        }
    }

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) throws IOException {
        if (!enabled.contains(FOUR_LAYERS.rule())) {
            return evaluateCompiledSources(inputs, enabled);
        }
        CheckResult inactive;
        try {
            inactive = inputs.settings().getOrDefault(REQUIRE_FOUR_LAYERS, false) ? null
                    : CheckResult.skipped(FOUR_LAYERS.rule(), REQUIRE_FOUR_LAYERS.name() + "が無効");
        } catch (IllegalArgumentException invalid) {
            inactive = CheckResult.error(FOUR_LAYERS.rule(), invalid.getMessage());
        }
        if (inactive == null) {
            return evaluateCompiledSources(inputs, enabled);
        }
        List<Rule> otherRules = enabled.stream().filter(rule -> !rule.equals(FOUR_LAYERS.rule())).toList();
        List<CheckResult> results = new ArrayList<>(evaluateCompiledSources(inputs, otherRules));
        results.add(inactive);
        return results;
    }

    private static List<CheckResult> evaluateCompiledSources(StaticRuleSet.Inputs inputs, List<Rule> enabled) throws IOException {
        if (enabled.isEmpty()) {
            return List.of();
        }
        String basePackage = inputs.basePackage();
        if (basePackage == null || !SourceVersion.isName(basePackage)) {
            return errors(enabled, "layeredセットにはJavaパッケージ名のbasePackageが必要です");
        }
        JavaClasses classes = new ClassFileImporter().importPath(inputs.output());
        String error = validateSources(inputs, classes);
        if (error != null) {
            return errors(enabled, error);
        }
        CompiledSources binaries = new CompiledSources(inputs.base(), inputs.roots(), basePackage, classes,
                inputs.settings(), Set.copyOf(inputs.sources()));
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

    private static CheckResult checkFourLayers(Rule rule, CompiledSources input) {
        Set<String> packages = new HashSet<>();
        for (JavaClass type : input.classes()) {
            type.getSource().flatMap(source -> source.getFileName()).filter(name -> !name.equals("package-info.java"))
                    .ifPresent(name -> {
                        Path relative = Path.of(type.getPackageName().replace('.', '/')).resolve(name);
                        if (input.roots().stream().map(root -> root.resolve(relative)).anyMatch(input.sources()::contains)) {
                            packages.add(type.getPackageName());
                        }
                    });
        }
        List<CheckResult.Finding> missing = Stream.concat(Stream.of("domain"), FORBIDDEN_TARGET_LAYERS.stream())
                .map(layer -> input.basePackage() + "." + layer)
                .filter(expected -> packages.stream().noneMatch(actual -> belongs(actual, expected)))
                .map(expected -> new CheckResult.Finding("pom.xml", 0, 0, "本番の型がない層: " + expected)
                        .identifiedBy(expected, rule.fingerprint("pom.xml", expected))).toList();
        return CheckResult.completed(rule, missing);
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
        ArchRule rule = ArchRuleDefinition.noClasses().that().resideInAPackage(domain + "..").should()
                .dependOnClassesThat().resideInAnyPackage(targets)
                .as(definition.description());
        return evaluateDependencyRule(definition, rule, input);
    }

    /** レイヤーの逆方向を禁止し、InfrastructureのPort契約への依存だけを正式に許可する。 */
    private static CheckResult checkDirection(Rule rule, CompiledSources input) {
        List<String> ports = input.portPackages();
        return checkEdges(rule, input, edge -> {
            JavaClass from = edge.getOriginClass();
            JavaClass to = edge.getTargetClass();
            if (input.in(from, "application")) {
                return input.in(to, "presentation") || input.in(to, "infrastructure");
            }
            if (input.in(from, "presentation")) {
                return input.in(to, "infrastructure");
            }
            return input.in(from, "infrastructure") && (input.in(to, "presentation")
                    || input.in(to, "application") && ports.stream().noneMatch(pkg -> belongs(to.getPackageName(), pkg)));
        });
    }

    /** モジュール内のスライスと依存辺をArchUnitで比較する。 */
    private static CheckResult checkCycles(Rule rule, CompiledSources input) {
        String pattern = input.settings().getOrDefault(SLICE_PATTERN, input.basePackage() + ".(*)..");
        return evaluateDependencyRule(rule, SlicesRuleDefinition.slices().matching(pattern).should().beFreeOfCycles()
                .allowEmptyShould(true), input);
    }

    /** 利用側が列挙した他モジュールの内部パッケージを境界として扱う。 */
    private static CheckResult checkModuleInternals(Rule rule, CompiledSources input) {
        List<String> internals = input.settings().getOrDefault(FOREIGN_INTERNALS, List.of());
        return internals.isEmpty() ? CheckResult.skipped(rule, "他モジュールの非公開パッケージが未設定")
                : checkEdges(rule, input, edge -> internals.stream()
                .anyMatch(pkg -> belongs(edge.getTargetClass().getPackageName(), pkg)));
    }

    /** HTTPの入口はRepositoryを直接参照せず、DomainServiceや値型は参照できる。 */
    private static CheckResult checkControllerRepository(Rule rule, CompiledSources input) {
        List<String> repositories = DomainSettings.repositories(input.settings(), input.basePackage());
        return checkEdges(rule, input, edge -> (edge.getOriginClass().isAnnotatedWith("org.springframework.stereotype.Controller")
                || edge.getOriginClass().isAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                || edge.getOriginClass().isMetaAnnotatedWith("org.springframework.stereotype.Controller"))
                && repositories.stream().anyMatch(pkg -> belongs(edge.getTargetClass().getPackageName(), pkg)));
    }

    /** DomainでJPAのマッピングは使えるが、実際にI/Oを行う型は境界の外に置く。 */
    private static CheckResult checkTechnology(Rule rule, CompiledSources input) {
        List<String> packages = List.of("org.springframework.web", "org.springframework.http", "org.springframework.jdbc",
                "jakarta.servlet", "javax.servlet", "java.sql", "javax.sql", "java.net", "java.nio.file");
        Set<String> types = Set.of("java.io.File", "java.io.FileInputStream", "java.io.FileOutputStream",
                "java.io.FileReader", "java.io.FileWriter", "java.io.RandomAccessFile",
                "jakarta.persistence.EntityManager", "jakarta.persistence.Query", "jakarta.persistence.TypedQuery",
                "javax.persistence.EntityManager", "javax.persistence.Query", "javax.persistence.TypedQuery");
        return checkEdges(rule, input, edge -> input.in(edge.getOriginClass(), "domain")
                && (types.contains(edge.getTargetClass().getName()) || packages.stream()
                .anyMatch(pkg -> belongs(edge.getTargetClass().getPackageName(), pkg))));
    }

    /** 専用パッケージへの配置と命名から、個別承認が必要なApplicationの独自契約を特定する。 */
    private static CheckResult checkApplicationContract(Rule rule, CompiledSources input) {
        List<String> ports = input.portPackages();
        List<String> dtoPackages = input.settings().getOrDefault(APPLICATION_DTOS,
                List.of(input.basePackage() + ".application.dto", input.basePackage() + ".application.command"));
        CheckResult edges = checkEdges(rule, input, edge -> input.in(edge.getOriginClass(), "application")
                && List.of("org.springframework.http", "org.springframework.web", "jakarta.servlet", "javax.servlet").stream()
                .anyMatch(pkg -> belongs(edge.getTargetClass().getPackageName(), pkg)));
        List<CheckResult.Finding> findings = new ArrayList<>(edges.findings());
        for (JavaClass type : input.classes()) {
            if (input.in(type, "application") && ports.stream().noneMatch(pkg -> belongs(type.getPackageName(), pkg))
                    && (dtoPackages.stream().anyMatch(pkg -> belongs(type.getPackageName(), pkg))
                    || !type.isInterface() && !type.isEnum() && DTO_SUFFIXES.stream().anyMatch(type.getSimpleName()::endsWith))) {
                CheckResult.Finding report = finding(input, type.getSourceCodeLocation(), type, type.getName());
                try {
                    findings.add(report.file().isEmpty() ? report : report.identifiedBy(type.getName(),
                            rule.fingerprint(report.file(), type.getName(), ContractSignature.of(type))));
                } catch (IOException e) {
                    findings.add(report);
                    return CheckResult.error(rule, findings, type.getName() + " の契約を読み取れません: " + e.getMessage());
                }
            }
        }
        return CheckResult.completed(rule, findings);
    }

    private static boolean belongs(String actual, String parent) {
        return actual.equals(parent) || actual.startsWith(parent + ".");
    }

    private static CheckResult checkEdges(Rule rule, CompiledSources input, Predicate<Dependency> test) {
        List<CheckResult.Finding> findings = new ArrayList<>();
        for (JavaClass type : input.classes()) {
            type.getDirectDependenciesFromSelf().stream().filter(test)
                    .map(edge -> dependencyFinding(rule, input, edge))
                    .forEach(findings::add);
        }
        return CheckResult.completed(rule, findings);
    }

    private static CheckResult evaluateDependencyRule(Rule definition, ArchRule rule, CompiledSources input) {
        EvaluationResult result = rule.evaluate(input.classes());
        List<CheckResult.Finding> findings = new ArrayList<>();
        result.handleViolations((Collection<Dependency> dependencies, String message) -> {
            for (Dependency dependency : dependencies) {
                findings.add(dependencyFinding(definition, input, dependency));
            }
        }, new Dependency[0]);
        if (result.hasViolation() && findings.isEmpty()) {
            return CheckResult.error(definition, "依存違反の診断を取得できません");
        }
        return CheckResult.completed(definition, findings.stream().distinct().toList());
    }

    private static CheckResult.Finding dependencyFinding(Rule rule, CompiledSources input, Dependency dependency) {
        SourceCodeLocation location = dependency.getSourceCodeLocation();
        String description = dependency.getDescription();
        CheckResult.Finding report = finding(input, location, dependency.getOriginClass(), description);
        // ArchUnitの説明には末尾にソース位置が付く。診断には残し、承認は依存元と依存先に結び付ける。
        String suffix = " in " + location;
        String target = description.endsWith(suffix)
                ? description.substring(0, description.length() - suffix.length()) : description;
        return report.file().isEmpty() ? report : report.identifiedBy(target, rule.fingerprint(report.file(), target));
    }

    private static CheckResult.Finding finding(CompiledSources input, SourceCodeLocation location, JavaClass type, String message) {
        Path relative = Path.of(type.getPackageName().replace('.', '/')).resolve(location.getSourceFileName());
        String file = input.roots().stream().map(root -> root.resolve(relative)).filter(Files::isRegularFile)
                .map(input.base()::relativize).map(Path::toString).map(s -> s.replace('\\', '/'))
                .findFirst().orElse("");
        return new CheckResult.Finding(file, location.getLineNumber(), 0, message);
    }

    private LayeredRules() {}
}
