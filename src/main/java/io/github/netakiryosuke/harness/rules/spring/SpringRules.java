package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.ddd.DomainSettings;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.io.IOException;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/** Springアプリの注入、トランザクション、REST境界で共有する型ベースの規約。 */
public final class SpringRules {
    private static final String NAME = "spring";
    /** Beanの依存関係を型と構築時に明示するため、フィールド・メソッドによる注入と冗長なAutowiredを検出する。 */
    static final Rule INJECTION = rule("constructor-injection", "本番Beanはコンストラクタで依存を受け取る",
            "フィールドとメソッドでの注入をコンストラクタに移してください。",
            "@Autowired\nprivate OrderRepository repository;",
            """
            private final OrderRepository repository;

            OrderService(OrderRepository repository) {
                this.repository = repository;
            }
            """);
    /** ライフサイクルやAdviceが適用されるよう、業務コードから管理Beanの直接生成・検索を検出する。 */
    static final Rule LOCATOR = rule("no-service-locator", "業務コードでBeanを直接生成・検索しない",
            "Springが管理するBeanをコンストラクタに注入してください。",
            "// Applicationの処理\nbeanFactory.getBean(OrderValidator.class).validate(order);",
            "// コンストラクタから受け取った validator を使う\nvalidator.validate(order);");
    /** 文字列への結合を減らすため、注入箇所で直接指定したQualifierを検出する。 */
    static final Rule QUALIFIER = rule("typed-qualifier", "注入箇所のQualifierを型付き注釈にする",
            "Qualifierをメタアノテーションとする型付き注釈を定義してください。",
            "OrderService(@Qualifier(\"orders\") OrderRepository repository) { /* ... */ }",
            """
            @Qualifier
            @Retention(RetentionPolicy.RUNTIME)
            @interface ForOrders {}

            OrderService(@ForOrders OrderRepository repository) { /* ... */ }
            """);
    /** 設定の所在と型を明示するため、直接取得と利用側が型を指定した設定フィールドを調べる。 */
    static final Rule PROPERTIES = new Rule(NAME, "spring.structured-properties", "javac / Spring", 2,
            "設定をConfigurationPropertiesで型付きに管理する",
            "設定はConfigurationPropertiesにまとめ、利用側が指定した設定項目の型に合わせてください。",
            new RuleExample("java",
                "@Value(\"${orders.timeout}\")\nprivate Duration timeout;",
                """
                @ConfigurationProperties("orders")
                class OrderProperties {
                    private Duration timeout;

                    public Duration getTimeout() { return timeout; }
                    public void setTimeout(Duration timeout) { this.timeout = timeout; }
                }
                """));
    /** 循環したBean構成を隠さないため、application設定の循環参照許可を検出する。 */
    static final Rule CIRCULAR = new Rule(NAME, "spring.no-circular-references", "javac / Spring", 1,
            "アプリケーション設定で循環参照を許可しない",
            "循環依存を解消し、spring.main.allow-circular-references=trueを取り除いてください。",
            new RuleExample("properties",
                "spring.main.allow-circular-references=true",
                "spring.main.allow-circular-references=false"));
    /** DB更新をユースケース単位で完了できるよう、既知の書き込みを追跡し境界の注釈を確認する。 */
    static final Rule TRANSACTION = rule("transaction-boundary", "既知のDB書き込みを行うApplicationServiceにトランザクション境界を置く",
            "書き込みを含むユースケースの型またはメソッドに@Transactionalを付けてください。",
            """
            // application層の@Service。repositoryはCrudRepositoryで、クラスに@Transactionalはない
            public void place(Order order) { repository.save(order); }
            """,
            "@Transactional\npublic void place(Order order) { repository.save(order); }");
    /** プロキシで扱えないクラス・メソッド宣言や、同一Bean内の自己呼び出しを検出する。 */
    static final Rule PROXY = rule("proxy-boundary", "TransactionalとAsyncのプロキシを経由する",
            "別Beanから呼び出し、クラスプロキシを使う場合はクラスと対象メソッドからfinalを外してください。",
            """
            public void place(Order order) { this.saveOrder(order); }

            @Transactional
            public void saveOrder(Order order) { repository.save(order); }
            """,
            """
            // writerは@TransactionalのsaveOrderを持つ別Bean
            public void place(Order order) { writer.saveOrder(order); }
            """);
    /** Controllerから操作を探しやすくするため、単一のHTTP動詞を宣言とメソッド名で照合する。 */
    static final Rule METHODS = rule("http-method-name", "HTTP Mappingに対応するメソッド名を使う",
            "get、post、put、patch、deleteなど、対応するHTTP動詞を使用してください。",
            "@GetMapping(\"/orders\")\nList<Order> list() { return listOrders.get(); }",
            "@GetMapping(\"/orders\")\nList<Order> get() { return listOrders.get(); }");
    /** APIの必要性が確認されたときだけ専用の契約型を導入するよう、REST入出力の型を検査する。 */
    static final Rule DTO = rule("rest-domain-contract", "RESTのリクエストボディ・レスポンスに専用DTOを作らない",
            "Domain型を使い、専用DTOが必要な場合は個別申請してください。",
            """
            // @RestControllerでpresentation層のCreateOrderRequestを使用
            @PostMapping("/orders")
            void post(@Valid @RequestBody CreateOrderRequest order) { /* ... */ }
            """,
            "@PostMapping(\"/orders\")\nvoid post(@Valid @RequestBody Order order) { /* ... */ }");
    /** HTTPの入口と永続化を分離するため、ControllerがSQLを実行する型を直接呼ぶ箇所を検出する。 */
    static final Rule SQL = rule("controller-no-sql", "ControllerからSQLを直接実行しない",
            "ApplicationServiceとInfrastructureを経由してください。",
            "@GetMapping(\"/orders\")\nList<Order> get() { return jdbcClient.sql(query).query(Order.class).list(); }",
            "@GetMapping(\"/orders\")\nList<Order> get() { return listOrders.get(); }");
    /** リクエストの制約が実際に呼ばれるよう、識別したボディの検証宣言とパス変数の形式を確認する。 */
    static final Rule VALIDATION = rule("rest-input", "RESTボディのBean Validationと選択したパス変数の形式を使う",
            "必要な入力制約を有効にし、パス変数は選択された契約に合わせてください。",
            """
            // OrderにはBean Validation制約がある
            @PostMapping("/orders")
            void post(@RequestBody Order order) { /* ... */ }
            """,
            "@PostMapping(\"/orders\")\nvoid post(@Valid @RequestBody Order order) { /* ... */ }");
    /** ボディの入力条件を明示するため、RequestBodyのクラスやrecordに有効なBean Validation制約があるか調べる。 */
    static final Rule BODY_CONSTRAINTS = rule("request-body-constraints", "RequestBodyのオブジェクトにBean Validation制約を定義する",
            "ボディ型や検証対象のプロパティに入力条件を表す制約を宣言してください。制約が不要な場合は個別申請できます。",
            "// @RequestBodyで受け取る型\nrecord Order(String name) {}",
            "record Order(@NotBlank String name) {}");
    /** APIのURLに一貫性を持たせるため、型とメソッドで決まるパスを指定の形式と照合する。 */
    static final Rule PATH = rule("rest-path", "APIパスを設定した命名形式にする",
            "Mappingのパスを利用側の命名規約に合わせてください。",
            "// spring.pathPattern=/[a-z/-]+\n@GetMapping(\"/OrderItems\")",
            "// spring.pathPattern=/[a-z/-]+\n@GetMapping(\"/order-items\")");
    /** エラー応答の形式を統一するため、例外ハンドラーの場所と宣言上の戻り値を確認する。 */
    static final Rule ERRORS = rule("problem-detail", "共通のAdviceでProblemDetailによるエラー応答を組み立てる",
            "例外処理をRestControllerAdviceに集約し、ProblemDetailまたはErrorResponseを使ってください。",
            """
            @RestController
            class OrderController {
                @ExceptionHandler(OrderNotFoundException.class)
                ResponseEntity<String> handle() { return ResponseEntity.notFound().build(); }
            }
            """,
            """
            @RestControllerAdvice
            class OrderErrors {
                @ExceptionHandler(OrderNotFoundException.class)
                ProblemDetail handle() { return ProblemDetail.forStatus(HttpStatus.NOT_FOUND); }
            }
            """);

