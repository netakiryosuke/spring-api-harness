package io.github.netakiryosuke.harness.rules.ddd;

import com.sun.source.tree.*;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.RuleSettings;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.ddd.DomainSettings.EnumStorage;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.*;
import javax.lang.model.type.*;
import java.util.*;

public final class DomainRules {
    private static final String NAME = "ddd";
    /** 識別したDomain型の配置と、書き換えの少ないEntity・Value Objectの表現を揃える。 */
    static final Rule MODELS = rule("domain-model", "Domainの役割を配置で識別し、EntityとValue Objectにrecordを使う",
            "Domainに配置してrecordを使用してください。JPA Entityは通常classで構いません。",
            "package example.domain.valueobject;\n\nfinal class OrderId { private final String value = \"A1\"; }",
            "package example.domain.valueobject;\n\nrecord OrderId(String value) {}");
    /** 依存が内側の契約を向くよう、PortとRepositoryの実装をInfrastructureに置く。 */
    static final Rule PORTS = rule("port-and-repository-placement", "PortとRepositoryの契約と実装を所定の層に置く",
            "契約をインターフェースとし、実装はInfrastructureへ配置してください。",
            """
            package example.application;

            import example.domain.repository.OrderRepository;

            class JdbcOrderRepository implements OrderRepository { /* ... */ }
            """,
            """
            package example.infrastructure;

            import example.domain.repository.OrderRepository;

            class JdbcOrderRepository implements OrderRepository { /* ... */ }
            """);
    /** 技術の変更を契約に波及させないよう、HTTPや永続化APIの型を公開しない。 */
    static final Rule CONTRACTS = rule("independent-contract", "PortとDomain Repositoryに技術固有の型を公開しない",
            "Domain型または独立した契約型へ変換してください。",
            "package example.application.port;\n\ninterface OrderLookup { ResponseEntity<Order> fetch(OrderId id); }",
            "package example.application.port;\n\ninterface OrderLookup { Order fetch(OrderId id); }");
    /** DomainとSpring DataでRepositoryのコレクション操作の語彙と型を揃える。 */
    static final Rule CRUD = rule("repository-signature", "Repositoryの操作をSpring Dataの命名と型に合わせる",
            "Spring DataのCRUDまたは派生クエリで表せる名前、引数、戻り値にしてください。",
            "package example.domain.repository;\n\ninterface OrderRepository { void approveOrders(); }",
            "package example.domain.repository;\n\ninterface OrderRepository { Optional<Order> findById(OrderId id); }");
    /** 時計を注入してテストで固定できるよう、業務コードでJDKの現在時刻を直接読まない。 */
    static final Rule CLOCK = new Rule(NAME, "ddd.clock", "javac", 2,
            "業務コードでClockを経由する",
            "Clockを注入し、now(clock)またはclock.instant()を使用してください。メソッド参照でもClockを経由してください。",
            new RuleExample("java", "Supplier<Instant> now = Instant::now;", "Supplier<Instant> now = clock::instant;"));
    /** 外部通信と永続化処理の詳細を内側の層に漏らさない。 */
    static final Rule ADAPTERS = rule("infrastructure-access", "永続化・外部HTTPクライアントをInfrastructureに置く",
            "DomainのRepositoryまたはApplicationのPortを介してください。",
            "package example.application;\n\nclass PlaceOrder { private JdbcClient jdbcClient; }",
            "package example.application;\n\nclass PlaceOrder { private OrderRepository repository; }");
    /** 列挙の並び替えや命名変更による永続データの破損を、利用側の保存形式に合わせて防ぐ。 */
    static final Rule ENUMS = rule("enum-persistence", "Enumの永続化を選択した保存形式に揃える",
            "指定したEnumerated形式またはConvertを使用してください。",
            "// ddd.enumStorage=string を指定したフィールドアクセスのJPA Entity\nOrderStatus status;",
            "// 同じEntityのフィールド\n@Enumerated(EnumType.STRING)\nOrderStatus status;");

