package io.github.netakiryosuke.harness;

import tools.jackson.databind.json.JsonMapper;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.logging.SystemStreamLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ApprovalsTest {
    @TempDir Path directory;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROJECT = "services/orders";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        assertNotNull(id);
        var entry = new Approvals.Entry(PROJECT, rule.id, finding.file(), finding.target(), id,
                "accepted", "reviewer", "互換性試験済み");
        byte[] data = JSON.writeValueAsBytes(new Approvals.Ledger(1, List.of(), List.of(entry)));
        return Approvals.read(new ByteArrayInputStream(data));
    }

    @Test
    void reportsOnlyTheApprovedDependencyInAMixedResult() throws Exception {
        var findings = pom("").changesTo("pom.xml", pom("<dependency><groupId>example</groupId>"
                + "<artifactId>a</artifactId><version>1</version></dependency>"
                + "<dependency><groupId>example</groupId><artifactId>b</artifactId><version>1</version></dependency>"));
        var store = approvals(Rule.DEPENDENCIES, findings.getFirst());
        var mixed = store.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, findings));
        Path report = directory.resolve("mixed.sarif");
        assertThrows(MojoFailureException.class,
                () -> Reports.report(report, List.of(mixed), Map.of(), store, new SystemStreamLog()));
        var results = JSON.readTree(report.toFile()).at("/runs/0/results");
        assertEquals("accepted", results.get(0).at("/suppressions/0/status").asString());
        assertEquals("FAIL", results.get(1).at("/properties/status").asString());
    }

    @Test
    void rejectsAmbiguousDuplicateFindings() throws Exception {
        var finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        var store = approvals(Rule.DEPENDENCIES, finding);
        var duplicated = CheckResult.completed(Rule.DEPENDENCIES, List.of(finding, finding));
        var result = store.apply(PROJECT, duplicated);
        assertEquals("FAIL", result.status());
        assertTrue(result.findings().stream().allMatch(f -> f.fingerprint() == null));
    }

    @Test
    void neverWaivesHardRuleOrExecutionErrorEvenWithMatchingRecord() throws Exception {
        for (Rule rule : List.of(Rule.DOMAIN, Rule.KEYWORDS, Rule.ALIASES)) {
            assertFalse(Approvals.EMPTY.waivable(rule));
            var diagnostic = new CheckResult.Finding("fixture", 1, 1, rule.description)
                    .identifiedBy("target", rule.fingerprint("fixture", "target"));
            assertThrows(IOException.class, () -> approvals(rule, diagnostic));
        }
        var store = Approvals.read(bytes("""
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
        var before = pom("");
        var after = pom("<scope>runtime</scope>", "2");
        var change = before.changesTo("pom.xml", after);
        var approvals = approvals(Rule.DEPENDENCIES, change.getFirst());
        assertEquals("WAIVED", approvals.apply(PROJECT, CheckResult.completed(Rule.DEPENDENCIES, change)).status());
        for (var other : List.of(pom("<scope>test</scope>", "2"), pom("<scope>runtime</scope>", "3"))) {
            var changed = CheckResult.completed(Rule.DEPENDENCIES, before.changesTo("pom.xml", other));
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
    void workingTreeLedgerUsesRepositoryRelativeModuleAndIsReviewable() throws Exception {
        Files.createDirectory(directory.resolve(".git"));
        Path module = Files.createDirectories(directory.resolve(PROJECT));
        var finding = new CheckResult.Finding("pom.xml", 0, 0, "lib 1 → 2")
                .identifiedBy("lib 1 → 2", Rule.DEPENDENCIES.fingerprint("pom.xml", "lib", "1", "2"));
        var check = CheckResult.completed(Rule.DEPENDENCIES, List.of(finding));
        assertEquals("FAIL", Approvals.workingTree(module).approvals().apply(PROJECT, check).status());
        var file = directory.resolve(Approvals.FILE);
        Files.createDirectories(file.getParent());
        var entry = new Approvals.Entry(PROJECT, Rule.DEPENDENCIES.id, finding.file(), finding.target(),
                finding.fingerprint(), "false-positive", "reviewer", "確認済み");
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(1, List.of(), List.of(entry))));
        var scope = Approvals.workingTree(module);
        assertEquals(PROJECT, scope.module());
        assertEquals("WAIVED", scope.approvals().apply(scope.module(), check).status());
        assertEquals("FAIL", scope.approvals().apply(".", check).status());
        Files.write(file, JSON.writeValueAsBytes(new Approvals.Ledger(1, List.of(), List.of(entry, entry))));
        assertThrows(IOException.class, () -> Approvals.workingTree(module));
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