    private static final List<Rule> RULES = List.of(INJECTION, LOCATOR, QUALIFIER, PROPERTIES, TRANSACTION, PROXY,
            METHODS, DTO, SQL, VALIDATION, BODY_CONSTRAINTS, PATH, ERRORS, CIRCULAR);
    private static final Key<List<String>> REST_DTOS = Key.list("spring.restDtoPackages");
    private static final Key<Pattern> PATH_PATTERN = new Key<>("spring.pathPattern", Pattern::compile);
    private static final Key<Pattern> VARIABLE_PATTERN = new Key<>("spring.pathVariablePattern", Pattern::compile);
    private static final Key<List<String>> DURATIONS = Key.list("spring.durationProperties");
    private static final Key<List<String>> SIZES = Key.list("spring.sizeProperties");
    private static final Key<Boolean> ASPECTJ = new Key<>("spring.adviceMode", "aspectj"::equalsIgnoreCase);
    public static final StaticRuleSet SET = new StaticRuleSet(NAME, RULES,
            Set.of(REST_DTOS, PATH_PATTERN, VARIABLE_PATTERN, DURATIONS, SIZES, ASPECTJ,
                    SpringConfiguration.PROXY_TARGET_CLASS, SpringConfiguration.CONFIGURATION_DIRECTORY), SpringRules::evaluate);

