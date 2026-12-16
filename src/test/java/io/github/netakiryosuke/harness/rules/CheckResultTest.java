package io.github.netakiryosuke.harness.rules;

import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class CheckResultTest {
    private static final Rule RULE = RuleCatalog.byId("java.no-var");
    private static final CheckResult.Finding FINDING = new CheckResult.Finding("Sample.java", 1, 1, "型の省略")
            .identifiedBy("var name", RULE.fingerprint("Sample.java", "var name"));
    private static final CheckResult.Approval APPROVAL =
            new CheckResult.Approval("accepted", "reviewer", "2026-01-15", "互換性を確認済み", null);

    @Test
    void rejectsInconsistentFindingsAndApprovals() {
        CheckResult.Finding approved = FINDING.withApproval(APPROVAL);
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.PASS, List.of(FINDING), ""));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.SKIPPED, List.of(FINDING), "対象外"));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.FAIL, List.of(), ""));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.FAIL, List.of(approved), ""));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.WAIVED, List.of(), ""));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(RULE, Status.WAIVED, List.of(approved, FINDING), ""));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> CheckResult.error(RULE, List.of(approved), "解析不能"));
    }

    @Test
    void rejectsApprovalForUnidentifiedFindingsAndNonWaivableRules() {
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult.Finding("Sample.java", 1, 1, "対象不明").withApproval(APPROVAL));
        Rule hardRule = RuleCatalog.byId("layered.domain-dependency");
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> new CheckResult(hardRule, Status.WAIVED, List.of(FINDING.withApproval(APPROVAL)), ""));
    }

    @Test
    void requiresAReasonWhenNoVerdictIsAvailable() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> CheckResult.error(RULE, ""));
        Assertions.assertThrows(IllegalArgumentException.class, () -> CheckResult.skipped(RULE, " "));
    }

    @Test
    void preservesPartialFindingsWhenTheAnalysisFails() {
        List<CheckResult.Finding> findings = new ArrayList<>(List.of(FINDING));
        CheckResult result = CheckResult.error(RULE, findings, "解析不能");
        findings.clear();
        Assertions.assertEquals(List.of(FINDING), result.findings());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> result.findings().clear());
    }
}
