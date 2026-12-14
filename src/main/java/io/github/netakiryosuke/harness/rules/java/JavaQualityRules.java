package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;

import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 型やソースの記述形式を使ってJavaの品質を判定する。 */
public final class JavaQualityRules {
    private static final String SET_NAME = "java-quality";
    /** Optionalの欠落を明示的に扱うため、直接抽出やフィールド・引数への格納を禁止する。 */
    static final Rule OPTIONAL = rule("optional-usage", "Optionalの直接取得、フィールドと引数への使用を禁止する",
            "Optionalを戻り値で使い、mapやorElseThrowなどで値を処理してください。",
            "Order order = repository.findById(id).get();",
            "Order order = repository.findById(id).orElseThrow(OrderNotFoundException::new);");
    /** Optionalやコレクションからnullを返す二重の欠落表現を防ぐ。 */
    static final Rule EMPTY = rule("empty-not-null", "Optionalやコレクションをnullで返さない",
            "Optional.empty()または空コレクションを使ってください。",
            "List<Order> findAll() { return null; }",
            "List<Order> findAll() { return List.of(); }");
    /** 等価比較で値と比較対象を区別し、Stringの参照同一性に依存しない。 */
    static final Rule COMPARISON = rule("value-comparison", "評価対象を左辺に置き、文字列の値をnull安全に比較する",
            "値を左辺に置き、文字列同士はObjects.equalsで比較してください。",
            "boolean matches = name == \"Ada\";", "boolean matches = Objects.equals(name, \"Ada\");");
    /** 複数行の本文をそのまま読めるよう、文字列の改行と連結に代えてテキストブロックを使う。 */
    static final Rule TEXT_BLOCK = rule("text-block", "Java 15以上で複数行の文字列リテラルをテキストブロックにする",
            "複数の行をテキストブロックで記述してください。",
            "// Java 15以降\nString sql = \"SELECT id\\n\" + \"FROM orders\";",
            "String sql = \"\"\"\n    SELECT id\n    FROM orders\"\"\";");
    /** 元の例外を原因に残し、障害の発生箇所を追えるようにする。 */
    static final Rule CAUSE = new Rule(SET_NAME, "java.exception-cause", "javac", 2,
            "変換前の例外を原因として保持する",
            "捕捉した例外を直接、または原因を保持した別の例外を経由してコンストラクタに渡してください。",
            new RuleExample("java",
                    "catch (IOException e) {\n    throw new IllegalStateException(\"読込失敗\");\n}",
                    "catch (IOException e) {\n    throw new IllegalStateException(\"読込失敗\", e);\n}"));
    /** Filesから直接取得したリソースを閉じる。ストリームの中間操作は元のリソースの所有権を引き継ぐ。 */
    static final Rule CLOSE = rule("close-resource", "直接取得したI/Oリソースを解放する",
            "try-with-resourcesでリソースを閉じるか、呼び出し側へ所有権を返してください。",
            "return Files.newBufferedReader(path).readLine();",
            "try (BufferedReader reader = Files.newBufferedReader(path)) {\n    return reader.readLine();\n}");
    /** 共有された非スレッドセーフな型や、等価性が変更されるMapキーを避ける。 */
    static final Rule MUTABLE = rule("mutable-shared-type", "既知の非スレッドセーフ型を共有せず、可変キーを避ける",
            "スレッドごとに保持するか、Mapには不変キーを使ってください。",
            "static final SimpleDateFormat FORMAT = new SimpleDateFormat(\"yyyy-MM-dd\");",
            "static final DateTimeFormatter FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;");
    /** ハーネスの規約に対する例外を、対象が明確な台帳で扱う。 */
    static final Rule SUPPRESSION = rule("harness-suppression", "SuppressWarningsでハーネスの規約IDを抑止しない",
            "必要な場合はハーネスの例外台帳を使ってください。",
            "@SuppressWarnings(\"java.no-var\")\nString label() { var name = \"Ada\"; return name; }",
            "String label() { String name = \"Ada\"; return name; }");
    /** 型のパッケージ名を省いても参照先が変わらないJavaコードでは、importと短い型名を使う。 */
    static final Rule QUALIFIED_TYPE = rule("unnecessary-qualified-type", "不要な完全修飾型名を使用しない",
            "同じ型を指す場合はパッケージ名を省き、必要に応じて型をimportしてください。",
            "class OrderBook { java.util.List<Order> orders; }",
            "import java.util.List;\n\nclass OrderBook { List<Order> orders; }");

