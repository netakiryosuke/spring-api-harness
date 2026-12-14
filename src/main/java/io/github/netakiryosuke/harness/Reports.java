package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.Log;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class Reports {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final String DIRECTORY = "spring-api-harness";

    @FunctionalInterface
    interface ApprovalSource {
        Approvals.Scope load() throws IOException;
    }

    static void finish(Path output, List<CheckResult> checks, Map<String, String> inputs,
                       ApprovalSource source, Log log) throws MojoExecutionException, MojoFailureException {
        Approvals approvals = Approvals.EMPTY;
        try {
            Approvals.Scope scope = source.load();
            approvals = scope.approvals();
            inputs = new TreeMap<>(inputs);
            inputs.put("approvalModule", scope.module());
            checks = checks.stream().map(c -> scope.approvals().apply(scope.module(), c)).toList();
        } catch (IOException e) {
            checks = checks.stream().map(c -> CheckResult.error(c.rule(), c.findings(),
                    e + (c.reason().isEmpty() ? "" : " / " + c.reason()))).toList();
        }
        report(output, checks, inputs, approvals, log);
    }

    static void report(Path output, List<CheckResult> checks, Map<String, String> inputs, Approvals approvals, Log log)
            throws MojoExecutionException, MojoFailureException {
        ObjectNode report = JSON.createObjectNode().put("version", "2.1.0");
        ArrayNode runs = report.putArray("runs");
        for (CheckResult check : checks) {
            ObjectNode run = runs.addObject();
            ObjectNode driver = run.putObject("tool").putObject("driver").put("name", check.rule().tool());
            ObjectNode definition = driver.putArray("rules").addObject().put("id", check.rule().id());
            definition.putObject("properties").put("waivable", approvals.waivable(check.rule()))
                    .put("revision", check.rule().revision());
            definition.putObject("shortDescription").put("text", check.rule().description());
            definition.putObject("help").put("text", check.rule().guidance());
            ObjectNode properties = run.putObject("properties").put("status", check.status().name()).put("reason", check.reason());
            inputs.forEach(properties::put);
            boolean successful = check.status() != Status.ERROR;
            ObjectNode invocation = run.putArray("invocations").addObject().put("executionSuccessful", successful);
            if (!successful) {
                invocation.putArray("toolExecutionNotifications").addObject().put("level", "error")
                        .putObject("message").put("text", check.reason());
            }
            ArrayNode results = run.putArray("results");
            for (CheckResult.Finding finding : check.findings()) {
                ObjectNode result = results.addObject().put("ruleId", check.rule().id()).put("level", "error");
                result.putObject("message").put("text", finding.message());
                if (!finding.file().isEmpty()) {
                    location(result, finding);
                }
                boolean eligible = successful && approvals.waivable(check.rule()) && finding.fingerprint() != null;
                ObjectNode detail = result.putObject("properties").put("waivable", eligible);
                String diagnostic = consoleDiagnostic(check.rule().id(), finding);
                if (eligible) {
                    detail.put("file", finding.file()).put("target", finding.target());
                    result.putObject("partialFingerprints").put("harnessFinding/v1", finding.fingerprint());
                }
                if (eligible && finding.approval() != null) {
                    CheckResult.Approval approval = finding.approval();
                    ObjectNode audit = result.putArray("suppressions").addObject().put("kind", "external")
                            .put("status", "accepted").put("justification", approval.reason())
                            .putObject("properties").put("approvedBy", approval.approvedBy())
                            .put("approvedAt", approval.approvedAt()).put("disposition", approval.disposition());
                    if (approval.approvalRef() != null) {
                        audit.put("approvalRef", approval.approvalRef());
                    }
                    detail.put("status", Status.WAIVED.name());
                    log.info("WAIVED " + diagnostic + " (" + approval.approvedBy() + ")");
                } else {
                    detail.put("status", Status.FAIL.name());
                    log.error(diagnostic + (eligible ? " [修正優先・例外申請可 " + finding.fingerprint() + "]"
                            : " [例外申請不可・修正が必要]"));
                }
            }
            log.info(check.status() + " " + check.rule().id() + " " + check.reason());
            if (check.status() == Status.FAIL) {
                log.info(check.rule().guidance());
            }
        }
        try {
            write(output, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(report));
        } catch (IOException e) {
            throw new MojoExecutionException("検証結果を保存できません: " + output, e);
        }
        if (checks.stream().anyMatch(c -> c.status() == Status.ERROR)) {
            throw new MojoExecutionException("検査を完了できません: " + output);
        }
        if (checks.stream().anyMatch(c -> c.status() == Status.FAIL)) {
            throw new MojoFailureException("未解決の規約違反があります: " + output);
        }
    }

    private static String consoleDiagnostic(String ruleId, CheckResult.Finding finding) {
        if (finding.file().isEmpty()) {
            return ruleId + " " + finding.message();
        }
        String location = finding.file();
        if (finding.line() > 0) {
            location += ":" + finding.line();
            if (finding.column() > 0) {
                location += ":" + finding.column();
            }
        }
        return ruleId + " " + location + " " + finding.message();
    }

    private static void location(ObjectNode result, CheckResult.Finding finding) {
        ObjectNode physical = result.putArray("locations").addObject().putObject("physicalLocation");
        try {
            physical.putObject("artifactLocation").put("uri", new URI(null, null, finding.file(), null).toASCIIString());
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("不正なファイル名: " + finding.file(), e);
        }
        if (finding.line() > 0) {
            ObjectNode region = physical.putObject("region").put("startLine", finding.line());
            if (finding.column() > 0) {
                region.put("startColumn", finding.column());
            }
        }
    }

    static void write(Path path, byte[] bytes) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), "harness-", ".tmp");
        try {
            Files.write(temporary, bytes);
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Reports() {}
}
