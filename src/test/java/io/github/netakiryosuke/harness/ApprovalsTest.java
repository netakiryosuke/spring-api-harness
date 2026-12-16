package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;
import io.github.netakiryosuke.harness.rules.dependencies.PomDependencies;
import io.github.netakiryosuke.harness.rules.java.JavaQualityRules;
import io.github.netakiryosuke.harness.rules.java.JavaRules;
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
import java.util.Set;

class ApprovalsTest {
    @TempDir Path directory;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PROJECT = "services/orders";

    private static final String APPROVED_AT = "2026-01-15T09:30+09:00";

    private Approvals approvals(Rule rule, CheckResult.Finding finding) throws Exception {
        String id = finding.fingerprint();
        Assertions.assertNotNull(id);
        Approvals.Entry entry = new Approvals.Entry(PROJECT, rule.id(), finding.file(), finding.target(), id,
                "accepted", "reviewer", APPROVED_AT, "互換性試験済み", null);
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
        Assertions.assertFalse(results.get(0).at("/suppressions/0/properties").has("approvalRef"));
        Assertions.assertEquals("FAIL", results.get(1).at("/properties/status").asString());
    }

    @Test
    void recordsAnOptionalReviewReferenceOnlyForTheMatchingApproval() throws Exception {
        CheckResult.Finding finding = pom("").changesTo("pom.xml", pom("", "2")).getFirst();
        String reference = "https://example.org/orders/pull/42#discussion_r123";
        ObjectNode record = approvalRecord(finding).put("approvedAt", APPROVED_AT).put("approvalRef", reference);
        ObjectNode ledger = JSON.createObjectNode();
        ledger.putArray("exceptions").add(record);
        Approvals store = Approvals.read(bytes(ledger.toString()));
        Rule rule = DependencyRules.DIRECT_DEPENDENCIES;
        CheckResult original = CheckResult.completed(rule, List.of(finding));
        Path report = directory.resolve("approved.sarif");
        Reports.finish(report, List.of(original), Map.of(), () -> new Approvals.Scope(PROJECT, store), new SystemStreamLog());
        JsonNode result = JSON.readTree(report.toFile()).at("/runs/0/results/0");
        Assertions.assertEquals(reference, result.at("/suppressions/0/properties/approvalRef").asString());
        Assertions.assertEquals(finding.fingerprint(), result.at("/partialFingerprints/harnessFinding~1v1").asString());
        Assertions.assertEquals(Status.FAIL, store.apply(".", original).status());
        CheckResult changed = CheckResult.completed(rule, pom("").changesTo("pom.xml", pom("", "3")));
        Assertions.assertEquals(Status.FAIL, store.apply(PROJECT, changed).status());
        for (String invalid : List.of("", "  ", "review\n123")) {
            record.put("approvalRef", invalid);
            Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
        }
        record.put("approvalRef", reference).remove("approvedBy");
        Assertions.assertThrows(IOException.class, () -> Approvals.read(bytes(ledger.toString())));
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
    void followsTheReviewedJavaStatementWhenItsLocationChanges() throws Exception {
        String declaration = "java.util.List<String> items = null;";
        String original = "class Client { void run() { " + declaration + " } }";
        CheckResult first = qualifiedTypes(original);
        Approvals store = approvals(first.rule(), first.findings().getFirst());
        CheckResult moved = qualifiedTypes(original.replace(declaration, "int unrelated = 1;\r\n  " + declaration));
        CheckResult approved = store.apply(PROJECT, moved);
        Assertions.assertEquals(Status.WAIVED, approved.status(), approved.toString());
        Assertions.assertEquals(2, approved.findings().getFirst().line());
        Assertions.assertEquals(3, approved.findings().getFirst().column());
        for (String changed : List.of(original.replace("items", "other"), original.replace("run", "save"),
                original.replace("String", "Integer"), original.replace("Client", "Another"))) {
            Assertions.assertEquals(Status.FAIL, store.apply(PROJECT, qualifiedTypes(changed)).status(), changed);
        }
    }

    @Test
    void refusesIdenticalJavaStatementsButDistinguishesUsesInsideOneStatement() throws Exception {
        String call = "java.util.List.of();";
        String original = "class Client { void run() { " + call + " } }";
        CheckResult first = qualifiedTypes(original);
        Approvals store = approvals(first.rule(), first.findings().getFirst());
        CheckResult duplicate = store.apply(PROJECT, qualifiedTypes(original.replace(call, call + call)));
        Assertions.assertEquals(Status.FAIL, duplicate.status());
        Assertions.assertEquals(2, duplicate.findings().size());
        Assertions.assertTrue(duplicate.findings().stream().allMatch(f -> f.fingerprint() == null && f.approval() == null));

        String pair = "class Client { Object[] values = {\n  java.util.List.of(), java.util.List.of() }; }";
        CheckResult result = qualifiedTypes(pair);
        Approvals second = approvals(result.rule(), result.findings().getLast());
        CheckResult mixed = second.apply(PROJECT, qualifiedTypes(pair.replace("\n", "\r\n")));
        Assertions.assertEquals(Status.FAIL, mixed.status());
        Assertions.assertEquals(2, mixed.findings().size());
        Assertions.assertNull(mixed.findings().getFirst().approval());
        Assertions.assertNotNull(mixed.findings().getLast().approval());
    }

    @Test
    void distinguishesRepeatedReferencesWithinAMethodReturnType() throws Exception {
        String source = "interface Client { java.util.List<java.util.List<String>> find(); }";
        CheckResult first = qualifiedTypes(source);
        Assertions.assertEquals(2, first.findings().size());
        Approvals store = approvals(first.rule(), first.findings().getLast());
        CheckResult moved = store.apply(PROJECT, qualifiedTypes("\r\n" + source));
        Assertions.assertNull(moved.findings().getFirst().approval());
        Assertions.assertNotNull(moved.findings().getLast().approval());

        CheckResult changed = store.apply(PROJECT, qualifiedTypes(source.replace("String", "Integer")));
        Assertions.assertEquals(2, changed.findings().size());
        Assertions.assertTrue(changed.findings().stream().allMatch(finding -> finding.approval() == null));
    }

    @Test
    void cannotApproveOneOfTwoIdenticalStaticImportsByOrder() throws Exception {
        String member = "import static java.lang.Math.PI;\n";
        CheckResult first = javaCheck(member + "class Client {}", JavaRules.SET, "java.no-static-import");
        Approvals store = approvals(first.rule(), first.findings().getFirst());
        CheckResult duplicate = javaCheck(member + member + "class Client {}", JavaRules.SET, first.rule().id());
        CheckResult result = store.apply(PROJECT, duplicate);
        Assertions.assertEquals(2, result.findings().size());
        Assertions.assertTrue(result.findings().stream().allMatch(f -> f.fingerprint() == null && f.approval() == null));
    }

    private CheckResult qualifiedTypes(String text) throws IOException {
        return javaCheck(text, JavaQualityRules.SET, "java.unnecessary-qualified-type");
    }

    private CheckResult javaCheck(String text, StaticRuleSet set, String id) throws IOException {
        List<Path> sources = List.of(Files.writeString(directory.resolve("Client.java"), text));
        StaticRuleSet.Inputs input = new StaticRuleSet.Inputs(directory, directory.resolve("classes"), List.of(directory),
                sources, null, () -> new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                List.of(new StaticRuleSet.SourceSet(sources, List.of("--release", "21")))));
        return set.evaluate(input, Set.of()).stream().filter(check -> check.rule().id().equals(id)).findFirst().orElseThrow();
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
                finding.fingerprint(), "false-positive", "reviewer", "2026-01-15", "確認済み", null);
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