    private static final Set<String> AUTOWIRED = Set.of("org.springframework.beans.factory.annotation.Autowired");
    private static final Set<String> INJECT = Set.of(AUTOWIRED.iterator().next(), "jakarta.inject.Inject", "javax.inject.Inject",
            "jakarta.annotation.Resource", "javax.annotation.Resource");
    private static final Set<String> QUALIFIED = Set.of("org.springframework.beans.factory.annotation.Qualifier");
    private static final Set<String> COMPONENT = Set.of("org.springframework.stereotype.Component", "jakarta.inject.Named");
    private static final Set<String> CONFIGURATION = Set.of("org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.AutoConfiguration");
    private static final Set<String> VALUE = Set.of("org.springframework.beans.factory.annotation.Value");
    private static final Set<String> CONFIG_PROPERTIES = Set.of("org.springframework.boot.context.properties.ConfigurationProperties");
    private static final Set<String> TRANSACTIONAL = Set.of("org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional", "javax.transaction.Transactional");
    private static final Set<String> PROXIED = Set.of("org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional", "javax.transaction.Transactional", "org.springframework.scheduling.annotation.Async");
    private static final String PROXYABLE = "org.springframework.context.annotation.Proxyable";
    private static final Set<String> CONTROLLER = Set.of("org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController");
    private static final Set<String> REST = Set.of("org.springframework.web.bind.annotation.RestController",
            "org.springframework.web.bind.annotation.ResponseBody");
    private static final Set<String> ADVICE = Set.of("org.springframework.web.bind.annotation.RestControllerAdvice");
    private static final Set<String> EXCEPTION_HANDLER = Set.of("org.springframework.web.bind.annotation.ExceptionHandler");
    private static final String WEB = "org.springframework.web.bind.annotation.";
    private static final Map<String, String> HTTP_METHOD = Map.of("GetMapping", "get", "PostMapping", "post",
            "PutMapping", "put", "PatchMapping", "patch", "DeleteMapping", "delete");
    private static final String REQUEST_MAPPING = WEB + "RequestMapping";
    private static final Set<String> COMPOSED_MAPPINGS = Set.of(WEB + "GetMapping", WEB + "PostMapping",
            WEB + "PutMapping", WEB + "PatchMapping", WEB + "DeleteMapping");
    private static final Set<String> JDBC_APIS = Set.of("org.springframework.jdbc.core.JdbcOperations",
            "org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations", "org.springframework.jdbc.core.simple.JdbcClient");
    private static final Set<String> ENTITY_MANAGER = Set.of("jakarta.persistence.EntityManager", "javax.persistence.EntityManager");
    private static final Set<String> BODY_VALIDATION = Set.of("jakarta.validation.Valid", "javax.validation.Valid",
            "org.springframework.validation.annotation.Validated");