    private static final List<Rule> RULES = List.of(MODELS, PORTS, CONTRACTS, CRUD, CLOCK, ADAPTERS, ENUMS);
    public static final StaticRuleSet SET = new StaticRuleSet(NAME, RULES, DomainSettings.KEYS, DomainRules::evaluate);
    private static final Set<String> JPA_ENTITY = Set.of("jakarta.persistence.Entity", "javax.persistence.Entity");
    private static final Set<String> JPA_MAPPED_SUPERCLASS = Set.of("jakarta.persistence.MappedSuperclass", "javax.persistence.MappedSuperclass");
    private static final Set<String> JPA_ID = Set.of("jakarta.persistence.Id", "javax.persistence.Id",
            "jakarta.persistence.EmbeddedId", "javax.persistence.EmbeddedId");
    private static final String FIELD_ACCESS = "FIELD";
    private static final String PROPERTY_ACCESS = "PROPERTY";
    private static final Set<String> DATE_FACTORIES = Set.of("java.time.Instant", "java.time.LocalDate", "java.time.LocalDateTime",
            "java.time.LocalTime", "java.time.OffsetDateTime", "java.time.OffsetTime", "java.time.ZonedDateTime",
            "java.time.Year", "java.time.YearMonth", "java.time.MonthDay");
    private static final List<String> STORAGE_TYPES = List.of("jakarta.persistence.EntityManager", "javax.persistence.EntityManager",
            "org.springframework.jdbc.core.simple.JdbcClient", "org.springframework.jdbc.core.JdbcOperations",
            "org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations", "org.springframework.data.repository.Repository");
    private static final List<String> CLIENT_TYPES = List.of("java.net.http.HttpClient", "org.springframework.web.client.RestOperations",
            "org.springframework.web.client.RestClient", "org.springframework.web.reactive.function.client.WebClient");
    private static final List<String> TECHNICAL_PACKAGES = List.of("org.springframework.http", "org.springframework.web",
            "java.net.http", "java.sql", "javax.sql", "org.springframework.data.jpa", "jakarta.persistence", "javax.persistence");

