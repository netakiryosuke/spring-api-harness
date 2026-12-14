package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.sql.JavaSqlScanner;
import io.github.netakiryosuke.harness.rules.sql.SqlRules;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import tools.jackson.databind.json.JsonMapper;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Spring JDBCとJPAのネイティブSQLをJavaの型情報から特定し、SQLFluffで検証する。 */
@Mojo(name = "check-java-sql", defaultPhase = LifecyclePhase.VERIFY,
        requiresDependencyResolution = ResolutionScope.COMPILE, threadSafe = true)
public final class JavaSqlMojo extends SqlMojo {
    private static final int BATCH_SIZE = 12;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Inject
    private MavenPluginManager plugins;

    @Parameter(property = "harness.sqlDialect")
    private String sqlDialect;
    @Parameter
    private List<String> resourceRules;
    @Parameter(defaultValue = "${project.build.sourceEncoding}")
    private String encoding;

    private record SqlResult(List<ResourceAnalyzer.Diagnostic> findings, String error) {}

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        Path base = project.getBasedir().toPath().toAbsolutePath().normalize();
        Path build = base.resolve(project.getBuild().getDirectory()).normalize();
        Map<Rule, List<CheckResult.Finding>> findings = new HashMap<>();
        SqlRules.RULES.forEach(rule -> findings.put(rule, new ArrayList<>()));
        List<String> errors = new ArrayList<>();
        List<Rule> enabled = SqlRules.RULES;
        Set<String> disabled = Set.of();
        int count = 0;
        try {
            disabled = disabledRuleIds();
            enabled = enabledRules(SqlRules.selected(resourceRules, sqlDialect), disabled);
            if (!"pom".equals(project.getPackaging()) && !enabled.isEmpty()) {
                if (sqlDialect == null || sqlDialect.isBlank()) {
                    throw new IOException("SQLFluffのsqlDialectを明示してください");
                }
                List<Path> classpath = project.getCompileClasspathElements().stream().map(Path::of).toList();
                Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
                Path output = base.resolve(project.getBuild().getOutputDirectory()).normalize();
                StaticRuleSet.SourceSet main = new StaticRuleSet.SourceSet(sources(base, build),
                        JavaLanguage.options(project, session, plugins, false), classpath);
                JavaSqlScanner.Scan scan = JavaSqlScanner.scan(base.toRealPath(), output, main, charset);
                errors.addAll(scan.errors());
                count = scan.statements().size();
                if (count > 0) {
                    SqlRuntime runtime = openRuntime(build);
                    for (int start = 0; start < count; start += BATCH_SIZE) {
                        inspect(runtime, scan.statements().subList(start, Math.min(start + BATCH_SIZE, count)), enabled, findings, errors);
                    }
                }
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            errors.add(e.toString());
        }
        List<CheckResult> checks = new ArrayList<>();
        for (Rule rule : SqlRules.RULES) {
            CheckResult result = CheckResult.completed(rule, findings.get(rule));
            if (disabled.contains(rule.id())) {
                result = CheckResult.skipped(rule, "disabledRules");
            } else if (!enabled.contains(rule)) {
                result = CheckResult.skipped(rule, "設定またはSQL方言で適用対象外");
            } else if (!errors.isEmpty()) {
                result = new CheckResult(rule, "ERROR", result.findings(), String.join("\n", errors));
            } else if (count == 0) {
                result = CheckResult.skipped(rule, "対象のJava内SQLがありません");
            }
            checks.add(result);
        }
        Reports.finish(build.resolve(Reports.DIRECTORY).resolve("java-sql.sarif"), checks,
                Map.of("sqlDialect", String.valueOf(sqlDialect), "statements", Integer.toString(count)),
                () -> Approvals.workingTree(base), getLog());
    }

    private List<Path> sources(Path base, Path build) throws IOException {
        Path realBase = base.toRealPath();
        TreeSet<Path> sources = new TreeSet<>();
        for (String entry : project.getCompileSourceRoots()) {
            Path root = base.resolve(entry).normalize();
            if (root.startsWith(build) || !Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> paths = Files.walk(root)) {
                for (Path file : paths.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".java")).toList()) {
                    Path source = file.toRealPath();
                    if (!source.startsWith(realBase)) {
                        throw new IOException("モジュール外のJavaソース: " + file);
                    }
                    sources.add(source);
                }
            }
        }
        return List.copyOf(sources);
    }

    private void inspect(SqlRuntime runtime, List<JavaSqlScanner.Statement> statements, List<Rule> enabled,
                         Map<Rule, List<CheckResult.Finding>> findings,
                         List<String> errors) throws Exception {
        String input = JSON.writeValueAsString(statements.stream().map(JavaSqlScanner.Statement::sql).toList());
        SqlResult[] results = runtime.run(SqlResult[].class, statements.getFirst().file(), input, sqlDialect, enabled, "java");
        if (results.length != statements.size()) {
            throw new IOException("SQLFluffの検証結果が不足しています");
        }
        for (int i = 0; i < results.length; i++) {
            SqlResult result = results[i];
            JavaSqlScanner.Statement statement = statements.get(i);
            if (result.error() != null) {
                errors.add(statement.file() + ":" + statement.expressionLine() + " " + result.error());
                continue;
            }
            for (ResourceAnalyzer.Diagnostic diagnostic : result.findings()) {
                Rule rule = RuleCatalog.byId(diagnostic.code());
                if (!enabled.contains(rule)) {
                    throw new IOException("未知のSQLFluff診断: " + diagnostic.code());
                }
                if (diagnostic.line() < 1 || diagnostic.column() < 1 || diagnostic.message() == null) {
                    throw new IOException("SQLFluffの診断の位置またはメッセージが不正です");
                }
                int line = statement.javaLine(diagnostic.line());
                String message = diagnostic.message() + " (SQL " + diagnostic.target() + ")";
                String target = "SQL @ " + statement.expressionLine() + ": " + diagnostic.target();
                findings.get(rule).add(new CheckResult.Finding(statement.file(), line, 0, message)
                        .identifiedBy(target, rule.fingerprint(statement.file(), target, statement.sql(), sqlDialect)));
            }
        }
    }
}