    private static final List<Rule> RULES = List.of(OPTIONAL, EMPTY, COMPARISON, TEXT_BLOCK, CAUSE, CLOSE, MUTABLE,
            SUPPRESSION, QUALIFIED_TYPE);
    private static final Map<Rule, JavaAnalysis.Check> CHECKS = checks();

    public static final StaticRuleSet SET = new StaticRuleSet(SET_NAME, RULES, JavaQualityRules::evaluate);

    private static final Set<String> OPTIONAL_TYPES = Set.of("java.util.Optional", "java.util.OptionalInt",
            "java.util.OptionalLong", "java.util.OptionalDouble");
    private static final Set<String> OPTIONAL_GET = Set.of("get", "getAsInt", "getAsLong", "getAsDouble");
    private static final Set<String> SHARED_TYPES = Set.of("java.text.SimpleDateFormat", "java.text.DecimalFormat",
            "java.security.MessageDigest", "java.util.Calendar");
    private static final Set<String> FILE_FACTORIES = Set.of("lines", "list", "walk", "find", "newBufferedReader",
            "newBufferedWriter", "newInputStream", "newOutputStream", "newDirectoryStream", "newByteChannel");
    private static final String CLOSEABLE = "java.lang.AutoCloseable";
    private static final String BASE_STREAM = "java.util.stream.BaseStream";
    private static final String UNRELEASED_FILE = "Filesから取得したリソースの解放を確認できません";
    private static final Set<String> COMPARISONS = Set.of("EQUAL_TO", "NOT_EQUAL_TO", "LESS_THAN", "LESS_THAN_EQUAL",
            "GREATER_THAN", "GREATER_THAN_EQUAL");

    private static Rule rule(String suffix, String description, String guidance, String detectionExample, String complianceExample) {
        return new Rule(SET_NAME, "java." + suffix, "javac", 1, description, guidance,
                new RuleExample("java", detectionExample, complianceExample));
    }

    private static Map<Rule, JavaAnalysis.Check> checks() {
        Map<Rule, JavaAnalysis.Check> checks = new LinkedHashMap<>();
        for (Rule rule : RULES) {
            checks.put(rule, rule.equals(QUALIFIED_TYPE) ? UnnecessaryQualifiedTypeCheck::inspect
                    : (unit, findings) -> new Inspector(unit, rule, findings).scan(unit.tree(), null));
        }
        return Map.copyOf(checks);
    }

