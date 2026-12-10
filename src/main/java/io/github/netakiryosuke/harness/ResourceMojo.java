package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.openapi.OpenApiRules;
import io.github.netakiryosuke.harness.rules.sql.SqlRules;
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
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 明示されたSQLまたはOpenAPI文書を対応する解析器で検証する。 */
@Mojo(name = "check-resources", defaultPhase = LifecyclePhase.VERIFY, threadSafe = true)
public final class ResourceMojo extends SqlMojo {
    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File directory;
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private File buildDirectory;
    @Parameter(property = "harness.resourceSet", required = true)
    private String resourceSet;
    @Parameter
    private List<File> files;
    @Parameter
    private List<String> resourceRules;
    @Parameter(property = "harness.sqlDialect")
    private String sqlDialect;
    @Parameter(property = "harness.operationIdPattern")
    private String operationIdPattern;
    @Parameter(property = "harness.node", defaultValue = "node")
    private String node;
    /** インストールした @stoplight/spectral-cli のpackage.json。 */
    @Parameter(property = "harness.spectralPackage")
    private File spectralPackage;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        List<Rule> rules = switch (resourceSet) {
            case "sql" -> SqlRules.RULES;
            case "openapi" -> OpenApiRules.RULES;
            default -> throw new MojoExecutionException("resourceSetにはsqlまたはopenapiを指定してください");
        };
        List<CheckResult> checks = new ArrayList<>();
        Map<Rule, List<CheckResult.Finding>> findings = new HashMap<>();
        rules.forEach(r -> findings.put(r, new ArrayList<>()));
        Path base = directory.toPath();
        Set<String> disabled = Set.of();
        try {
            disabled = disabledRuleIds();
            List<String> known = rules.stream().map(Rule::id).toList();
            if (resourceRules != null && (resourceRules.isEmpty() || !known.containsAll(resourceRules))) {
                throw new IOException("resourceRulesの対象を確認してください: " + resourceRules);
            }
            List<Rule> enabled = selected(rules, disabled);
            if (!enabled.isEmpty()) {
                if (files == null || files.isEmpty() || Set.copyOf(files).size() != files.size()) {
                    throw new IOException("filesには対象ファイルを重複せず指定してください");
                }
                if (resourceSet.equals("sql") && (sqlDialect == null || sqlDialect.isBlank())) {
                    throw new IOException("SQLFluffのsqlDialectを明示してください");
                }
                if (resourceSet.equals("openapi") && (spectralPackage == null || !spectralPackage.isFile())) {
                    throw new IOException("Spectral CLIのspectralPackageを指定してください");
                }
                SqlRuntime runtime = resourceSet.equals("sql") ? openRuntime(buildDirectory.toPath()) : null;
                for (File input : files) {
                    inspect(base.toRealPath(), input.toPath(), runtime, enabled, findings);
                }
            }
            for (Rule rule : rules) {
                checks.add(enabled.contains(rule) ? CheckResult.completed(rule, findings.get(rule))
                        : CheckResult.skipped(rule, disabled.contains(rule.id()) ? "disabledRules" : "設定またはSQL方言で適用対象外"));
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            for (Rule rule : rules) {
                checks.add(disabled.contains(rule.id()) ? CheckResult.skipped(rule, "disabledRules")
                        : new CheckResult(rule, "ERROR", findings.get(rule), e.toString()));
            }
        }
        Map<String, String> inputs = Map.of("resourceSet", resourceSet, "configuration", resourceSet.equals("sql")
                ? String.valueOf(sqlDialect) : "OpenAPI 3.0/3.1");
        Reports.finish(buildDirectory.toPath().resolve(Reports.DIRECTORY).resolve(resourceSet + ".sarif"),
                checks, inputs, () -> Approvals.workingTree(base), getLog());
    }

    private List<Rule> selected(List<Rule> rules, Set<String> disabled) throws IOException {
        if (resourceSet.equals("sql")) {
            return enabledRules(SqlRules.selected(resourceRules, sqlDialect), disabled);
        }
        Rule patternRule = OpenApiRules.patternRule();
        if (!disabled.contains(patternRule.id()) && operationIdPattern == null
                && resourceRules != null && resourceRules.contains(patternRule.id())) {
            throw new IOException("harness.operationIdPatternを指定してください");
        }
        return enabledRules(rules, disabled).stream().filter(rule -> (operationIdPattern != null || !rule.equals(patternRule))
                && (resourceRules == null || resourceRules.contains(rule.id()))).toList();
    }

    private void inspect(Path base, Path input, SqlRuntime runtime, List<Rule> enabled,
                         Map<Rule, List<CheckResult.Finding>> findings) throws Exception {
        Path source = base.resolve(input).toRealPath();
        if (!source.startsWith(base) || !Files.isRegularFile(source)) {
            throw new IOException("対象にはモジュール内の通常ファイルが必要です: " + input);
        }
        String relative = base.relativize(source).toString().replace(File.separatorChar, '/');
        String content = Files.readString(source).replace("\r\n", "\n");
        if (content.isBlank()) {
            throw new IOException("空の検証対象です: " + relative);
        }
        ResourceAnalyzer.Diagnostic[] diagnostics = runtime != null
                ? runtime.run(ResourceAnalyzer.Diagnostic[].class, relative, content, sqlDialect, enabled)
                : ResourceAnalyzer.run(ResourceAnalyzer.Diagnostic[].class, relative, content, node, "openapi.cjs",
                        spectralPackage.getAbsolutePath(), OpenApiRules.engineCodes(enabled),
                        operationIdPattern == null ? "" : operationIdPattern);
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8));
        String snapshotId = HexFormat.of().formatHex(digest);
        for (ResourceAnalyzer.Diagnostic item : diagnostics) {
            Rule rule = RuleCatalog.byId(item.code());
            if (!enabled.contains(rule)) {
                throw new IOException("未知の診断: " + item.code());
            }
            if (item.line() < 1 || item.column() < 1 || item.target() == null || item.target().isBlank()
                    || item.message() == null || item.message().isBlank()) {
                throw new IOException("診断の対象を特定できません: " + relative);
            }
            findings.get(rule).add(new CheckResult.Finding(relative, item.line(), item.column(), item.message())
                    .identifiedBy(item.target(), rule.fingerprint(relative, item.target(), snapshotId, runtime != null ? sqlDialect : rule.equals(OpenApiRules.patternRule()) ? operationIdPattern : null)));
        }
    }
}
