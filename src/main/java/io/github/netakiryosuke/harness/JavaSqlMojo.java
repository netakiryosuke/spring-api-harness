package io.github.netakiryosuke.harness;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.stream.Stream;

/** Spring JDBCとJPAのネイティブSQLをJavaの型情報から特定し、SQLFluffで検証する。 */
@Mojo(name = "check-java-sql", defaultPhase = LifecyclePhase.VERIFY,
        requiresDependencyResolution = ResolutionScope.COMPILE, threadSafe = true)
public final class JavaSqlMojo extends AbstractMojo {
    private static final List<Rule> RULES = List.of(Rule.KEYWORDS, Rule.ALIASES);
    private static final int BATCH_SIZE = 12;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;
    @Parameter(property = "harness.sqlDialect")
    private String sqlDialect;
    @Parameter(property = "harness.python", defaultValue = "python3")
    private String python;
    @Parameter(defaultValue = "${project.build.sourceEncoding}")
    private String encoding;

    private record SqlResult(List<ResourceAnalyzer.Diagnostic> findings, String error) {}

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        Path base = project.getBasedir().toPath().toAbsolutePath().normalize();
        Path build = base.resolve(project.getBuild().getDirectory()).normalize();
        EnumMap<Rule, List<CheckResult.Finding>> findings = new EnumMap<Rule, List<CheckResult.Finding>>(Rule.class);
        RULES.forEach(rule -> findings.put(rule, new ArrayList<>()));
        List<String> errors = new ArrayList<>();
        int count = 0;
        try {
            if (!"pom".equals(project.getPackaging())) {
                if (sqlDialect == null || sqlDialect.isBlank()) {
                    throw new IOException("SQLFluffのsqlDialectを明示してください");
                }
                List<Path> classpath = project.getCompileClasspathElements().stream().map(Path::of).toList();
                Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
                JavaSqlScanner.Scan scan = JavaSqlScanner.scan(base.toRealPath(), sources(base, build), classpath, charset, languageOptions());
                errors.addAll(scan.errors());
                count = scan.statements().size();
                for (int start = 0; start < count; start += BATCH_SIZE) {
                    inspect(scan.statements().subList(start, Math.min(start + BATCH_SIZE, count)), findings, errors);
                }
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            errors.add(e.toString());
        }
        List<CheckResult> checks = new ArrayList<>();
        for (Rule rule : RULES) {
            CheckResult result = CheckResult.completed(rule, findings.get(rule));
            if (!errors.isEmpty()) {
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

    private List<String> languageOptions() {
        Properties properties = project.getProperties();
        String release = properties.getProperty("maven.compiler.release");
        String source = properties.getProperty("maven.compiler.source");
        if (release != null) {
            return List.of("--release", release);
        }
        return source == null ? List.of() : List.of("--source", source);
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

    private void inspect(List<JavaSqlScanner.Statement> statements, Map<Rule, List<CheckResult.Finding>> findings,
                         List<String> errors) throws Exception {
        String input = JSON.writeValueAsString(statements.stream().map(JavaSqlScanner.Statement::sql).toList());
        SqlResult[] results = ResourceAnalyzer.run(SqlResult[].class, statements.getFirst().file(), input,
                python, "sql.py", sqlDialect, "java");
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
                Rule rule = RULES.stream().filter(r -> r.id.equals(diagnostic.code())).findFirst().orElseThrow();
                if (diagnostic.line() < 1 || diagnostic.column() < 1 || diagnostic.message() == null) {
                    throw new IOException("SQLFluffの診断の位置またはメッセージが不正です");
                }
                int line = statement.javaLine(diagnostic.line());
                String message = diagnostic.message() + " (SQL " + diagnostic.target() + ")";
                findings.get(rule).add(new CheckResult.Finding(statement.file(), line, 0, message));
            }
        }
    }
}
