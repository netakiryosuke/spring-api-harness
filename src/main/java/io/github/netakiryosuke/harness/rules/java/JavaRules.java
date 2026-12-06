package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.Trees;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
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
    private static final List<SyntaxCheck> CHECKS = List.of(
            new SyntaxCheck(new Rule(NAME, "java.no-var", "javac", 1, "Javaの型宣言でvarを使用しない",
                    "変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。"),
                    true, ExplicitTypeCheck::inspect));

    public static final StaticRuleSet SET = new StaticRuleSet(NAME,
            CHECKS.stream().map(SyntaxCheck::rule).toList(),
            Set.copyOf(CHECKS.stream().filter(SyntaxCheck::disableable).map(SyntaxCheck::rule).toList()),
            (inputs, enabled) -> evaluate(inputs.base(), inputs.javaInput().call(), enabled));

    @FunctionalInterface
    private interface Inspector {
        void inspect(Rule rule, CompilationUnitTree unit, SourcePositions positions, Path base,
                     List<CheckResult.Finding> findings) throws IOException;
    }

    private record SyntaxCheck(Rule rule, boolean disableable, Inspector inspector) {}

    public static List<CheckResult> evaluate(Path base, StaticRuleSet.JavaInput input, List<Rule> enabled) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("varの検査にはJDKが必要です");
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
                        return enabled.stream().map(rule -> new CheckResult(rule, "ERROR", findings.get(rule), issue.toString())).toList();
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

    private JavaRules() {}
}