    private static Rule rule(String id, String description, String guidance, String detectionExample, String complianceExample) {
        return new Rule(NAME, "ddd." + id, "javac", 1, description, guidance,
                new RuleExample("java", detectionExample, complianceExample));
    }

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) {
        if (inputs.basePackage() == null || !javax.lang.model.SourceVersion.isName(inputs.basePackage())) {
            return enabled.stream().map(rule -> CheckResult.error(rule, "dddセットにはbasePackageが必要です")).toList();
        }
        List<Rule> active = new ArrayList<>(enabled);
        List<CheckResult> result = new ArrayList<>();
        if (enabled.contains(ENUMS)) {
            try {
                if (inputs.settings().get(DomainSettings.ENUM_STORAGE) == null) {
                    active.remove(ENUMS);
                    result.add(CheckResult.skipped(ENUMS, "ddd.enumStorageが未設定"));
                }
            } catch (IllegalArgumentException invalid) {
                active.remove(ENUMS);
                result.add(CheckResult.error(ENUMS, invalid.getMessage()));
            }
        }
        Map<Rule, JavaAnalysis.Check> checks = new HashMap<>();
        for (Rule rule : active) {
            checks.put(rule, (unit, findings) -> new Inspector(unit, rule, findings).scan(unit.tree(), null));
        }
        result.addAll(JavaAnalysis.evaluate(inputs, active, false, checks));
        return result;
    }

    private static final class Inspector extends SourceScanner {
        private final String base;
        private final List<String> repositories;
        private final List<String> ports;
        private final List<String> portContracts;
        private final List<String> entities;
        private final List<String> values;
        private final List<String> aggregates;
        private final List<String> services;
        private final List<String> clients;

        Inspector(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings) {
            super(unit, rule, findings);
            base = unit.inputs().basePackage();
            RuleSettings settings = unit.inputs().settings();
            repositories = DomainSettings.repositories(settings, base);
            ports = DomainSettings.ports(settings, base);
            portContracts = DomainSettings.portContracts(settings, base);
            entities = settings.getOrDefault(DomainSettings.ENTITIES, List.of(base + ".domain.entity"));
            values = settings.getOrDefault(DomainSettings.VALUES, List.of(base + ".domain.valueobject"));
            aggregates = settings.getOrDefault(DomainSettings.AGGREGATES, List.of(base + ".domain.aggregate"));
            services = settings.getOrDefault(DomainSettings.SERVICES, List.of(base + ".domain.service"));
            clients = settings.getOrDefault(DomainSettings.CLIENTS, List.of());
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            if (currentElement() instanceof TypeElement type) {
                String pkg = pkg(type);
                if (rule.equals(MODELS) && (in(pkg, entities) || in(pkg, values) || in(pkg, aggregates) || in(pkg, services))) {
                    if (!in(pkg, base + ".domain")) {
                        report(node, "識別したDomain型をDomainに配置してください");
                    }
                    if (type.getKind() == ElementKind.CLASS
                            && (in(pkg, values) || in(pkg, entities) && !jpaManagedType(type))) {
                        report(node, "識別したEntityまたはValue Objectをrecordで宣言してください");
                    }
                }
                if (rule.equals(PORTS)) {
                    checkPlacement(node, type, pkg);
                }
                if (rule.equals(CONTRACTS) && (in(pkg, ports) || in(pkg, repositories))
                        && type.getInterfaces().stream().anyMatch(this::technical)) {
                    report(node, "契約の継承に永続化または外部連携の型があります");
                }
            }
            return super.visitClass(node, unused);
        }

        private void checkPlacement(ClassTree node, TypeElement type, String pkg) {
            boolean repository = in(pkg, repositories);
            if (repository && (!type.getKind().isInterface() || !in(pkg, base + ".domain"))) {
                report(node, "Domain RepositoryはDomainのインターフェースとして宣言してください");
            }
            boolean port = in(pkg, ports) && !in(pkg, portContracts) && type.getKind() != ElementKind.RECORD
                    && type.getKind() != ElementKind.ENUM;
            if (port && (!type.getKind().isInterface() || !in(pkg, base + ".application"))) {
                report(node, "ApplicationPortはApplicationのインターフェースとして宣言してください");
            }
            if (!type.getKind().isInterface() && !in(pkg, base + ".infrastructure")
                    && inheritsBusinessInterface(type.asType(), new HashSet<>())) {
                report(node, "PortまたはRepositoryの実装をInfrastructureへ配置してください");
            }
        }

        private boolean inheritsBusinessInterface(TypeMirror type, Set<String> visited) {
            for (TypeMirror declared : unit.types().directSupertypes(type)) {
                Element parent = unit.types().asElement(declared);
                if (parent != null && visited.add(name(parent))) {
                    if (parent.getKind().isInterface() && (in(pkg(parent), repositories) || in(pkg(parent), ports))
                            && !in(pkg(parent), portContracts) || inheritsBusinessInterface(declared, visited)) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            if (currentElement() instanceof ExecutableElement method && method.getKind() == ElementKind.METHOD) {
                Element owner = method.getEnclosingElement();
                String pkg = pkg(owner);
                if (rule.equals(CONTRACTS) && (in(pkg, ports) || in(pkg, repositories))
                        && (technical(method.getReturnType()) || method.getParameters().stream().anyMatch(p -> technical(p.asType())))) {
                    report(node, "PortまたはRepositoryのシグネチャに技術固有の型があります");
                }
                if (rule.equals(CRUD) && owner.getKind().isInterface() && (in(pkg, repositories)
                        || subtype(owner.asType(), "org.springframework.data.repository.Repository"))) {
                    RepositorySignatures.violation(unit, method, type -> in(pkg(type), entities) || annotated(type, JPA_ENTITY))
                            .ifPresent(message -> report(node, message));
                }
                if (rule.equals(ENUMS) && jpaManagedType(owner) && method.getParameters().isEmpty()
                        && method.getSimpleName().toString().startsWith("get")
                        && !method.getModifiers().contains(Modifier.STATIC) && enumAccess(method).equals(PROPERTY_ACCESS)) {
                    checkEnum(node, method.getReturnType(), method);
                }
            }
            return super.visitMethod(node, unused);
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            if (currentElement() instanceof VariableElement field) {
                String pkg = pkg(field);
                if (rule.equals(CONTRACTS) && in(pkg, ports) && field.getKind().isField() && technical(field.asType())) {
                    report(node, "Portの契約型に技術固有型を保持しています");
                }
                if (rule.equals(ENUMS) && field.getKind() == ElementKind.FIELD
                        && jpaManagedType(field.getEnclosingElement())
                        && enumAccess(field).equals(FIELD_ACCESS)
                        && !field.getModifiers().contains(Modifier.STATIC) && !field.getModifiers().contains(Modifier.TRANSIENT)) {
                    checkEnum(node, field.asType(), field);
                }
                if (rule.equals(ADAPTERS) && field.getKind().isField() && business(pkg)
                        && physicalDependency(field.asType())) {
                    report(node, "業務層のフィールドが永続化・外部通信の実装に依存しています");
                }
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (currentElement() instanceof ExecutableElement method) {
                checkClock(node, method);
                if (rule.equals(ADAPTERS) && business(sourcePackage()) && physicalDependency(method.getEnclosingElement().asType())) {
                    report(node, "業務層から永続化・外部通信の実装を呼び出しています");
                }
            }
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree node, Void unused) {
            if (rule.equals(CLOCK) && currentElement() instanceof ExecutableElement method) {
                checkClock(node, method);
            }
            return super.visitMemberReference(node, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree node, Void unused) {
            if (rule.equals(ADAPTERS) && currentElement() instanceof ExecutableElement constructor
                    && business(sourcePackage()) && physicalDependency(constructor.getEnclosingElement().asType())) {
                report(node, "業務層から永続化・外部通信の実装を生成しています");
            }
            return super.visitNewClass(node, unused);
        }

        private void checkClock(Tree node, ExecutableElement method) {
            if (rule.equals(CLOCK) && in(sourcePackage(), List.of(base + ".application", base + ".domain"))
                    && method.getSimpleName().contentEquals("now") && DATE_FACTORIES.contains(name(method.getEnclosingElement()))
                    && method.getParameters().stream().noneMatch(p -> subtype(p.asType(), "java.time.Clock"))) {
                report(node, "Clockを指定しない現在時刻の取得です");
            }
        }

        private void checkEnum(Tree node, TypeMirror type, Element member) {
            if (unit.types().asElement(type) instanceof TypeElement entityEnum && entityEnum.getKind() == ElementKind.ENUM
                    && !annotated(member, Set.of("jakarta.persistence.Transient", "javax.persistence.Transient"))) {
                EnumStorage format = unit.inputs().settings().get(DomainSettings.ENUM_STORAGE);
                boolean converted = member.getAnnotationMirrors().stream()
                        .filter(annotation -> isJpaAnnotation(annotation, "Convert"))
                        .anyMatch(annotation -> annotation.getElementValues().entrySet().stream()
                                .noneMatch(entry -> entry.getKey().getSimpleName().contentEquals("disableConversion")
                                        && Boolean.TRUE.equals(entry.getValue().getValue())));
                String enumType = annotationValue(member, "Enumerated");
                if (format == EnumStorage.CONVERTER ? !converted : converted
                        || !format.name().equalsIgnoreCase(enumType.isEmpty() ? "ORDINAL" : enumType)) {
                    report(node, "Enumの保存形式が " + format.name().toLowerCase(Locale.ROOT) + " と一致しません");
                }
            }
        }

        private String enumAccess(Element member) {
            String mode = annotationValue(member, "Access");
            if (!mode.isEmpty()) {
                return mode;
            }
            Element owner = member.getEnclosingElement();
            mode = annotationValue(owner, "Access");
            if (!mode.isEmpty()) {
                return mode;
            }
            boolean mappedGetter = false;
            boolean mappedField = false;
            for (Element current = owner; current instanceof TypeElement type;
                    current = unit.types().asElement(type.getSuperclass())) {
                for (Element candidate : type.getEnclosedElements()) {
                    if (annotated(candidate, JPA_ID)) {
                        return candidate.getKind() == ElementKind.METHOD ? PROPERTY_ACCESS : FIELD_ACCESS;
                    }
                    boolean mapped = candidate.getAnnotationMirrors().stream().anyMatch(annotation ->
                            isJpaAnnotation(annotation, "Enumerated") || isJpaAnnotation(annotation, "Convert")
                                    || isJpaAnnotation(annotation, "Column") || isJpaAnnotation(annotation, "Basic"));
                    mappedGetter |= mapped && candidate.getKind() == ElementKind.METHOD;
                    mappedField |= mapped && candidate.getKind() == ElementKind.FIELD;
                }
            }
            if (mappedGetter != mappedField) {
                return mappedGetter ? PROPERTY_ACCESS : FIELD_ACCESS;
            }
            // A mapped superclass may take its default access from an Entity declared elsewhere.
            return annotated(owner, JPA_MAPPED_SUPERCLASS) ? "" : FIELD_ACCESS;
        }

        private static boolean jpaManagedType(Element type) {
            return annotated(type, JPA_ENTITY) || annotated(type, JPA_MAPPED_SUPERCLASS);
        }

        private static String annotationValue(Element member, String suffix) {
            return member.getAnnotationMirrors().stream()
                    .filter(a -> isJpaAnnotation(a, suffix))
                    .flatMap(a -> a.getElementValues().values().stream()).findFirst().map(a -> a.getValue().toString()).orElse("");
        }

        private static boolean isJpaAnnotation(AnnotationMirror annotation, String suffix) {
            String name = annotationName(annotation);
            return name.equals("jakarta.persistence." + suffix) || name.equals("javax.persistence." + suffix);
        }

        private boolean technical(TypeMirror type) {
            if (type instanceof ArrayType array) {
                return technical(array.getComponentType());
            }
            if (type instanceof WildcardType wildcard) {
                return technical(wildcard.getExtendsBound()) || technical(wildcard.getSuperBound());
            }
            return type instanceof DeclaredType declared && (physicalDependency(type)
                    || in(pkg(declared.asElement()), TECHNICAL_PACKAGES) && !annotated(declared.asElement(), JPA_ENTITY)
                    || declared.getTypeArguments().stream().anyMatch(this::technical));
        }

        private boolean physicalDependency(TypeMirror type) {
            return STORAGE_TYPES.stream().anyMatch(api -> subtype(type, api))
                    || CLIENT_TYPES.stream().anyMatch(api -> subtype(type, api))
                    || type instanceof DeclaredType declared && in(pkg(declared.asElement()), clients);
        }

        private boolean business(String pkg) {
            return in(pkg, List.of(base + ".domain", base + ".application", base + ".presentation"));
        }

        private String sourcePackage() {
            return unit.tree().getPackageName() == null ? "" : unit.tree().getPackageName().toString();
        }

        private String pkg(Element element) {
            return unit.elements().getPackageOf(element).getQualifiedName().toString();
        }

        private static boolean in(String pkg, List<String> packages) {
            return packages.stream().anyMatch(name -> in(pkg, name));
        }

        private static boolean in(String pkg, String name) {
            return pkg.equals(name) || pkg.startsWith(name + ".");
        }
    }

    private DomainRules() {}
}
