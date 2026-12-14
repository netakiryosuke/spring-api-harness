package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import io.github.netakiryosuke.harness.rules.java.JavaRules;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class ExplicitTypeCheckTest {
    @TempDir Path directory;

    private CheckResult check(String source, String release) throws IOException {
        Path file = Files.writeString(directory.resolve("Sample.java"), source);
        return JavaRules.evaluate(directory, new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                List.of(new StaticRuleSet.SourceSet(List.of(file), List.of("--release", release)))), JavaRules.SET.rules()).getFirst();
    }

    @Test
    void detectsExplicitVarSyntaxOnly() throws IOException {
        CheckResult result = check("""
                import java.util.function.Function;
                record Pair(String a, String b) {}
                class Sample {
                    void read(Object obj) throws Exception {
                        int var = 1;
                        String text = "var item"; // var comment
                        final var local = text;
                        for (var item : new String[]{text}) {}
                        for (var index = 0; index < var; index++) {}
                        try (var reader = new java.io.StringReader(text)) {}
                        Function<String, String> explicit = (@Deprecated final var arg) -> arg;
                        Function<String, String> inferred = (var) -> var;
                        Function<String, String> typed = (String arg) -> arg;
                        if (obj instanceof Pair(var first, var _)) {}
                    }
                }
                """, "25");
        Assertions.assertEquals(Status.FAIL, result.status());
        Assertions.assertEquals(List.of("var local", "var item", "var index", "var reader", "var arg", "var first", "var _"),
                result.findings().stream().map(CheckResult.Finding::target).toList());
        Assertions.assertEquals(List.of(7, 8, 9, 10, 11, 14, 14), result.findings().stream().map(CheckResult.Finding::line).toList());
        Assertions.assertTrue(result.findings().stream().allMatch(f -> f.file().equals("Sample.java") && f.column() > 0));
    }

    @Test
    void respectsLegacyTypeNamesAndUnicodeIdentifiers() throws IOException {
        Assertions.assertEquals(Status.PASS, check("class var {} class Sample { void f() { var value = new var(); } }", "8").status());
        CheckResult result = check("""
                import java.util.function.Function;
                class Sample {
                    Function<String,String> implicit = (\\u0076ar) -> var;
                    Function<String,String> explicit = (v\\u0061r\\u0020x) -> x;
                }
                """, "25");
        Assertions.assertEquals(List.of("var x"), result.findings().stream().map(CheckResult.Finding::target).toList());
        Assertions.assertEquals(Status.ERROR, check("class Sample { void f() { var x = ; } }", "25").status());
    }

    @Test
    void appliesAnApprovalOnlyToTheReviewedDeclaration() throws IOException {
        String source = "class Sample { void run() { var a = 1; } }";
        CheckResult original = check(source, "25");
        CheckResult.Finding first = original.findings().getFirst();
        Approvals.Entry entry = new Approvals.Entry(".", RuleCatalog.byId("java.no-var").id(), first.file(), first.target(), first.fingerprint(),
                "accepted", "Fixture reviewer", "2026-01-15", "Test fixture", null);
        byte[] ledger = JsonMapper.builder().build().writeValueAsBytes(new Approvals.Ledger(List.of(), List.of(entry)));
        Approvals approvals = Approvals.read(new ByteArrayInputStream(ledger));
        Assertions.assertEquals(Status.WAIVED, approvals.apply(".", check("\r\n" + source, "25")).status());
        CheckResult mixed = approvals.apply(".", check(source.replace("var a", "var b = 2; var a"), "25"));
        Assertions.assertEquals(Status.FAIL, mixed.status());
        Assertions.assertEquals(List.of("var a"), mixed.findings().stream().filter(f -> f.approval() != null)
                .map(CheckResult.Finding::target).toList());
        Assertions.assertEquals(Status.FAIL, approvals.apply(".", check(source.replace("= 1", "= 3"), "25")).status());
        Assertions.assertEquals(Status.FAIL, approvals.apply(".", check(source.replace("run()", "other()"), "25")).status());
    }
}
