package io.github.netakiryosuke.harness;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** 明示されたSQLまたはOpenAPI文書を利用側が用意した解析器で検証する。 */
@Mojo(name = "check-resources", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
public final class ResourceMojo extends AbstractMojo {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final long TIMEOUT_SECONDS = 60;

    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File directory;
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private File buildDirectory;
    @Parameter(property = "harness.resourceSet", required = true)
    private String resourceSet;
    @Parameter(required = true)
    private List<File> files;
    @Parameter
    private List<String> resourceRules;
    @Parameter(property = "harness.sqlDialect")
    private String sqlDialect;
    @Parameter(property = "harness.python", defaultValue = "python3")
    private String python;
    @Parameter(property = "harness.node", defaultValue = "node")
    private String node;
    /** インストールした @stoplight/spectral-cli のpackage.json。 */
    @Parameter(property = "harness.spectralPackage")
    private File spectralPackage;

    private record Diagnostic(String code, int line, int column, String message, String target) {}

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        List<Rule> rules = switch (resourceSet) {
            case "sql" -> List.of(Rule.KEYWORDS, Rule.ALIASES);
            case "openapi" -> List.of(Rule.OPERATION_ID);
            default -> throw new MojoExecutionException("resourceSetにはsqlまたはopenapiを指定してください");
        };
        var checks = new ArrayList<CheckResult>();
        var findings = new EnumMap<Rule, List<CheckResult.Finding>>(Rule.class);
        rules.forEach(r -> findings.put(r, new ArrayList<>()));
        Path base = directory.toPath();
        try {
            var enabled = resourceRules == null ? rules.stream().map(r -> r.id).toList() : resourceRules;
            if (enabled.isEmpty() || !rules.stream().map(r -> r.id).toList().containsAll(enabled)) {
                throw new IOException("resourceRulesの対象を確認してください: " + enabled);
            }
            if (files.isEmpty() || Set.copyOf(files).size() != files.size()) {
                throw new IOException("filesには対象ファイルを重複せず指定してください");
            }
            if (resourceSet.equals("sql") && (sqlDialect == null || sqlDialect.isBlank())) {
                throw new IOException("SQLFluffのsqlDialectを明示してください");
            }
            if (resourceSet.equals("openapi") && (spectralPackage == null || !spectralPackage.isFile())) {
                throw new IOException("Spectral CLIのspectralPackageを指定してください");
            }
            for (File input : files) {
                inspect(base.toRealPath(), input.toPath(), findings);
            }
            for (Rule rule : rules) {
                checks.add(enabled.contains(rule.id) ? CheckResult.completed(rule, findings.get(rule))
                        : CheckResult.skipped(rule, "resourceRules"));
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            for (Rule rule : rules) {
                checks.add(new CheckResult(rule, "ERROR", findings.get(rule), e.toString()));
            }
        }
        var inputs = Map.of("resourceSet", resourceSet, "configuration", resourceSet.equals("sql")
                ? String.valueOf(sqlDialect) : "OpenAPI 3.0/3.1");
        Reports.finish(buildDirectory.toPath().resolve(Reports.DIRECTORY).resolve(resourceSet + ".sarif"),
                checks, inputs, () -> Approvals.workingTree(base), getLog());
    }

    private void inspect(Path base, Path input, Map<Rule, List<CheckResult.Finding>> findings) throws Exception {
        Path source = base.resolve(input).toRealPath();
        if (!source.startsWith(base) || !Files.isRegularFile(source)) {
            throw new IOException("対象にはモジュール内の通常ファイルが必要です: " + input);
        }
        String relative = base.relativize(source).toString().replace(File.separatorChar, '/');
        String content = Files.readString(source).replace("\r\n", "\n");
        if (content.isBlank()) {
            throw new IOException("空の検証対象です: " + relative);
        }
        Path temporary = Files.createTempDirectory("spring-api-harness-");
        boolean sql = resourceSet.equals("sql");
        Path adapter = temporary.resolve(sql ? "sql.py" : "openapi.cjs");
        Path snapshot = temporary.resolve("source");
        Path output = temporary.resolve("diagnostics.json");
        Path errors = temporary.resolve("errors");
        try {
            Files.writeString(snapshot, content);
            try (var stream = ResourceMojo.class.getResourceAsStream(adapter.getFileName().toString())) {
                if (stream == null) {
                    throw new IOException("解析器のアダプターが見つかりません");
                }
                Files.copy(stream, adapter);
            }
            var command = sql ? List.of(python, "-I", adapter.toString(), snapshot.toString(), sqlDialect)
                    : List.of(node, adapter.toString(), snapshot.toString(), spectralPackage.getAbsolutePath());
            var process = new ProcessBuilder(command).directory(temporary.toFile())
                    .redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            try {
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IOException(relative + ": 解析がタイムアウトしました");
                }
                if (process.exitValue() != 0) {
                    throw new IOException(relative + ": " + Files.readString(errors).strip());
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor();
                }
            }
            var digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
            String snapshotId = HexFormat.of().formatHex(digest);
            var diagnostics = JSON.readValue(output.toFile(), Diagnostic[].class);
            for (var item : diagnostics) {
                Rule rule = findings.keySet().stream().filter(r -> r.id.equals(item.code())).findFirst()
                        .orElseThrow(() -> new IOException("未知の診断: " + item.code()));
                if (item.line() < 1 || item.column() < 1 || item.target() == null || item.target().isBlank()
                        || item.message() == null || item.message().isBlank()) {
                    throw new IOException("診断の対象を特定できません: " + relative);
                }
                findings.get(rule).add(new CheckResult.Finding(relative, item.line(), item.column(), item.message())
                        .identifiedBy(item.target(), rule.fingerprint(relative, item.target(), snapshotId, sql ? sqlDialect : null)));
            }
        } finally {
            for (Path generated : List.of(adapter, snapshot, output, errors, temporary)) {
                Files.deleteIfExists(generated);
            }
        }
    }
}
