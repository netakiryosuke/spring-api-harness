package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Javaソースの構文木を解析し、同じ入力を使う規約に渡す。 */
public final class JavaRules {
    private static final String NAME = "java";
    /** メンバーの定義元を呼び出しから追えるよう、個別・ワイルドカードのstatic importを禁止する。 */
    private static final Rule STATIC_IMPORT = new Rule(NAME, "java.no-static-import", "javac", 1,
            "static importを使用しない", "宣言元の型をimportし、型名を付けてメンバーを参照してください。",
            new RuleExample("java", "import static java.util.Objects.requireNonNull;", "import java.util.Objects;"));
    private static final List<SyntaxCheck> CHECKS = List.of(
            new SyntaxCheck(new Rule(NAME, "java.no-var", "javac", 1, "Javaの型宣言でvarを使用しない",
                    "変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。",
                    new RuleExample("java", "var name = \"Ada\";", "String name = \"Ada\";")),
                    ExplicitTypeCheck::inspect),
            new SyntaxCheck(STATIC_IMPORT, JavaRules::inspectStaticImports));

    public static final StaticRuleSet SET = new StaticRuleSet(NAME,
            CHECKS.stream().map(SyntaxCheck::rule).toList(),
            (inputs, enabled) -> evaluate(inputs.base(), inputs.javaInput().call(), enabled));

    @FunctionalInterface
    private interface Inspector {
        void inspect(Rule rule, CompilationUnitTree unit, SourcePositions positions, Path base,
                     List<CheckResult.Finding> findings) throws IOException;
    }

    private record SyntaxCheck(Rule rule, Inspector inspector) {}

    public static List<CheckResult> evaluate(Path base, StaticRuleSet.JavaInput input, List<Rule> enabled) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("Javaの構文検査にはJDKが必要です");
        }
        Set<Rule> active = Set.copyOf(enabled);
        List<SyntaxCheck> checks = CHECKS.stream().filter(check -> active.contains(check.rule())).toList();
        Map<Rule, List<CheckResult.Finding>> findings = new HashMap<>();
        checks.forEach(check -> findings.put(check.rule(), new ArrayList<>()));
        boolean hasSources = false;
        for (StaticRuleSet.SourceSet group : input.sourceSets()) {
            if (group.files().isEmpty()) {
                continue;
            }
            hasSources = true;
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, input.encoding())) {
                JavacTask task = (JavacTask) compiler.getTask(null, manager, diagnostics, group.languageOptions(), null,
                        manager.getJavaFileObjectsFromPaths(group.files()));
                SourcePositions positions = Trees.instance(task).getSourcePositions();
                Iterable<? extends CompilationUnitTree> units = task.parse();
                for (Diagnostic<? extends JavaFileObject> issue : diagnostics.getDiagnostics()) {
                    if (issue.getKind() == Diagnostic.Kind.ERROR) {
                        return enabled.stream().map(rule -> CheckResult.error(rule, findings.get(rule), issue.toString())).toList();
                    }
                }
                for (CompilationUnitTree unit : units) {
                    for (SyntaxCheck check : checks) {
                        check.inspector().inspect(check.rule(), unit, positions, base, findings.get(check.rule()));
                    }
                }
            }
        }
        return hasSources ? enabled.stream().map(rule -> CheckResult.completed(rule, findings.get(rule))).toList()
                : enabled.stream().map(rule -> CheckResult.skipped(rule, "main・testのJavaソースがありません")).toList();
    }

    private static void inspectStaticImports(Rule rule, CompilationUnitTree unit, SourcePositions positions,
                                             Path base, List<CheckResult.Finding> findings) {
        String file = base.relativize(Path.of(unit.getSourceFile().toUri())).toString().replace('\\', '/');
        Map<String, Integer> occurrences = new HashMap<>();
        for (ImportTree declaration : unit.getImports()) {
            if (declaration.isStatic()) {
                String member = declaration.getQualifiedIdentifier().toString();
                int ordinal = occurrences.merge(member, 1, Integer::sum);
                long start = positions.getStartPosition(unit, declaration);
                findings.add(new CheckResult.Finding(file, (int) unit.getLineMap().getLineNumber(start),
                        (int) unit.getLineMap().getColumnNumber(start), member + " のstatic import。" + rule.guidance())
                        .identifiedBy(member, rule.fingerprint(file, member, Integer.toString(ordinal))));
            }
        }
    }

    private JavaRules() {}
}
