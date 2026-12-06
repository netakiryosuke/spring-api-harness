package io.github.netakiryosuke.harness.rules;

import java.util.Comparator;
import java.util.List;

public record CheckResult(Rule rule, String status, List<Finding> findings, String reason) {
    /** 台帳と照合した例外のうち、診断に表示する情報。 */
    public record Approval(String disposition, String approvedBy, String approvedAt, String reason) {}

    public record Finding(String file, int line, int column, String message, String target, String fingerprint, Approval approval) {
        public Finding(String file, int line, int column, String message) {
            this(file, line, column, message, null, null, null);
        }

        public Finding identifiedBy(String subject, String id) {
            return new Finding(file, line, column, message, subject, id, null);
        }

        public Finding withApproval(Approval entry) {
            return new Finding(file, line, column, message, target, fingerprint, entry);
        }
    }

    public static CheckResult completed(Rule rule, List<Finding> findings) {
        List<Finding> ordered = findings.stream().sorted(Comparator.comparing(Finding::file)
                .thenComparingInt(Finding::line).thenComparingInt(Finding::column)
                .thenComparing(Finding::message)).toList();
        return new CheckResult(rule, ordered.isEmpty() ? "PASS" : "FAIL", ordered, "");
    }

    public static CheckResult error(Rule rule, String message) {
        return new CheckResult(rule, "ERROR", List.of(), message);
    }

    public static CheckResult skipped(Rule rule, String message) {
        return new CheckResult(rule, "SKIPPED", List.of(), message);
    }
}
