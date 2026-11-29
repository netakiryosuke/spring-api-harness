package io.github.netakiryosuke.harness;

import com.fasterxml.jackson.databind.ObjectMapper;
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

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PROJECT = "services/orders";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        assertNotNull(id);
        var entry = new Approvals.Entry(PROJECT, rule.id, finding.file(), finding.target(), id,
                "accepted", "reviewer", "互換性試験済み");
        byte[] data = JSON.writeValueAsBytes(new Approvals.Ledger(1, List.of(), List.of(entry)));
        return Approvals.read(new ByteArrayInputStream(data));
    }

    private CheckResult imports(Path path, String text) throws Exception {
        Files.writeString(path, text);
        return ImportCheck.evaluate(directory, List.of(path));
    }

    @Test
    void persistsOneImportAcrossRunsAndLineMovesButNotTargetChanges() throws Exception {
        Path file = directory.resolve("Api.java");
        String one = "import java.util.*;\nclass Api {}";
        var initial = imports(file, one);
        var store = approvals(Rule.IMPORTS, initial.findings().getFirst());
        assertEquals("WAIVED", store.apply(PROJECT, imports(file, "\n\n" + one)).status());
        assertEquals("FAIL", store.apply("/other", initial).status());
        assertEquals("FAIL", store.apply(PROJECT, imports(directory.resolve("Other.java"), one)).status());
        assertEquals("FAIL", store.apply(PROJECT, imports(file, one.replace("util", "io"))).status());

        var mixed = store.apply(PROJECT, imports(file, "import java.io.*;\n" + one));
        assertEquals("FAIL", mixed.status());
        assertEquals(1, mixed.findings().stream().filter(f -> f.approval() != null).count());
        Path report = directory.resolve("mixed.sarif");
        assertThrows(MojoFailureException.class,
                () -> Reports.report(report, List.of(mixed), Map.of(), store, new SystemStreamLog()));
        var results = JSON.readTree(report.toFile()).at("/runs/0/results");
        assertEquals("FAIL", results.get(0).at("/properties/status").asText());
        assertEquals("accepted", results.get(1).at("/suppressions/0/status").asText());

        var waived = store.apply(PROJECT, initial);
        Reports.report(report, List.of(waived), Map.of(), store, new SystemStreamLog());
        assertEquals("WAIVED", JSON.readTree(report.toFile()).at("/runs/0/properties/status").asText());
        assertEquals("FAIL", Approvals.EMPTY.apply(PROJECT, initial).status());
    }

    @Test
    void distinguishesStaticImportsAndRejectsAmbiguousDuplicates() throws Exception {
        Path file = directory.resolve("Api.java");
        String declaration = "import java.util.Map.*;\n";
        var initial = imports(file, declaration + "class Api {}");
        var store = approvals(Rule.IMPORTS, initial.findings().getFirst());
        var duplicate = store.apply(PROJECT, imports(file, declaration.repeat(2) + "class Api {}"));
        assertEquals("FAIL", duplicate.status());
        assertTrue(duplicate.findings().stream().allMatch(f -> f.fingerprint() == null));
        var changed = imports(file, "import static java.util.Map.*;\nclass Api {}");
        assertEquals("FAIL", store.apply(PROJECT, changed).status());
    }

    @Test
    void neverWaivesHardRuleOrExecutionErrorEvenWithMatchingRecord() throws Exception {
        var hard = new CheckResult.Finding("Order.java", 1, 1, "依存違反")
                .identifiedBy("edge", Rule.DOMAIN.fingerprint("Order.java", "edge"));
        assertThrows(IOException.class, () -> approvals(Rule.DOMAIN, hard));
        var store = Approvals.read(bytes("""
                {"version":1,"nonWaivableRules":["checkstyle.AvoidStarImport"],"exceptions":[]}
                """));
        assertFalse(store.waivable(Rule.IMPORTS));
        assertFalse(store.waivable(Rule.DOMAIN));
        assertTrue(store.waivable(Rule.DEPENDENCIES));
        assertEquals("ERROR", store.apply(PROJECT, CheckResult.error(Rule.IMPORTS, "解析不能")).status());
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
        for (String data : List.of("null", "[] []", "[{}]", "[{\"project\":\"a\",\"project\":\"b\"}]")) {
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
