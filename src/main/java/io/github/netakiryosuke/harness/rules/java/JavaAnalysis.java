package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;
import com.sun.source.util.SourcePositions;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;

import javax.lang.model.element.Element;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.StandardLocation;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 同じMavenモジュールの各ソース集合を一度だけ型解析し、規約間で共有する。 */
public final class JavaAnalysis implements AutoCloseable {
    private final Map<Boolean, List<Unit>> snapshots = new HashMap<>();
    private final Map<Boolean, IOException> failures = new HashMap<>();
    private final List<StandardJavaFileManager> managers = new ArrayList<>();

    @FunctionalInterface
    public interface Check {
        void inspect(Unit unit, List<CheckResult.Finding> findings) throws IOException;
    }

    public record Unit(CompilationUnitTree tree, Trees trees, Elements elements, Types types, String source,
                       StaticRuleSet.Inputs inputs) {
        public CheckResult.Finding finding(Rule rule, Tree node, String message) {
            SourcePositions positions = trees.getSourcePositions();
            long start = positions.getStartPosition(tree, node);
            long end = positions.getEndPosition(tree, node);
            String path = inputs.base().relativize(Path.of(tree.getSourceFile().toUri())).toString().replace('\\', '/');
            if (start < 0 || end <= start || end > source.length()) {
                return new CheckResult.Finding(path, 0, 0, message);
            }
            TreePath owner = TreePath.getPath(tree, node);
            while (owner != null && owner.getLeaf().getKind() != Tree.Kind.METHOD
                    && !(owner.getLeaf() instanceof com.sun.source.tree.ClassTree)) {
                owner = owner.getParentPath();
            }
            Element element = owner == null ? null : trees.getElement(owner);
            String scope = element == null ? path : element.getEnclosingElement() + "#" + element;
            String subject = source.substring((int) start, (int) end).replace("\r\n", "\n");
            long line = tree.getLineMap().getLineNumber(start);
            long column = tree.getLineMap().getColumnNumber(start);
            return new CheckResult.Finding(path, (int) line, (int) column, message)
                    .identifiedBy(scope + " @ " + line + ":" + column,
                            rule.fingerprint(path, scope, Long.toString(line), Long.toString(column), subject, message));
        }
    }

    public static List<CheckResult> evaluate(StaticRuleSet.Inputs inputs, List<Rule> enabled, boolean testSources,
                                              Map<Rule, Check> checks) {
        try {
            if (inputs.analysis() != null) {
                return results(inputs.analysis().units(inputs, testSources), enabled, checks);
            }
            try (JavaAnalysis analysis = new JavaAnalysis()) {
                return results(analysis.units(inputs, testSources), enabled, checks);
            }
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            return enabled.stream().map(rule -> CheckResult.error(rule, failure.toString())).toList();
        }
    }

    private static List<CheckResult> results(List<Unit> units, List<Rule> enabled, Map<Rule, Check> checks) {
        if (units.isEmpty()) {
            return enabled.stream().map(rule -> CheckResult.skipped(rule, "対象のJavaソースがありません")).toList();
        }
        return enabled.stream().map(rule -> {
            List<CheckResult.Finding> findings = new ArrayList<>();
            try {
                for (Unit unit : units) {
                    checks.get(rule).inspect(unit, findings);
                }
                return CheckResult.completed(rule, findings);
            } catch (IOException | RuntimeException failure) {
                return CheckResult.error(rule, failure.toString());
            }
        }).toList();
    }

    private List<Unit> units(StaticRuleSet.Inputs inputs, boolean test) throws Exception {
        if (failures.containsKey(test)) {
            throw failures.get(test);
        }
        if (!snapshots.containsKey(test)) {
            try {
                snapshots.put(test, load(inputs, test));
            } catch (IOException failure) {
                failures.put(test, failure);
                throw failure;
            }
        }
        return snapshots.get(test);
    }

    private List<Unit> load(StaticRuleSet.Inputs inputs, boolean test) throws Exception {
        StaticRuleSet.JavaInput input = inputs.javaInput().call();
        int groupIndex = test ? 1 : 0;
        if (groupIndex >= input.sourceSets().size()) {
            return List.of();
        }
        StaticRuleSet.SourceSet group = input.sourceSets().get(groupIndex);
        if (group.files().isEmpty()) {
            return List.of();
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IOException("Javaの型検査にはJDKが必要です");
        }
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        StandardJavaFileManager manager = compiler.getStandardFileManager(diagnostics, Locale.ROOT, input.encoding());
        managers.add(manager);
        JavacTask task = createTask(compiler, manager, diagnostics, group, inputs.output());
        Trees trees = Trees.instance(task);
        Iterable<? extends CompilationUnitTree> parsed = task.parse();
        task.analyze();
        for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
            if (diagnostic.getKind() == Diagnostic.Kind.ERROR) {
                throw new IOException(diagnostic.toString());
            }
        }
        List<Unit> units = new ArrayList<>();
        for (CompilationUnitTree tree : parsed) {
            units.add(new Unit(tree, trees, task.getElements(), task.getTypes(),
                    tree.getSourceFile().getCharContent(false).toString(), inputs));
        }
        return List.copyOf(units);
    }

    /** 通常の型解析とJava内SQLの抽出で同じモジュール境界を使う。 */
    public static JavacTask createTask(JavaCompiler compiler, StandardJavaFileManager manager,
                                      DiagnosticCollector<JavaFileObject> diagnostics, StaticRuleSet.SourceSet group,
                                      Path output) throws IOException {
        manager.setLocationFromPaths(StandardLocation.CLASS_PATH, group.classpath());
        List<Path> moduleRoots = group.files().stream()
                .filter(file -> file.getFileName().toString().equals("module-info.java"))
                .map(Path::getParent).distinct().toList();
        manager.setLocationFromPaths(StandardLocation.SOURCE_PATH, moduleRoots);
        if (!moduleRoots.isEmpty()) {
            manager.setLocationFromPaths(StandardLocation.MODULE_PATH,
                    group.classpath().stream().filter(path -> !path.equals(output)).toList());
        }
        List<String> options = new ArrayList<>(List.of("-proc:none", "-implicit:none"));
        options.addAll(group.languageOptions());
        return (JavacTask) compiler.getTask(null, manager, diagnostics, options, null,
                manager.getJavaFileObjectsFromPaths(group.files()));
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (StandardJavaFileManager manager : managers) {
            try {
                manager.close();
            } catch (IOException issue) {
                if (failure == null) {
                    failure = issue;
                } else {
                    failure.addSuppressed(issue);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
