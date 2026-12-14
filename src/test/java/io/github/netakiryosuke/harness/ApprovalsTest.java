package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;
import io.github.netakiryosuke.harness.rules.dependencies.PomDependencies;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

class ApprovalsTest {
    @TempDir Path directory;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROJECT = "services/orders";

    private static final String APPROVED_AT = "2026-01-15T09:30+09:00";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        Assertions.assertNotNull(id);
        Approvals.Entry entry = new Approvals.Entry(PROJECT, rule.id(), finding.file(), finding.target(), id,
                "accepted", "reviewer", APPROVED_AT, "互換性試験済み");
        byte[] data = JSON.writeValueAsBytes(new Approvals.Ledger(List.of(), List.of(entry)));
        return Approvals.read(new ByteArrayInputStream(data));
    }

    @Test
    void reportsOnlyTheApprovedDependencyInAMixedResult() throws Exception {
        List<CheckResult.Finding> findings = pom("").changesTo("pom.xml", pom("<dependency><groupId>example</groupId>"
                + "<artifactId>a</artifactId><version>1</version></dependency>"
                + "<dependency><groupId>example</groupId><artifactId>b</artifactId><version>1</version></dependency>"));
        Approvals store = approvals(DependencyRules.DIRECT_DEPENDENCIES, findings.getFirst());
        CheckResult mixed = store.apply(PROJECT, CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, findings));
        Path report = directory.resolve("mixed.sarif");
        Assertions.assertThrows(MojoFailureException.class,
                () -> Reports.report(report, List.of(mixed), Map.of(), store, new SystemStreamLog()));
        JsonNode run = JSON.readTree(report.toFile()).at("/runs/0");
        Assertions.assertEquals("FAIL", run.at("/properties/status").asString());
        JsonNode results = run.get("results");
        Assertions.assertEquals("WAIVED", results.get(0).at("/properties/status").asString());
        Assertions.assertEquals("accepted", results.get(0).at("/suppressions/0/status").asString());
        Assertions.assertEquals(APPROVED_AT, results.get(0).at("/suppressions/0/properties/approvedAt").asString());
        Assertions.assertEquals("FAIL", results.get(1).at("/properties/status").asString());
    }

    @Test
    void executionErrorsTakePrecedenceAndKeepPartialFindingsIneligible() throws Exception {
        Rule rule = DependencyRules.DIRECT_DEPENDENCIES;
        List<CheckResult.Finding> findings = pom("").changesTo("pom.xml", pom("", "2"));
        Approvals store = approvals(rule, findings.getFirst());
        CheckResult error = store.apply(PROJECT, CheckResult.error(rule, findings, "解析不能"));
        CheckResult fail = CheckResult.completed(RuleCatalog.byId("java.no-var"),
                List.of(new CheckResult.Finding("Sample.java", 1, 1, "型の省略")));
        Path report = directory.resolve("error.sarif");
        Assertions.assertThrows(MojoExecutionException.class,
                () -> Reports.report(report, List.of(fail, error), Map.of(), store, new SystemStreamLog()));
        JsonNode run = JSON.readTree(report.toFile()).at("/runs/1");
        Assertions.assertEquals("ERROR", run.at("/properties/status").asString());
        Assertions.assertFalse(run.at("/invocations/0/executionSuccessful").asBoolean());
        Assertions.assertEquals(1, run.get("results").size());
        Assertions.assertFalse(run.at("/results/0/properties/waivable").asBoolean());
        Assertions.assertFalse(run.at("/results/0").has("suppressions"));
    }

    @Test
    void rejectsAmbiguousDuplicateFindings() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        Approvals store = approvals(DependencyRules.DIRECT_DEPENDENCIES, finding);
        CheckResult duplicated = CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, List.of(finding, finding));
        CheckResult result = store.apply(PROJECT, duplicated);
        Assertions.assertEquals(Status.FAIL, result.status());
        Assertions.assertTrue(result.findings().stream().allMatch(f -> f.fingerprint() == null));
    }

    @Test
    void neverWaivesHardRuleOrExecutionErrorEvenWithMatchingRecord() throws Exception {
        for (Rule rule : List.of(RuleCatalog.byId("layered.domain-dependency"), RuleCatalog.byId("sqlfluff.CP01"), RuleCatalog.byId("sqlfluff.AL06"))) {
            Assertions.assertFalse(Approvals.EMPTY.waivable(rule));
            CheckResult.Finding diagnostic = new CheckResult.Finding("fixture", 1, 1, rule.description())
                    .identifiedBy("target", rule.fingerprint("fixture", "target"));
            Assertions.assertThrows(IOException.class, () -> approvals(rule, diagnostic));
        }
        Approvals store = Approvals.read(bytes("""
                {"nonWaivableRules":["spectral.operation-operationId"],"exceptions":[]}
                """));
        Assertions.assertTrue(Approvals.EMPTY.waivable(RuleCatalog.byId("spectral.operation-operationId")));
        Assertions.assertFalse(store.waivable(RuleCatalog.byId("spectral.operation-operationId")));
        Assertions.assertFalse(store.waivable(RuleCatalog.byId("layered.domain-dependency")));
        Assertions.assertTrue(store.waivable(DependencyRules.DIRECT_DEPENDENCIES));
        Assertions.assertEquals(Status.ERROR, store.apply(PROJECT, CheckResult.error(RuleCatalog.byId("sqlfluff.CP01"), "解析不能")).status());
    }

    @Test
    void dependencyApprovalIsBoundToOneChangeIncludingItsScope() throws Exception {
        PomDependencies before = pom("");
        PomDependencies after = pom("<scope>runtime</scope>", "2");
        List<CheckResult.Finding> change = before.changesTo("pom.xml", after);
        Approvals approvals = approvals(DependencyRules.DIRECT_DEPENDENCIES, change.getFirst());
        Assertions.assertEquals(Status.WAIVED, approvals.apply(PROJECT, CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, change)).status());
        for (PomDependencies other : List.of(pom("<scope>test</scope>", "2"), pom("<scope>runtime</scope>", "3"))) {
            CheckResult changed = CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, before.changesTo("pom.xml", other));
            Assertions.assertEquals(Status.FAIL, approvals.apply(PROJECT, changed).status());
        }
    }

    private static PomDependencies pom(String dependency) throws Exception {
        return PomDependencies.read(("<project xmlns='http://maven.apache.org/POM/4.0.0'><dependencies>"
                + dependency + "</dependencies></project>").getBytes(StandardCharsets.UTF_8));
    }

    private static PomDependencies pom(String scope, String version) throws Exception {
        return pom("<dependency><groupId>example</groupId><artifactId>lib</artifactId><version>"
                + version + "</version>" + scope + "</dependency>");
    }

    @Test
    void rejectsMalformedOrAmbiguousLedger() {
        for (String data : List.of("null", "{}", "[] []", "[{}]",
                """
                {"exceptions":[],"unrecognized":true}
                """,
                """
                {"exceptions":[],"exceptions":[]}
                """,
                """
                {"exceptions":[]} {}
                """)) {
            Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(data)));
        }
    }

    @Test
    void requiresAnApprovalDateOrOffsetTime() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        ObjectNode record = approvalRecord(finding);
        ObjectNode ledger = JSON.createObjectNode();
        ledger.putArray("exceptions").add(record);
        for (String date : List.of("2026-01-15", APPROVED_AT, "2026-01-15T00:30:01Z")) {
            record.put("approvedAt", date);
            CheckResult result = Approvals.read(bytes(ledger.toString()))
                    .apply(PROJECT, CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, List.of(finding)));
            Assertions.assertEquals(date, result.findings().getFirst().approval().approvedAt());
        }
        for (String invalid : List.of("", "2026-02-30", "2026-01-15T09:30", "yesterday")) {
            record.put("approvedAt", invalid);
            Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
        }
        record.remove("approvedAt");
        Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
    }

    @Test
    void rejectsRetiredAndUnknownIdsInBothPartsOfTheLedger() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        for (String id : List.of("checkstyle.AvoidStarImport", "unknown.rule")) {
            ObjectNode ledger = JSON.createObjectNode();
            ledger.putArray("exceptions");
            ledger.putArray("nonWaivableRules").add(id);
            Assertions.assertTrue(Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString()))).getMessage().contains(id));

            ledger.remove("nonWaivableRules");
            ledger.putArray("exceptions").add(approvalRecord(finding).put("ruleId", id).put("approvedAt", APPROVED_AT));
            Assertions.assertTrue(Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString()))).getMessage().contains(id));
        }
    }

    private static ObjectNode approvalRecord(CheckResult.Finding finding) {
        return JSON.createObjectNode().put("module", PROJECT).put("file", finding.file()).put("target", finding.target())
                .put("fingerprint", finding.fingerprint()).put("ruleId", DependencyRules.DIRECT_DEPENDENCIES.id())
                .put("disposition", "accepted").put("approvedBy", "Fixture reviewer").put("reason", "互換性試験");
    }

    @Test
    void workingTreeLedgerUsesRepositoryRelativeModuleAndIsReviewable() throws Exception {
        Files.createDirectory(directory.resolve(".git"));
        Path module = Files.createDirectories(directory.resolve(PROJECT));
        CheckResult.Finding finding = new CheckResult.Finding("pom.xml", 0, 0, "lib 1 → 2")
                .identifiedBy("lib 1 → 2", DependencyRules.DIRECT_DEPENDENCIES.fingerprint("pom.xml", "lib", "1", "2"));
        CheckResult check = CheckResult.completed(DependencyRules.DIRECT_DEPENDENCIES, List.of(finding));
        Assertions.assertEquals(Status.FAIL, Approvals.workingTree(module).approvals().apply(PROJECT, check).status());
        Path file = directory.resolve(Approvals.FILE);
        Files.createDirectories(file.getParent());
        Approvals.Entry entry = new Approvals.Entry(PROJECT, DependencyRules.DIRECT_DEPENDENCIES.id(), finding.file(), finding.target(),
                finding.fingerprint(), "false-positive", "reviewer", "2026-01-15", "確認済み");
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(List.of(), List.of(entry))));
        Approvals.Scope scope = Approvals.workingTree(module);
        Assertions.assertEquals(PROJECT, scope.module());
        Assertions.assertEquals(Status.WAIVED, scope.approvals().apply(scope.module(), check).status());
        Assertions.assertEquals(Status.FAIL, scope.approvals().apply(".", check).status());
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(List.of(), List.of(entry, entry))));
        Assertions.assertThrows(IOException.class, () -> Approvals.workingTree(module));
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
