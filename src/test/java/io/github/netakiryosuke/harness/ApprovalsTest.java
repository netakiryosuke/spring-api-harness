package io.github.netakiryosuke.harness;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApprovalsTest {
    @TempDir Path directory;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROJECT = "services/orders";

    private static final String APPROVED_AT = "2026-01-15T09:30+09:00";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        assertNotNull(id);
        Approvals.Entry entry = new Approvals.Entry(PROJECT, rule.id, finding.file(), finding.target(), id,
                "accepted", "reviewer", APPROVED_AT, "互換性試験済み");
        byte[] data = JSON.writeValueAsBytes(new Approvals.Ledger(2, List.of(), List.of(entry)));
        return Approvals.read(new ByteArrayInputStream(data));
    }

    @Test
    void reportsOnlyTheApprovedDependencyInAMixedResult() throws Exception {
        List<CheckResult.Finding> findings = pom("").changesTo("pom.xml", pom("<dependency><groupId>example</groupId>"
                + "<artifactId>a</artifactId><version>1</version></dependency>"
                + "<dependency><groupId>example</groupId><artifactId>b</artifactId><version>1</version></dependency>"));
        Approvals store = approvals(Rule.DEPENDENCIES, findings.getFirst());
        CheckResult mixed = store.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, findings));
        Path report = directory.resolve("mixed.sarif");
        assertThrows(MojoFailureException.class,
                () -> Reports.report(report, List.of(mixed), Map.of(), store, new SystemStreamLog()));
        JsonNode results = JSON.readTree(report.toFile()).at("/runs/0/results");
        assertEquals("accepted", results.get(0).at("/suppressions/0/status").asString());
        assertEquals(APPROVED_AT, results.get(0).at("/suppressions/0/properties/approvedAt").asString());
        assertEquals("FAIL", results.get(1).at("/properties/status").asString());
    }

    @Test
    void rejectsAmbiguousDuplicateFindings() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        Approvals store = approvals(Rule.DEPENDENCIES, finding);
        CheckResult duplicated = CheckResult.completed(Rule.DEPENDENCIES, List.of(finding, finding));
        CheckResult result = store.apply(PROJECT, duplicated);
        assertEquals("FAIL", result.status());
        assertTrue(result.findings().stream().allMatch(f -> f.fingerprint() == null));
    }

    @Test
    void neverWaivesHardRuleOrExecutionErrorEvenWithMatchingRecord() throws Exception {
        for (Rule rule : List.of(Rule.DOMAIN, Rule.KEYWORDS, Rule.ALIASES)) {
            assertFalse(Approvals.EMPTY.waivable(rule));
            CheckResult.Finding diagnostic = new CheckResult.Finding("fixture", 1, 1, rule.description)
                    .identifiedBy("target", rule.fingerprint("fixture", "target"));
            assertThrows(IOException.class, () -> approvals(rule, diagnostic));
        }
        Approvals store = Approvals.read(bytes("""
                {"version":1,"nonWaivableRules":["spectral.operation-operationId"],"exceptions":[]}
                """));
        assertTrue(Approvals.EMPTY.waivable(Rule.OPERATION_ID));
        assertFalse(store.waivable(Rule.OPERATION_ID));
        assertFalse(store.waivable(Rule.DOMAIN));
        assertTrue(store.waivable(Rule.DEPENDENCIES));
        assertEquals("ERROR", store.apply(PROJECT, CheckResult.error(Rule.KEYWORDS, "解析不能")).status());
    }

    @Test
    void dependencyApprovalIsBoundToOneChangeIncludingItsScope() throws Exception {
        PomDependencies before = pom("");
        PomDependencies after = pom("<scope>runtime</scope>", "2");
        List<CheckResult.Finding> change = before.changesTo("pom.xml", after);
        Approvals approvals = approvals(Rule.DEPENDENCIES, change.getFirst());
        assertEquals("WAIVED", approvals.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, change)).status());
        for (PomDependencies other : List.of(pom("<scope>test</scope>", "2"), pom("<scope>runtime</scope>", "3"))) {
            CheckResult changed = CheckResult.completed(Rule.DEPENDENCIES, before.changesTo("pom.xml", other));
            assertEquals("FAIL", approvals.apply(PROJECT, changed).status());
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
        for (String data : List.of("null", "[] []", "[{}]",
                """
                {"version":1,"exceptions":[],"unrecognized":true}
                """,
                """
                {"version":1,"version":1,"exceptions":[]}
                """,
                """
                {"version":1,"exceptions":[]} {}
                """)) {
            assertThrows(IOException.class, () -> Approvals.read(bytes(data)));
        }
    }

    @Test
    void acceptsARecordedDayOrAnOffsetTimeAndRequiresItInVersionTwo() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        ObjectNode record = approvalRecord(finding);
        ObjectNode ledger = JSON.createObjectNode().put("version", 2);
        ledger.putArray("exceptions").add(record);
        for (String date : List.of("2026-01-15", APPROVED_AT, "2026-01-15T00:30:01Z")) {
            record.put("approvedAt", date);
            CheckResult result = Approvals.read(bytes(ledger.toString()))
                    .apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, List.of(finding)));
            assertEquals(date, result.findings().getFirst().approval().approvedAt());
        }
        for (String invalid : List.of("", "2026-02-30", "2026-01-15T09:30", "yesterday")) {
            record.put("approvedAt", invalid);
            assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
        }
        record.remove("approvedAt");
        assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
        ledger.put("version", 1);
        Approvals legacy = Approvals.read(bytes(ledger.toString()));
        CheckResult waived = legacy.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, List.of(finding)));
        assertEquals("WAIVED", waived.status());
        Path report = directory.resolve("legacy.sarif");
        Reports.report(report, List.of(waived), Map.of(), legacy, new SystemStreamLog());
        assertFalse(JSON.readTree(report.toFile()).at("/runs/0/results/0/suppressions/0/properties").has("approvedAt"));
    }

    @Test
    void ignoresKnownRetiredIdsWithALegacyWarningAndRejectsThemInVersionTwo() throws Exception {
        String retired = "checkstyle.AvoidStarImport";
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        ObjectNode ledger = JSON.createObjectNode().put("version", 1);
        ObjectNode record = approvalRecord(finding).put("ruleId", retired);
        ledger.putArray("exceptions").add(record);
        ledger.putArray("nonWaivableRules").add(retired);
        Approvals legacy = Approvals.read(bytes(ledger.toString()));
        List<String> warnings = new ArrayList<>();
        legacy.warnAboutRetiredRules(warnings::add);
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains(retired));
        assertEquals("FAIL", legacy.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, List.of(finding))).status());

        ledger.put("version", 2);
        record.put("approvedAt", APPROVED_AT);
        assertTrue(assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString()))).getMessage().contains(retired));
        ledger.remove("nonWaivableRules");
        assertTrue(assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString()))).getMessage().contains(retired));
        record.put("ruleId", "unknown.rule");
        for (int version : List.of(1, 2)) {
            ledger.put("version", version);
            assertTrue(assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString()))).getMessage().contains("unknown.rule"));
        }
    }

    private static ObjectNode approvalRecord(CheckResult.Finding finding) {
        return JSON.createObjectNode().put("module", PROJECT).put("file", finding.file()).put("target", finding.target())
                .put("fingerprint", finding.fingerprint()).put("ruleId", Rule.DEPENDENCIES.id)
                .put("disposition", "accepted").put("approvedBy", "Fixture reviewer").put("reason", "互換性試験");
    }

    @Test
    void workingTreeLedgerUsesRepositoryRelativeModuleAndIsReviewable() throws Exception {
        Files.createDirectory(directory.resolve(".git"));
        Path module = Files.createDirectories(directory.resolve(PROJECT));
        CheckResult.Finding finding = new CheckResult.Finding("pom.xml", 0, 0, "lib 1 → 2")
                .identifiedBy("lib 1 → 2", Rule.DEPENDENCIES.fingerprint("pom.xml", "lib", "1", "2"));
        CheckResult check = CheckResult.completed(Rule.DEPENDENCIES, List.of(finding));
        assertEquals("FAIL", Approvals.workingTree(module).approvals().apply(PROJECT, check).status());
        Path file = directory.resolve(Approvals.FILE);
        Files.createDirectories(file.getParent());
        Approvals.Entry entry = new Approvals.Entry(PROJECT, Rule.DEPENDENCIES.id, finding.file(), finding.target(),
                finding.fingerprint(), "false-positive", "reviewer", "2026-01-15", "確認済み");
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(2, List.of(), List.of(entry))));
        Approvals.Scope scope = Approvals.workingTree(module);
        assertEquals(PROJECT, scope.module());
        assertEquals("WAIVED", scope.approvals().apply(scope.module(), check).status());
        assertEquals("FAIL", scope.approvals().apply(".", check).status());
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(2, List.of(), List.of(entry, entry))));
        assertThrows(IOException.class, () -> Approvals.workingTree(module));
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
