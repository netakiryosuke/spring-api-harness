package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.io.IOException;
import java.util.*;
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
    static final Rule PROPERTIES = new Rule(NAME, "spring.structured-properties", "javac / Spring", 3,
            "設定をConfigurationPropertiesで型付きに管理する",
            "ValueやEnvironmentのgetProperty・getRequiredPropertyによる直接参照を避け、設定をConfigurationPropertiesにまとめてください。",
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
    static final Rule TRANSACTION = new Rule(NAME, "spring.transaction-boundary", "javac / Spring", 2,
            "既知のDB書き込みを行うApplicationServiceにトランザクション境界を置く",
            "同期コールバックでの書き込みも含め、ユースケースの型またはメソッドに@Transactionalを付けてください。",
            new RuleExample("java",
                    "// application層の@Service。クラスに@Transactionalはない\n"
                    + "public void place(List<Order> orders) { orders.stream().forEach(repository::save); }",
                    "@Transactional\npublic void place(List<Order> orders) { orders.stream().forEach(repository::save); }"));
    /** 更新対象がなかった場合にも成功と扱う見落としを防ぐため、更新件数の直接破棄を検出する。 */
    static final Rule UPDATE_COUNT = rule("jdbc-update-count", "Spring JDBCの単一のデータ更新で更新件数を直接捨てない",
            "更新件数を返すか、件数を受け取って操作の契約に合うか検証してください。",
            "jdbcClient.sql(\"DELETE FROM orders WHERE id = ?\").param(id).update();",
            "return jdbcClient.sql(\"DELETE FROM orders WHERE id = ?\").param(id).update();");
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
    /** 固定パスに存在しない必須の変数を要求すると、リクエストから引数を解決できない。 */
    static final Rule PATH_VARIABLE = rule("required-path-variable", "必須のPathVariableを単一の固定Mappingに含める",
            "クラスとメソッドを合わせたパスに変数を宣言するか、PathVariableの名前を合わせてください。",
            "@GetMapping(\"/orders/{id}\")\nOrder get(@PathVariable(\"orderId\") long id) { return orders.get(id); }",
            "@GetMapping(\"/orders/{id}\")\nOrder get(@PathVariable(\"id\") long id) { return orders.get(id); }");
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

    private static final List<Rule> RULES = List.of(INJECTION, LOCATOR, QUALIFIER, PROPERTIES, TRANSACTION, UPDATE_COUNT, PROXY,
            METHODS, DTO, SQL, VALIDATION, BODY_CONSTRAINTS, PATH, PATH_VARIABLE, ERRORS, CIRCULAR);
    private static final Set<Rule> HTTP_RULES = Set.of(METHODS, DTO, VALIDATION, BODY_CONSTRAINTS, PATH, PATH_VARIABLE);
    static final Key<List<String>> REST_DTOS = Key.list("spring.restDtoPackages");
    static final Key<Pattern> PATH_PATTERN = new Key<>("spring.pathPattern", Pattern::compile);
    static final Key<Pattern> VARIABLE_PATTERN = new Key<>("spring.pathVariablePattern", Pattern::compile);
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
    static final Set<String> COMPONENT = Set.of("org.springframework.stereotype.Component", "jakarta.inject.Named");
    private static final Set<String> CONFIGURATION = Set.of("org.springframework.context.annotation.Configuration",
            "org.springframework.boot.autoconfigure.AutoConfiguration");
    private static final Set<String> VALUE = Set.of("org.springframework.beans.factory.annotation.Value");
    private static final Set<String> PROPERTY_READS = Set.of("getProperty", "getRequiredProperty");
    private static final Set<String> CONFIG_PROPERTIES = Set.of("org.springframework.boot.context.properties.ConfigurationProperties");
    static final Set<String> CONTROLLER = Set.of("org.springframework.stereotype.Controller",
            "org.springframework.web.bind.annotation.RestController");
    private static final Set<String> ADVICE = Set.of("org.springframework.web.bind.annotation.RestControllerAdvice");
    private static final Set<String> EXCEPTION_HANDLER = Set.of("org.springframework.web.bind.annotation.ExceptionHandler");
    static final String JDBC_CLIENT = "org.springframework.jdbc.core.simple.JdbcClient";
    static final String STATEMENT_SPEC = JDBC_CLIENT + ".StatementSpec";
    static final Set<String> JDBC_APIS = Set.of("org.springframework.jdbc.core.JdbcOperations",
            "org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations", JDBC_CLIENT);
    static final Set<String> ENTITY_MANAGER = Set.of("jakarta.persistence.EntityManager", "javax.persistence.EntityManager");

    private static Rule rule(String id, String description, String guidance, String detectionExample, String complianceExample) {
        return new Rule(NAME, "spring." + id, "javac / Spring", 1, description, guidance,
                new RuleExample("java", detectionExample, complianceExample));
    }

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) {
        List<CheckResult> results = new ArrayList<>();
        SpringConfiguration.ProxyMode proxyMode = configuredProxyMode(inputs, enabled, results);
        List<Rule> sourceRules = enabled.stream().filter(rule -> !rule.equals(CIRCULAR)
                && (!rule.equals(PATH) || inputs.settings().contains(PATH_PATTERN))
                && results.stream().noneMatch(result -> result.rule().equals(rule))).toList();
        Map<Rule, JavaAnalysis.Check> checks = new HashMap<>();
        Map<TypeElement, ControllerMappings> controllers = new HashMap<>();
        for (Rule rule : sourceRules) {
            checks.put(rule, sourceCheck(rule, proxyMode, controllers));
        }
        results.addAll(JavaAnalysis.evaluate(inputs, sourceRules, false, checks));
        if (enabled.contains(PATH) && !inputs.settings().contains(PATH_PATTERN)) {
            results.add(CheckResult.skipped(PATH, "spring.pathPatternが未設定"));
        }
        if (enabled.contains(CIRCULAR)) {
            results.add(SpringConfiguration.circularReferences(inputs, CIRCULAR));
        }
        return results;
    }

    private static JavaAnalysis.Check sourceCheck(Rule rule, SpringConfiguration.ProxyMode proxyMode,
                                                  Map<TypeElement, ControllerMappings> controllers) {
        if (rule.equals(PROXY)) {
            return (unit, findings) -> {
                if (!unit.inputs().settings().getOrDefault(ASPECTJ, false)) {
                    new ProxyBoundaryCheck(unit, findings, proxyMode).scan(unit.tree(), null);
                }
            };
        }
        if (rule.equals(TRANSACTION)) {
            return (unit, findings) -> new TransactionBoundaryCheck(unit, findings).scan(unit.tree(), null);
        }
        if (rule.equals(UPDATE_COUNT)) {
            return (unit, findings) -> new JdbcUpdateCountCheck(unit, findings).scan(unit.tree(), null);
        }
        if (HTTP_RULES.contains(rule)) {
            return (unit, findings) -> new HttpHandlerCheck(unit, rule, findings, controllers).scan(unit.tree(), null);
        }
        return (unit, findings) -> new Inspector(unit, rule, findings).scan(unit.tree(), null);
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
        Inspector(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings) {
            super(unit, rule, findings);
        }

        @Override
        public Void visitClass(ClassTree node, Void unused) {
            if (rule.equals(PROPERTIES) && currentElement() instanceof TypeElement type) {
                checkProperties(node, type);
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
            if (rule.equals(ERRORS) && annotated(method, EXCEPTION_HANDLER)) {
                checkErrorHandler(node, method, owner);
            }
            return super.visitMethod(node, unused);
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
            if (rule.equals(PROPERTIES) && PROPERTY_READS.contains(methodName) && !node.getArguments().isEmpty()
                    && node.getArguments().getFirst().getKind() == Tree.Kind.STRING_LITERAL && inBusinessCode()
                    && node.getMethodSelect() instanceof MemberSelectTree select
                    && subtype(this.type(select.getExpression()), "org.springframework.core.env.Environment")) {
                report(node, "業務コードでEnvironmentから設定を直接取得しています");
            }
            if (rule.equals(SQL) && annotated(owner, CONTROLLER) && (JDBC_APIS.stream().anyMatch(api -> subtype(type, api))
                    || ENTITY_MANAGER.stream().anyMatch(api -> subtype(type, api)))) {
                report(node, "ControllerがSQLの実行APIを直接呼び出しています");
            }
        }

        private boolean inBusinessCode() {
            Element method = enclosing(Tree.Kind.METHOD);
            if (method == null && getCurrentPath() != null) {
                // フィールド初期化子も所属する型で設定クラスと区別する。
                for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
                    if (path.getLeaf() instanceof ClassTree) {
                        Element type = unit.trees().getElement(path);
                        return type != null && !annotated(type, CONFIGURATION) && !inLayer(unit, type, "config");
                    }
                }
            }
            return method != null && !annotated(method.getEnclosingElement(), CONFIGURATION)
                    && !inLayer(unit, method.getEnclosingElement(), "config")
                    && !annotated(method, Set.of("org.springframework.context.annotation.Bean"));
        }
    }

    static boolean inLayer(JavaAnalysis.Unit unit, Element element, String layer) {
        if (element == null) {
            return false;
        }
        String pkg = unit.elements().getPackageOf(element).getQualifiedName().toString();
        String base = unit.inputs().basePackage();
        return base == null ? List.of(pkg.split("\\.")).contains(layer) : matchesPackage(pkg, base + "." + layer);
    }

    static boolean matchesPackage(String pkg, String choices) {
        return Arrays.stream(choices.split(",")).map(String::strip).filter(choice -> !choice.isEmpty())
                .anyMatch(choice -> pkg.equals(choice) || pkg.startsWith(choice + "."));
    }

    static boolean matchesPackage(String pkg, List<String> choices) {
        return choices.stream().anyMatch(choice -> pkg.equals(choice) || pkg.startsWith(choice + "."));
    }

    private SpringRules() {}
}