    private static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled) throws Exception {
        StaticRuleSet.JavaInput input = inputs.javaInput().call();
        List<CheckResult> main = evaluateGroup(inputs, input, enabled, false);
        List<CheckResult> test = evaluateGroup(inputs, input, enabled, true);
        List<CheckResult> result = new ArrayList<>();
        for (int i = 0; i < enabled.size(); i++) {
            CheckResult first = main.get(i);
            CheckResult second = test.get(i);
            if (first.status() == CheckResult.Status.ERROR || second.status() == CheckResult.Status.SKIPPED) {
                result.add(first);
            } else if (second.status() == CheckResult.Status.ERROR || first.status() == CheckResult.Status.SKIPPED) {
                result.add(second);
            } else {
                List<CheckResult.Finding> findings = new ArrayList<>(first.findings());
                findings.addAll(second.findings());
                result.add(CheckResult.completed(first.rule(), findings));
            }
        }
        return result;
    }

    private static List<CheckResult> evaluateGroup(StaticRuleSet.Inputs inputs, StaticRuleSet.JavaInput input,
                                                   List<Rule> enabled, boolean test) {
        int index = test ? 1 : 0;
        if (!enabled.contains(TEXT_BLOCK) || index >= input.sourceSets().size()
                || supportsTextBlocks(input.sourceSets().get(index).languageOptions())) {
            return JavaAnalysis.evaluate(inputs, enabled, test, CHECKS);
        }
        List<CheckResult> checks = JavaAnalysis.evaluate(inputs, enabled.stream().filter(rule -> !rule.equals(TEXT_BLOCK))
                .toList(), test, CHECKS);
        int[] next = {0};
        return enabled.stream().map(rule -> rule.equals(TEXT_BLOCK)
                ? CheckResult.skipped(rule, "テキストブロックを使えるソースレベルではありません")
                : checks.get(next[0]++)).toList();
    }

    private static boolean supportsTextBlocks(List<String> options) {
        for (int i = 0; i + 1 < options.size(); i++) {
            if (Set.of("--source", "--release").contains(options.get(i))) {
                return Integer.parseInt(options.get(i + 1).replaceFirst("^1[.]", "")) >= 15;
            }
        }
        return false;
    }

    private static final class Inspector extends SourceScanner {
        Inspector(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings) {
            super(unit, rule, findings);
        }

        private String erased(TypeMirror type) {
            return type == null ? "" : unit.types().erasure(type).toString();
        }

        @Override
        public Void visitVariable(VariableTree node, Void unused) {
            if (currentElement() instanceof VariableElement variable) {
                if (rule.equals(OPTIONAL) && OPTIONAL_TYPES.contains(erased(variable.asType()))
                        && Set.of(ElementKind.FIELD, ElementKind.PARAMETER).contains(variable.getKind())) {
                    report(node, "Optionalはフィールドや引数ではなく戻り値で使ってください");
                }
                if (rule.equals(EMPTY) && node.getInitializer() != null && includesNull(node.getInitializer())
                        && OPTIONAL_TYPES.contains(erased(variable.asType()))) {
                    report(node, "Optionalにnullを代入しています");
                }
                if (rule.equals(MUTABLE)) {
                    sharedType(node, variable);
                }
            }
            return super.visitVariable(node, unused);
        }

        @Override
        public Void visitAssignment(AssignmentTree node, Void unused) {
            if (rule.equals(EMPTY) && includesNull(node.getExpression()) && OPTIONAL_TYPES.contains(erased(type(node.getVariable())))) {
                report(node, "Optionalにnullを代入しています");
            }
            return super.visitAssignment(node, unused);
        }

        @Override
        public Void visitReturn(ReturnTree node, Void unused) {
            if (rule.equals(EMPTY) && node.getExpression() != null && includesNull(node.getExpression())) {
                TreePath path = getCurrentPath().getParentPath();
                while (path != null && !(path.getLeaf() instanceof LambdaExpressionTree)
                        && !(path.getLeaf() instanceof MethodTree)) {
                    path = path.getParentPath();
                }
                if (path != null && unit.trees().getElement(path) instanceof ExecutableElement method) {
                    TypeMirror returns = method.getReturnType();
                    if (OPTIONAL_TYPES.contains(erased(returns)) || subtype(returns, "java.util.Collection")
                            || subtype(returns, "java.util.Map")) {
                        report(node, "nullではなく空の値を返してください");
                    }
                }
            }
            return super.visitReturn(node, unused);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
            checkMethod(node);
            return super.visitMethodInvocation(node, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree node, Void unused) {
            checkMethod(node);
            return super.visitMemberReference(node, unused);
        }

        private void checkMethod(Tree node) {
            if (currentElement() instanceof ExecutableElement method) {
                String owner = name(method.getEnclosingElement());
                String methodName = method.getSimpleName().toString();
                if (rule.equals(OPTIONAL) && OPTIONAL_TYPES.contains(owner) && OPTIONAL_GET.contains(methodName)) {
                    report(node, "Optionalから値を直接取得しています");
                }
                if (rule.equals(COMPARISON) && owner.equals("java.lang.String") && methodName.equals("equals")) {
                    report(node, "文字列の値の比較にはObjects.equalsを使用してください");
                }
                if (rule.equals(CLOSE) && node instanceof MethodInvocationTree factory
                        && owner.equals("java.nio.file.Files") && FILE_FACTORIES.contains(methodName)) {
                    checkFileResource(factory);
                }
            }
        }

        @Override
        public Void visitBinary(BinaryTree node, Void unused) {
            if (rule.equals(COMPARISON) && COMPARISONS.contains(node.getKind().name())) {
                if (constant(node.getLeftOperand()) && !constant(node.getRightOperand())) {
                    report(node, "評価対象を左、定数を右に配置してください");
                } else if (Set.of(Tree.Kind.EQUAL_TO, Tree.Kind.NOT_EQUAL_TO).contains(node.getKind())
                        && erased(type(node.getLeftOperand())).equals("java.lang.String")
                        && erased(type(node.getRightOperand())).equals("java.lang.String")) {
                    report(node, "文字列の値の比較にはObjects.equalsを使用してください");
                }
            }
            if (rule.equals(TEXT_BLOCK) && node.getKind() == Tree.Kind.PLUS) {
                checkText(node);
            }
            return super.visitBinary(node, unused);
        }

        @Override
        public Void visitLiteral(LiteralTree node, Void unused) {
            if (rule.equals(TEXT_BLOCK) && node.getValue() instanceof String) {
                checkText(node);
            }
            return super.visitLiteral(node, unused);
        }

        private void checkText(ExpressionTree node) {
            Tree parent = getCurrentPath().getParentPath().getLeaf();
            if (parent instanceof BinaryTree expression && expression.getKind() == Tree.Kind.PLUS
                    && text(expression) != null) {
                return;
            }
            String value = text(node);
            long start = unit.trees().getSourcePositions().getStartPosition(unit.tree(), node);
            if (value != null && start >= 0 && !unit.source().startsWith("\"\"\"", (int) start)
                    && value.lines().filter(line -> !line.isBlank()).limit(2).count() == 2) {
                report(node, "複数行の文字列をテキストブロックで表してください");
            }
        }

        private static String text(Tree node) {
            if (node instanceof LiteralTree literal && literal.getValue() instanceof String value) {
                return value;
            }
            if (node instanceof ParenthesizedTree parentheses) {
                return text(parentheses.getExpression());
            }
            if (node instanceof BinaryTree binary && binary.getKind() == Tree.Kind.PLUS) {
                String first = text(binary.getLeftOperand());
                String second = text(binary.getRightOperand());
                return first == null || second == null ? null : first + second;
            }
            return null;
        }

        @Override
        public Void visitThrow(ThrowTree node, Void unused) {
            if (rule.equals(CAUSE) && node.getExpression() instanceof NewClassTree creation) {
                for (TreePath path = getCurrentPath().getParentPath(); path != null; path = path.getParentPath()) {
                    if (path.getLeaf() instanceof MethodTree || path.getLeaf() instanceof LambdaExpressionTree
                            || path.getLeaf() instanceof ClassTree) {
                        break;
                    }
                    if (path.getLeaf() instanceof CatchTree caught) {
                        Element original = unit.trees().getElement(new TreePath(path, caught.getParameter()));
                        if (!carriesCause(new TreePath(getCurrentPath(), creation), original)) {
                            report(node, "変換後の例外に、このcatchで捕捉した例外を渡してください");
                        }
                        break;
                    }
                }
            }
            return super.visitThrow(node, unused);
        }

        private boolean carriesCause(TreePath expression, Element original) {
            Tree node = expression.getLeaf();
            if (node instanceof ParenthesizedTree parentheses) {
                return carriesCause(new TreePath(expression, parentheses.getExpression()), original);
            }
            if (node instanceof TypeCastTree cast) {
                return carriesCause(new TreePath(expression, cast.getExpression()), original);
            }
            // メッセージ生成や別の値の構築に使っただけでは、例外の原因は保持されない。
            if (node instanceof NewClassTree wrapper && subtype(unit.trees().getTypeMirror(expression), "java.lang.Throwable")) {
                return wrapper.getArguments().stream().anyMatch(argument -> carriesCause(new TreePath(expression, argument), original));
            }
            return original != null && original.equals(unit.trees().getElement(expression));
        }

        @Override
        public Void visitAnnotation(AnnotationTree node, Void unused) {
            if (rule.equals(SUPPRESSION) && erased(type(node.getAnnotationType())).equals("java.lang.SuppressWarnings")) {
                new TreePathScanner<Void, Void>() {
                    private void check(Tree tree, Object constant) {
                        if (constant instanceof String id && RuleCatalog.byId(id) != null) {
                            report(tree, "ハーネス規約の例外をSuppressWarningsに指定しています");
                        }
                    }

                    @Override
                    public Void visitLiteral(LiteralTree literal, Void ignored) {
                        check(literal, literal.getValue());
                        return super.visitLiteral(literal, ignored);
                    }

                    @Override
                    public Void visitIdentifier(IdentifierTree id, Void ignored) {
                        if (unit.trees().getElement(getCurrentPath()) instanceof VariableElement variable) {
                            check(id, variable.getConstantValue());
                        }
                        return super.visitIdentifier(id, ignored);
                    }

                    @Override
                    public Void visitMemberSelect(MemberSelectTree member, Void ignored) {
                        if (unit.trees().getElement(getCurrentPath()) instanceof VariableElement variable) {
                            check(member, variable.getConstantValue());
                        }
                        return super.visitMemberSelect(member, ignored);
                    }
                }.scan(getCurrentPath(), null);
            }
            return super.visitAnnotation(node, unused);
        }

        private void sharedType(VariableTree node, VariableElement variable) {
            if (variable.getKind() == ElementKind.FIELD && variable.getModifiers().contains(Modifier.STATIC)
                    && SHARED_TYPES.contains(erased(variable.asType()))) {
                report(node, "既知の非スレッドセーフな型をstaticフィールドで共有しています");
            }
            if (variable.asType() instanceof DeclaredType declared && declared.getTypeArguments().size() == 2
                    && subtype(declared, "java.util.Map")) {
                TypeMirror key = declared.getTypeArguments().getFirst();
                if (key.getKind() == javax.lang.model.type.TypeKind.ARRAY
                        || Set.of("java.util.ArrayList", "java.util.HashSet", "java.util.Date").contains(erased(key))) {
                    report(node, "変更可能な型をMapのキーに使用しています");
                }
            }
        }

        private void checkFileResource(MethodInvocationTree factory) {
            TreePath value = resourcePipeline(getCurrentPath());
            TreePath use = value.getParentPath();
            if (use.getLeaf() instanceof VariableTree declaration && declaration.getInitializer() == value.getLeaf()
                    && unit.trees().getElement(use) instanceof VariableElement variable
                    && variable.getKind() == ElementKind.LOCAL_VARIABLE && subtype(variable.asType(), CLOSEABLE)) {
                checkLocalResource(declaration, variable, use.getParentPath());
            } else if (discardedOrConsumed(value, use)) {
                report(factory, UNRELEASED_FILE);
            }
        }

        private boolean discardedOrConsumed(TreePath value, TreePath use) {
            if (use.getLeaf() instanceof ExpressionStatementTree) {
                return true;
            }
            TreePath call = receiverCall(value);
            return call != null && !closes(call) && (subtype(unit.trees().getTypeMirror(value), BASE_STREAM)
                    || !subtype(unit.trees().getTypeMirror(call), CLOSEABLE) || borrowsReader(call));
        }

        private boolean borrowsReader(TreePath call) {
            // BufferedReader.lines() のストリームを閉じても、読み取り元のReaderは開いたままになる。
            return unit.trees().getElement(call) instanceof ExecutableElement method
                    && name(method.getEnclosingElement()).equals("java.io.BufferedReader")
                    && method.getSimpleName().contentEquals("lines") && method.getParameters().isEmpty();
        }

        private TreePath resourcePipeline(TreePath origin) {
            TreePath value = outsideWrappers(origin);
            // 中間操作を経由したストリームにも、元のリソースを閉じる責任が残る。
            TreePath call = receiverCall(value);
            while (call != null && subtype(unit.trees().getTypeMirror(value), BASE_STREAM)
                    && unit.trees().getElement(call) instanceof ExecutableElement method && subtype(method.getReturnType(), BASE_STREAM)) {
                value = outsideWrappers(call);
                call = receiverCall(value);
            }
            return value;
        }

        private static TreePath outsideWrappers(TreePath value) {
            while (value.getParentPath().getLeaf() instanceof ParenthesizedTree
                    || value.getParentPath().getLeaf() instanceof TypeCastTree) {
                value = value.getParentPath();
            }
            return value;
        }

        private static TreePath receiverCall(TreePath value) {
            TreePath access = value.getParentPath();
            if (access.getLeaf() instanceof MemberSelectTree select && select.getExpression() == value.getLeaf()) {
                TreePath call = access.getParentPath();
                if (call.getLeaf() instanceof MethodInvocationTree invocation && invocation.getMethodSelect() == select) {
                    return call;
                }
            }
            return null;
        }

        private static boolean closes(TreePath call) {
            return call != null && call.getLeaf() instanceof MethodInvocationTree invocation
                    && invocation.getMethodSelect() instanceof MemberSelectTree select && select.getIdentifier().contentEquals("close")
                    && invocation.getArguments().isEmpty();
        }

        private void checkLocalResource(VariableTree node, VariableElement variable, TreePath owner) {
            if (!(owner.getLeaf() instanceof BlockTree)) {
                return;
            }
            boolean[] handled = {false};
            new TreePathScanner<Void, Void>() {
                @Override
                public Void visitIdentifier(IdentifierTree id, Void unused) {
                    if (variable.equals(unit.trees().getElement(getCurrentPath()))) {
                        TreePath value = resourcePipeline(getCurrentPath());
                        TreePath use = value.getParentPath();
                        Tree parent = use.getLeaf();
                        if (closes(receiverCall(value)) || parent instanceof ReturnTree) {
                            handled[0] = true;
                        } else if (parent instanceof TryTree statement) {
                            handled[0] |= statement.getResources().contains(value.getLeaf());
                        } else if (parent instanceof VariableTree alias
                                && use.getParentPath().getLeaf() instanceof TryTree statement) {
                            handled[0] |= statement.getResources().contains(alias);
                        }
                    }
                    return super.visitIdentifier(id, unused);
                }
            }.scan(owner, null);
            if (!handled[0]) {
                report(node, UNRELEASED_FILE);
            }
        }

        private boolean constant(ExpressionTree node) {
            if (node instanceof ParenthesizedTree parenthesized) {
                return constant(parenthesized.getExpression());
            }
            return node instanceof LiteralTree
                    || unit.trees().getElement(TreePath.getPath(unit.tree(), node)) instanceof VariableElement variable
                    && variable.getConstantValue() != null;
        }

        private static boolean includesNull(ExpressionTree node) {
            while (node instanceof ParenthesizedTree parentheses) {
                node = parentheses.getExpression();
            }
            return node.getKind() == Tree.Kind.NULL_LITERAL || node instanceof ConditionalExpressionTree branches
                    && (includesNull(branches.getTrueExpression()) || includesNull(branches.getFalseExpression()));
        }
    }

    private JavaQualityRules() {}
}
