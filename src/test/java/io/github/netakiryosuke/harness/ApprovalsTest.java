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
    private static final String PROJECT = "/checkouts/orders";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        assertNotNull(id);
        byte[] data = JSON.writeValueAsBytes(List.of(new Approvals.Entry(PROJECT, rule.id, id, "reviewer", "互換性試験済み")));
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
                () -> Reports.report(report, List.of(mixed), Map.of(), new SystemStreamLog()));
        var results = JSON.readTree(report.toFile()).at("/runs/0/results");
        assertEquals("FAIL", results.get(0).at("/properties/status").asText());
        assertEquals("accepted", results.get(1).at("/suppressions/0/status").asText());

        var waived = store.apply(PROJECT, initial);
        Reports.report(report, List.of(waived), Map.of(), new SystemStreamLog());
        assertEquals("WAIVED", JSON.readTree(report.toFile()).at("/runs/0/properties/status").asText());
        assertEquals("FAIL", Approvals.read(bytes("[]")).apply(PROJECT, initial).status());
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
                .withFingerprint(Rule.DOMAIN.fingerprint("Order.java", "edge"));
        var store = approvals(Rule.DOMAIN, hard);
        var result = store.apply(PROJECT, CheckResult.completed(Rule.DOMAIN, List.of(hard)));
        assertEquals("FAIL", result.status());
        assertNull(result.findings().getFirst().approval());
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
    void missingLedgerLeavesFailureAndAgentOwnedLedgerCannotGrantApproval() throws Exception {
        var file = directory.resolve("approvals.json");
        var finding = new CheckResult.Finding("pom.xml", 0, 0, "lib 1 → 2")
                .withFingerprint(Rule.DEPENDENCIES.fingerprint("pom.xml", "lib", "1", "2"));
        var check = CheckResult.completed(Rule.DEPENDENCIES, List.of(finding));
        assertEquals("FAIL", Approvals.load(file, directory).apply(PROJECT, check).status());
        Files.write(file, JSON.writeValueAsBytes(List.of(new Approvals.Entry(PROJECT, Rule.DEPENDENCIES.id,
                finding.fingerprint(), "reviewer", "確認済み"))));
        assertThrows(IOException.class, () -> Approvals.load(file, directory));
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