    private static Rule rule(String id, String description, String guidance, String detectionExample, String complianceExample) {
        return new Rule(NAME, "spring." + id, "javac / Spring", 1, description, guidance,
                new RuleExample("java", detectionExample, complianceExample));
    }

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) {
        List<CheckResult> results = new ArrayList<>();
        SpringConfiguration.ProxyMode proxyMode = configuredProxyMode(inputs, enabled, results);
        Map<Rule, JavaAnalysis.Check> checks = new HashMap<>();
        for (Rule rule : enabled) {
            checks.put(rule, (unit, findings) -> new Inspector(unit, rule, findings, proxyMode).scan(unit.tree(), null));
        }
        List<Rule> sourceRules = enabled.stream().filter(rule -> !rule.equals(CIRCULAR)
                && (!rule.equals(PATH) || inputs.settings().contains(PATH_PATTERN))
                && results.stream().noneMatch(result -> result.rule().equals(rule))).toList();
        results.addAll(JavaAnalysis.evaluate(inputs, sourceRules, false, checks));
        if (enabled.contains(PATH) && !inputs.settings().contains(PATH_PATTERN)) {
            results.add(CheckResult.skipped(PATH, "spring.pathPatternが未設定"));
        }
        if (enabled.contains(CIRCULAR)) {
            results.add(SpringConfiguration.circularReferences(inputs, CIRCULAR));
        }
        return results;
    }

    private static SpringConfiguration.ProxyMode configuredProxyMode(StaticRuleSet.Inputs inputs, List<Rule> enabled,
                                                                    List<CheckResult> results) {
        if (enabled.contains(PROXY) && !inputs.settings().getOrDefault(ASPECTJ, false)) {
            try {
                return SpringConfiguration.proxyMode(inputs);
            } catch (IOException | RuntimeException failure) {
                results.add(CheckResult.error(PROXY, failure.toString()));
            }
        }
        return SpringConfiguration.ProxyMode.DEFAULT;
    }

    private static final class Inspector extends SourceScanner {
        private final SpringConfiguration.ProxyMode configuredProxyMode;

        Inspector(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings,
                  SpringConfiguration.ProxyMode configuredProxyMode) {
            super(unit, rule, findings);
            this.configuredProxyMode = configuredProxyMode;
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            if (currentElement() instanceof TypeElement type) {
                if (rule.equals(PROPERTIES)) {
                    checkProperties(node, type);
                }
                if (rule.equals(PROXY) && proxyMode() && type.getModifiers().contains(Modifier.FINAL)
                        && annotated(type, COMPONENT)) {
                    ElementFilter.methodsIn(unit.elements().getAllMembers(type)).stream()
                            .filter(method -> !method.getEnclosingElement().equals(type)
                                    && !method.getModifiers().contains(Modifier.ABSTRACT)
                                    && !name(method.getEnclosingElement()).equals("java.lang.Object"))
                            .forEach(method -> checkFinalBoundary(node, method, type));
                }
                if (httpRule() && annotated(type, CONTROLLER)) {
                    ElementFilter.methodsIn(unit.elements().getAllMembers(type)).stream()
                            .filter(method -> !method.getEnclosingElement().equals(type)
                                    && !method.getModifiers().contains(Modifier.ABSTRACT))
                            .forEach(method -> checkHttp(node, method, type));
                }
            }
            return super.visitClass(node, unused);
        }

        private void checkProperties(ClassTree node, TypeElement type) {
            if (type.getAnnotationMirrors().stream().noneMatch(annotation -> CONFIG_PROPERTIES.contains(annotationName(annotation)))) {
                return;
            }
            for (Key<List<String>> setting : List.of(DURATIONS, SIZES)) {
                List<String> fields = unit.inputs().settings().getOrDefault(setting, List.of());
                String expected = setting == DURATIONS ? "java.time.Duration" : "org.springframework.util.unit.DataSize";
                node.getMembers().stream().filter(VariableTree.class::isInstance).map(VariableTree.class::cast)
                        .filter(field -> fields.contains(field.getName().toString()) && !subtype(unit.trees().getTypeMirror(TreePath.getPath(unit.tree(), field.getType())), expected))
                        .forEach(field -> report(field, "設定値の型を " + expected + " にしてください"));
            }
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            if (currentElement() instanceof VariableElement variable) {
                if (rule.equals(INJECTION) && variable.getKind() == ElementKind.FIELD && annotated(variable, INJECT)) {
                    report(node, "フィールド注入を使っています");
                }
                if (rule.equals(QUALIFIER) && variable.getAnnotationMirrors().stream()
                        .anyMatch(annotation -> QUALIFIED.contains(annotationName(annotation)))) {
                    report(node, "注入箇所にQualifierを直接記述しています");
                }
                if (rule.equals(PROPERTIES) && annotated(variable, VALUE)) {
                    report(node, "アプリケーション設定にValueを使用しています");
                }
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitMethod(MethodTree node, Void unused) {
            if (!(currentElement() instanceof ExecutableElement method) || node.getBody() == null) {
                return super.visitMethod(node, unused);
            }
            Element owner = method.getEnclosingElement();
            if (rule.equals(INJECTION) && annotated(method, INJECT)) {
                boolean constructor = method.getKind() == ElementKind.CONSTRUCTOR;
                long count = owner.getEnclosedElements().stream().filter(e -> e.getKind() == ElementKind.CONSTRUCTOR).count();
                if (!constructor || count == 1 && method.getAnnotationMirrors().stream().anyMatch(a ->
                        AUTOWIRED.contains(annotationName(a)) && a.getElementValues().isEmpty())) {
                    report(node, constructor ? "単一コンストラクタのAutowiredを省略してください" : "メソッド注入を使用しています");
                }
            }
            if (rule.equals(QUALIFIER) && method.getAnnotationMirrors().stream()
                    .anyMatch(a -> QUALIFIED.contains(annotationName(a))) && !annotated(method, Set.of("org.springframework.context.annotation.Bean"))) {
                report(node, "注入箇所にQualifierを直接記述しています");
            }
            if (rule.equals(PROXY) && proxyMode()) {
                if (annotated(method, PROXIED)
                        && (method.getModifiers().contains(Modifier.PRIVATE) || method.getModifiers().contains(Modifier.STATIC))) {
                    report(node, "privateまたはstaticのメソッドではSpringのプロキシを経由できません");
                } else {
                    checkFinalBoundary(node, method, (TypeElement) owner);
                }
            }
            if (rule.equals(TRANSACTION) && method.getKind() == ElementKind.METHOD && annotated(owner, COMPONENT)
                    && inLayer(owner, "application") && eligibleBoundary(method)
                    && !annotatedMethod(method, TRANSACTIONAL) && !annotatedOwner(owner, TRANSACTIONAL)
                    && writesIn(method, new HashSet<>())) {
                report(node, "DBへの書き込みを行うユースケースにTransactionalがありません");
            }
            if (rule.equals(ERRORS) && annotated(method, EXCEPTION_HANDLER)) {
                checkErrorHandler(node, method, owner);
            }
            if (httpRule() && annotated(owner, CONTROLLER)) {
                checkHttp(node, method, (TypeElement) owner);
            }
            return super.visitMethod(node, unused);
        }

        private boolean annotatedOwner(Element owner, Set<String> names) {
            return annotated(unit.elements().getAllAnnotationMirrors(owner), names);
        }

        private boolean annotatedMethod(ExecutableElement method, Set<String> names) {
            return annotatedMethod(method, (TypeElement) method.getEnclosingElement(), names);
        }

        private boolean annotatedMethod(ExecutableElement method, TypeElement owner, Set<String> names) {
            return annotated(method, names) || overridesMatching(method, owner, owner,
                    candidate -> annotated(candidate, names), new HashSet<>());
        }

        private void checkFinalBoundary(Tree site, ExecutableElement method, TypeElement bean) {
            boolean finalClass = bean.getModifiers().contains(Modifier.FINAL);
            if (!eligibleBoundary(method) || !(finalClass || method.getModifiers().contains(Modifier.FINAL))) {
                return;
            }
            // 継承したメソッドの型注釈は宣言元を、プロキシ方式と公開インターフェースは実際のBeanを参照する。
            if ((annotatedMethod(method, bean, PROXIED) || annotatedOwner(method.getEnclosingElement(), PROXIED))
                    && !canProxyFinal(method, bean)) {
                String message = finalClass
                        ? "finalクラスのサブクラスを作成できません。クラスプロキシを使う場合はfinalを外してください"
                        : "finalメソッドにSpringのAdviceを適用できません。クラスプロキシを使う場合はfinalを外してください";
                report(site, site instanceof ClassTree ? method.getEnclosingElement() + "#" + method + ": " + message : message);
            }
        }

        private boolean canProxyFinal(ExecutableElement method, TypeElement owner) {
            if (!method.getModifiers().contains(Modifier.PUBLIC)) {
                return false;
            }
            SpringConfiguration.ProxyMode mode = configuredProxyMode;
            for (AnnotationMirror annotation : owner.getAnnotationMirrors()) {
                if (!annotationName(annotation).equals(PROXYABLE)) {
                    continue;
                }
                List<Object> values = annotationValues(annotation, "value");
                if (values.stream().anyMatch(value -> value instanceof VariableElement constant
                        && constant.getSimpleName().contentEquals("TARGET_CLASS"))) {
                    return false;
                }
                List<Object> interfaces = annotationValues(annotation, "interfaces");
                if (!interfaces.isEmpty()) {
                    return interfaces.stream().anyMatch(value -> value instanceof DeclaredType type
                            && type.asElement() instanceof TypeElement exposed
                            && interfaceExposes(method, owner, exposed));
                }
                if (values.stream().anyMatch(value -> value instanceof VariableElement constant
                        && constant.getSimpleName().contentEquals("INTERFACES"))) {
                    mode = SpringConfiguration.ProxyMode.INTERFACE;
                }
            }
            boolean classProxy = mode == SpringConfiguration.ProxyMode.CLASS
                    || mode == SpringConfiguration.ProxyMode.DEFAULT
                    && unit.elements().getTypeElement("org.springframework.boot.SpringApplication") != null;
            return !classProxy && interfaceExposes(method, owner, owner);
        }

        private boolean interfaceExposes(ExecutableElement method, TypeElement owner, TypeElement type) {
            return overridesMatching(method, owner, type, candidate -> candidate.getEnclosingElement().getKind().isInterface(),
                    new HashSet<>());
        }

        private boolean overridesMatching(ExecutableElement method, TypeElement owner, TypeElement type,
                                          Predicate<ExecutableElement> matches, Set<TypeElement> visited) {
            if (!visited.add(type)) {
                return false;
            }
            if (ElementFilter.methodsIn(type.getEnclosedElements()).stream()
                    .anyMatch(candidate -> matches.test(candidate)
                            && (method.equals(candidate) || unit.elements().overrides(method, candidate, owner)))) {
                return true;
            }
            for (TypeMirror parent : unit.types().directSupertypes(type.asType())) {
                if (unit.types().asElement(parent) instanceof TypeElement ancestor
                        && overridesMatching(method, owner, ancestor, matches, visited)) {
                    return true;
                }
            }
            return false;
        }

        private void checkErrorHandler(MethodTree node, ExecutableElement method, Element owner) {
            if (!annotated(owner, ADVICE)) {
                report(node, "例外の処理をRestControllerAdviceへ集約してください");
            } else if (!containsType(method.getReturnType(), "org.springframework.http.ProblemDetail")
                    && !containsType(method.getReturnType(), "org.springframework.web.ErrorResponse")) {
                report(node, "例外応答にはProblemDetailまたはErrorResponseを使ってください");
            }
        }

        private boolean containsType(TypeMirror type, String expected) {
            return subtype(type, expected) || type instanceof DeclaredType declaration && declaration.getTypeArguments()
                    .stream().anyMatch(argument -> containsType(argument, expected));
        }

        private boolean httpRule() {
            return rule.equals(METHODS) || rule.equals(PATH) || rule.equals(DTO) || rule.equals(VALIDATION)
                    || rule.equals(BODY_CONSTRAINTS);
        }

        private void checkHttp(Tree node, ExecutableElement method, TypeElement owner) {
            List<TypeElement> hierarchy = SpringAnnotations.hierarchy(unit.types(), owner);
            List<ExecutableElement> declarations = new ArrayList<>();
            declarations.add(method);
            hierarchy.stream().filter(type -> !type.equals(owner)).flatMap(type -> ElementFilter.methodsIn(type.getEnclosedElements()).stream())
                    .filter(candidate -> unit.elements().overrides(method, candidate, owner)).forEach(declarations::add);
            List<SpringAnnotations.Resolved> mappings = firstMappings(declarations);
            if (mappings.isEmpty()) {
                return;
            }
            ExecutableType signature = (ExecutableType) unit.types().asMemberOf((DeclaredType) owner.asType(), method);
            if (rule.equals(METHODS)) {
                Set<String> verbs = new HashSet<>();
                for (SpringAnnotations.Resolved mapping : mappings) {
                    String type = mapping.name();
                    String verb = HTTP_METHOD.get(type.substring(WEB.length()));
                    if (verb != null) {
                        verbs.add(verb);
                    }
                    mapping.values("method").stream().filter(VariableElement.class::isInstance)
                            .map(VariableElement.class::cast).map(value -> value.getSimpleName().toString().toLowerCase(Locale.ROOT))
                            .forEach(verbs::add);
                }
                if (verbs.size() == 1 && !verbs.contains(method.getSimpleName().toString())) {
                    reportHttp(node, node, method, "HTTPメソッドと一致する名前は " + verbs.iterator().next() + " です");
                }
            }
            if (rule.equals(PATH)) {
                Pattern pattern = unit.inputs().settings().get(PATH_PATTERN);
                List<String> suffixes = paths(mappings);
                for (String prefix : paths(firstMappings(hierarchy))) {
                    for (String suffix : suffixes) {
                        String path = ("/" + prefix + "/" + suffix).replaceAll("/{2,}", "/");
                        if (path.length() > 1 && path.endsWith("/")) {
                            path = path.substring(0, path.length() - 1);
                        }
                        if (!path.contains("${") && !pattern.matcher(path).matches()) {
                            reportHttp(node, node, method, "Mappingのパスが命名形式と一致しません: " + path);
                        }
                    }
                }
            }
            if (rule.equals(DTO) && (annotated(owner, REST) || declarations.stream().anyMatch(declaration -> annotated(declaration, REST))
                    || subtype(signature.getReturnType(), "org.springframework.http.HttpEntity"))) {
                checkDtos(node, method, declarations, signature);
            }
            if (rule.equals(VALIDATION) || rule.equals(BODY_CONSTRAINTS)) {
                checkInputValidation(node, method, declarations, signature);
            }
        }

        private void checkInputValidation(Tree node, ExecutableElement method, List<ExecutableElement> declarations,
                                          ExecutableType signature) {
            RequestBodyConstraints constraints = new RequestBodyConstraints(unit);
            for (int i = 0; i < method.getParameters().size(); i++) {
                List<VariableElement> parameters = correspondingParameters(declarations, i);
                if (signature.getParameterTypes().get(i) instanceof DeclaredType body
                        && parameters.stream().anyMatch(parameter -> annotated(parameter, Set.of(WEB + "RequestBody")))) {
                    boolean applicationObject = constraints.applicationObject(body);
                    if (rule.equals(BODY_CONSTRAINTS) && applicationObject && !constraints.hasConstraint(body)) {
                        reportHttpInput(node, method, i, "Bean Validation制約がないRequestBodyの型: " + body);
                    } else if (rule.equals(VALIDATION) && parameters.stream().noneMatch(parameter -> annotated(parameter, BODY_VALIDATION))
                            && (applicationObject ? constraints.hasConstraint(body) : constrained((TypeElement) body.asElement(), new HashSet<>()))) {
                        reportHttpInput(node, method, i, "入力の検証またはパス変数の設定が規約に一致しません");
                    }
                }
                if (rule.equals(VALIDATION) && unit.inputs().settings().contains(VARIABLE_PATTERN) && parameters.stream()
                        .filter(parameter -> annotated(parameter, Set.of(WEB + "PathVariable"))).findFirst()
                        .filter(parameter -> !unit.inputs().settings().get(VARIABLE_PATTERN)
                                .matcher(pathVariableName(parameter)).matches()).isPresent()) {
                    reportHttpInput(node, method, i, "入力の検証またはパス変数の設定が規約に一致しません");
                }
            }
        }

        private void reportHttp(Tree declaration, Tree site, ExecutableElement method, String message) {
            report(site, declaration instanceof ClassTree ? method + ": " + message : message);
        }

        private void reportHttpInput(Tree declaration, ExecutableElement method, int index, String message) {
            if (declaration instanceof MethodTree tree) {
                report(tree.getParameters().get(index), message);
            } else {
                reportHttp(declaration, declaration, method,
                        "引数 " + method.getParameters().get(index).getSimpleName() + ": " + message);
            }
        }

        private List<SpringAnnotations.Resolved> firstMappings(Collection<? extends Element> declarations) {
            return declarations.stream().map(this::mappings).filter(matches -> !matches.isEmpty()).findFirst().orElse(List.of());
        }

        private static List<VariableElement> correspondingParameters(List<ExecutableElement> declarations, int index) {
            return declarations.stream().map(declaration -> (VariableElement) declaration.getParameters().get(index)).toList();
        }

        private List<SpringAnnotations.Resolved> mappings(Element element) {
            List<SpringAnnotations.Resolved> result = new ArrayList<>();
            for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
                List<SpringAnnotations.Resolved> request = SpringAnnotations.find(unit.elements(), annotation, Set.of(REQUEST_MAPPING));
                result.addAll(request.isEmpty() ? SpringAnnotations.find(unit.elements(), annotation, COMPOSED_MAPPINGS) : request);
            }
            return result;
        }

        private static String pathVariableName(VariableElement parameter) {
            for (AnnotationMirror annotation : parameter.getAnnotationMirrors()) {
                if (annotationName(annotation).equals(WEB + "PathVariable")) {
                    for (String key : List.of("name", "value")) {
                        for (Object value : annotationValues(annotation, key)) {
                            if (value instanceof String name && !name.isBlank()) {
                                return name;
                            }
                        }
                    }
                }
            }
            return parameter.getSimpleName().toString();
        }

        private boolean constrained(TypeElement type, Set<TypeElement> visited) {
            if (!visited.add(type)) {
                return false;
            }
            return annotated(type, Set.of("jakarta.validation.Constraint", "javax.validation.Constraint"))
                    || type.getEnclosedElements().stream().anyMatch(member -> annotated(member,
                    Set.of("jakarta.validation.Constraint", "javax.validation.Constraint", "jakarta.validation.Valid", "javax.validation.Valid")))
                    || unit.types().directSupertypes(type.asType()).stream().map(unit.types()::asElement)
                    .anyMatch(parent -> parent instanceof TypeElement ancestor && constrained(ancestor, visited));
        }

        private void checkDtos(Tree node, ExecutableElement method, List<ExecutableElement> declarations,
                               ExecutableType signature) {
            if (dedicatedDto(signature.getReturnType())) {
                Tree site = node instanceof MethodTree tree ? tree.getReturnType() : node;
                reportHttp(node, site, method, "RESTレスポンスに専用の型を使用しています");
            }
            for (int i = 0; i < method.getParameters().size(); i++) {
                if (dedicatedDto(signature.getParameterTypes().get(i)) && correspondingParameters(declarations, i).stream()
                        .anyMatch(candidate -> annotated(candidate, Set.of(WEB + "RequestBody")))) {
                    reportHttpInput(node, method, i, "RESTリクエストボディに専用の型を使用しています");
                }
            }
        }

        private boolean dedicatedDto(TypeMirror type) {
            if (type instanceof javax.lang.model.type.ArrayType array) {
                return dedicatedDto(array.getComponentType());
            }
            if (type instanceof javax.lang.model.type.WildcardType wildcard) {
                return dedicatedDto(wildcard.getExtendsBound());
            }
            if (!(type instanceof DeclaredType declared)) {
                return false;
            }
            Element element = declared.asElement();
            String pkg = unit.elements().getPackageOf(element).getQualifiedName().toString();
            return inLayer(element, "presentation")
                    || matchesPackage(pkg, unit.inputs().settings().getOrDefault(REST_DTOS, List.of()))
                    || declared.getTypeArguments().stream().anyMatch(this::dedicatedDto);
        }

        @Override
        public Void visitNewClass(NewClassTree node, Void unused) {
            if (rule.equals(LOCATOR) && currentElement() instanceof ExecutableElement constructor
                    && annotated(constructor.getEnclosingElement(), COMPONENT) && inBusinessCode()) {
                report(node, "コンテナ管理のBeanを直接生成しています");
            }
            return super.visitNewClass(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            if (currentElement() instanceof ExecutableElement method) {
                checkCall(node, method);
            }
            return super.visitMethodInvocation(node, unused);
        }

        private void checkCall(MethodInvocationTree node, ExecutableElement method) {
            String methodName = method.getSimpleName().toString();
            TypeMirror type = method.getEnclosingElement().asType();
            Element caller = enclosing(Tree.Kind.METHOD);
            Element owner = caller == null ? null : caller.getEnclosingElement();
            if (rule.equals(LOCATOR) && methodName.equals("getBean")
                    && subtype(type, "org.springframework.beans.factory.BeanFactory") && inBusinessCode()) {
                report(node, "業務コードでBeanFactoryからBeanを検索しています");
            }
            if (rule.equals(PROPERTIES) && methodName.equals("getProperty") && !node.getArguments().isEmpty()
                    && node.getArguments().getFirst() instanceof LiteralTree && inBusinessCode()
                    && node.getMethodSelect() instanceof MemberSelectTree select
                    && subtype(this.type(select.getExpression()), "org.springframework.core.env.Environment")) {
                report(node, "業務コードでEnvironmentから設定を直接取得しています");
            }
            if (rule.equals(PROXY) && proxyMode() && eligibleBoundary(method) && selfCall(node, owner, method)
                    && (annotatedMethod(method, PROXIED) || annotatedOwner(method.getEnclosingElement(), PROXIED))) {
                report(node, "同一Beanの自己呼び出しはSpringのプロキシを通りません");
            }
            if (rule.equals(SQL) && annotated(owner, CONTROLLER) && (JDBC_APIS.stream().anyMatch(api -> subtype(type, api))
                    || ENTITY_MANAGER.stream().anyMatch(api -> subtype(type, api)))) {
                report(node, "ControllerがSQLの実行APIを直接呼び出しています");
            }
        }

        private static boolean eligibleBoundary(ExecutableElement method) {
            return method.getKind() == ElementKind.METHOD && !method.getModifiers().contains(Modifier.PRIVATE)
                    && !method.getModifiers().contains(Modifier.STATIC);
        }

        private boolean selfCall(MethodInvocationTree node, Element owner, ExecutableElement target) {
            return sameReceiverType(owner, target) && (node.getMethodSelect() instanceof IdentifierTree
                    || node.getMethodSelect() instanceof MemberSelectTree select
                    && thisOrSuper(select.getExpression()));
        }

        private boolean sameReceiverType(Element owner, ExecutableElement target) {
            return owner != null && unit.types().isSubtype(unit.types().erasure(owner.asType()),
                    unit.types().erasure(target.getEnclosingElement().asType()));
        }

        private static boolean thisOrSuper(ExpressionTree expression) {
            return expression instanceof IdentifierTree receiver
                    && (receiver.getName().contentEquals("this") || receiver.getName().contentEquals("super"));
        }

        private boolean writesIn(ExecutableElement method, Set<ExecutableElement> visited) {
            TreePath path = unit.trees().getPath(method);
            return path != null && visited.add(method) && writesIn(path, method.getEnclosingElement(), visited);
        }

        private boolean writesIn(TreePath path, Element owner, Set<ExecutableElement> visited) {
            boolean[] result = {false};
            new TreePathScanner<Void, Void>() {
                @Override
                public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                    if (!result[0] && unit.trees().getElement(getCurrentPath()) instanceof ExecutableElement target) {
                        result[0] = writes(target, target.getSimpleName().toString())
                                || selfCall(call, owner, target) && writesIn(target, visited)
                                || synchronousForEach(target) && callbackWrites(new TreePath(getCurrentPath(),
                                        call.getArguments().getFirst()), owner, visited);
                    }
                    return result[0] ? null : super.visitMethodInvocation(call, unused);
                }

                @Override
                public Void visitClass(ClassTree nested, Void unused) {
                    return null;
                }

                @Override
                public Void visitLambdaExpression(LambdaExpressionTree lambda, Void unused) {
                    return null;
                }
            }.scan(path, null);
            return result[0];
        }

        private boolean synchronousForEach(ExecutableElement method) {
            if (!method.getSimpleName().contentEquals("forEach") || method.getParameters().size() != 1) {
                return false;
            }
            TypeMirror receiver = method.getEnclosingElement().asType();
            String callbackType = unit.types().erasure(method.getParameters().getFirst().asType()).toString();
            return callbackType.equals("java.util.function.Consumer") && subtype(receiver, "java.lang.Iterable")
                    || callbackType.equals("java.util.function.BiConsumer") && subtype(receiver, "java.util.Map");
        }

        private boolean callbackWrites(TreePath path, Element owner, Set<ExecutableElement> visited) {
            while (path.getLeaf() instanceof ParenthesizedTree parentheses) {
                path = new TreePath(path, parentheses.getExpression());
            }
            if (path.getLeaf() instanceof LambdaExpressionTree lambda) {
                return writesIn(new TreePath(path, lambda.getBody()), owner, visited);
            }
            return path.getLeaf() instanceof MemberReferenceTree reference
                    && unit.trees().getElement(path) instanceof ExecutableElement target
                    && (writes(target, target.getSimpleName().toString())
                    || thisOrSuper(reference.getQualifierExpression()) && sameReceiverType(owner, target) && writesIn(target, visited));
        }

        private boolean writes(ExecutableElement method, String methodName) {
            Element owner = method.getEnclosingElement();
            TypeMirror type = owner.asType();
            String pkg = unit.elements().getPackageOf(owner).getQualifiedName().toString();
            String base = unit.inputs().basePackage();
            List<String> repo = DomainSettings.repositories(unit.inputs().settings(), base);
            boolean repository = subtype(type, "org.springframework.data.repository.CrudRepository") || matchesPackage(pkg, repo);
            return annotated(method, Set.of("org.springframework.data.jpa.repository.Modifying"))
                    || repository && (methodName.startsWith("save") || methodName.startsWith("delete"))
                    || JDBC_APIS.stream().anyMatch(api -> subtype(type, api))
                    && Set.of("update", "batchUpdate").contains(methodName)
                    || name(owner).equals("org.springframework.jdbc.core.simple.JdbcClient.StatementSpec") && methodName.equals("update")
                    || ENTITY_MANAGER.stream().anyMatch(api -> subtype(type, api))
                    && Set.of("persist", "merge", "remove").contains(methodName);
        }

        private boolean inLayer(Element element, String layer) {
            if (element == null) {
                return false;
            }
            String pkg = unit.elements().getPackageOf(element).getQualifiedName().toString();
            String base = unit.inputs().basePackage();
            return base == null ? List.of(pkg.split("\\.")).contains(layer) : matchesPackage(pkg, base + "." + layer);
        }

        private boolean inBusinessCode() {
            Element method = enclosing(Tree.Kind.METHOD);
            if (method == null && getCurrentPath() != null) {
                // フィールド初期化子も所属する型で設定クラスと区別する。
                for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                    if (path.getLeaf() instanceof ClassTree) {
                        Element type = unit.trees().getElement(path);
                        return type != null && !annotated(type, CONFIGURATION) && !inLayer(type, "config");
                    }
                }
            }
            return method != null && !annotated(method.getEnclosingElement(), CONFIGURATION)
                    && !inLayer(method.getEnclosingElement(), "config")
                    && !annotated(method, Set.of("org.springframework.context.annotation.Bean"));
        }

        private boolean proxyMode() {
            return !unit.inputs().settings().getOrDefault(ASPECTJ, false);
        }
    }

    static boolean matchesPackage(String pkg, String choices) {
        return Arrays.stream(choices.split(",")).map(String::strip).filter(choice -> !choice.isEmpty())
                .anyMatch(choice -> pkg.equals(choice) || pkg.startsWith(choice + "."));
    }

    private static boolean matchesPackage(String pkg, List<String> choices) {
        return choices.stream().anyMatch(choice -> pkg.equals(choice) || pkg.startsWith(choice + "."));
    }

    private static List<String> paths(List<SpringAnnotations.Resolved> mappings) {
        Set<String> values = new LinkedHashSet<>();
        for (SpringAnnotations.Resolved mapping : mappings) {
            for (String key : List.of("path", "value")) {
                mapping.values(key).stream().filter(String.class::isInstance).map(String.class::cast).forEach(values::add);
            }
        }
        return values.isEmpty() ? List.of("") : List.copyOf(values);
    }

    private static List<Object> annotationValues(AnnotationMirror annotation, String key) {
        List<Object> result = new ArrayList<>();
        annotation.getElementValues().forEach((method, annotationValue) -> {
            if (method.getSimpleName().contentEquals(key)) {
                if (annotationValue.getValue() instanceof List<?> values) {
                    for (Object value : values) {
                        result.add(((AnnotationValue) value).getValue());
                    }
                } else {
                    result.add(annotationValue.getValue());
                }
            }
        });
        return result;
    }

    private SpringRules() {}
}
