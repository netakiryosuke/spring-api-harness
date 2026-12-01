package io.github.netakiryosuke.harness;

import java.util.Comparator;
import java.util.List;

record CheckResult(Rule rule, String status, List<Finding> findings, String reason) {
    record Finding(String file, int line, int column, String message, String target, String fingerprint, Approvals.Entry approval) {
        Finding(String file, int line, int column, String message) {
            this(file, line, column, message, null, null, null);
        }

        Finding identifiedBy(String subject, String id) {
            return new Finding(file, line, column, message, subject, id, null);
        }

        Finding withApproval(Approvals.Entry entry) {
            return new Finding(file, line, column, message, target, fingerprint, entry);
        }
    }

    static CheckResult completed(Rule rule, List<Finding> findings) {
        List<Finding> ordered = findings.stream().sorted(Comparator.comparing(Finding::file)
                .thenComparingInt(Finding::line).thenComparingInt(Finding::column)
                .thenComparing(Finding::message)).toList();
        return new CheckResult(rule, ordered.isEmpty() ? "PASS" : "FAIL", ordered, "");
    }

    static CheckResult error(Rule rule, String message) {
        return new CheckResult(rule, "ERROR", List.of(), message);
    }

    static CheckResult skipped(Rule rule, String message) {
        return new CheckResult(rule, "SKIPPED", List.of(), message);
    }
}
