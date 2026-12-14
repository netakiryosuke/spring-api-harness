package io.github.netakiryosuke.harness.rules;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record CheckResult(Rule rule, Status status, List<Finding> findings, String reason) {
    public enum Status { PASS, FAIL, WAIVED, ERROR, SKIPPED }

    public CheckResult {
        Objects.requireNonNull(rule);
        Objects.requireNonNull(status);
        Objects.requireNonNull(reason);
        findings = List.copyOf(findings);
        long approved = findings.stream().filter(f -> f.approval() != null).count();
        if (approved > 0 && !rule.waivable()) {
            throw new IllegalArgumentException("例外申請不可の規約に承認があります: " + rule.id());
        }
        boolean valid = switch (status) {
            case PASS -> findings.isEmpty();
            case FAIL -> approved < findings.size();
            case WAIVED -> approved > 0 && approved == findings.size();
            // 解析が途中で失敗したときは、失敗前に検出した違反も報告する。
            case ERROR -> approved == 0 && !reason.isBlank();
            case SKIPPED -> findings.isEmpty() && !reason.isBlank();
        };
        if (!valid) {
            throw new IllegalArgumentException("規約の状態と診断・承認・理由が一致しません: " + rule.id() + " " + status);
        }
    }

    /** 台帳と照合した例外のうち、診断に表示する情報。 */
    public record Approval(String disposition, String approvedBy, String approvedAt, String reason, String approvalRef) {}

    public record Finding(String file, int line, int column, String message, String target, String fingerprint, Approval approval) {
        public Finding {
            if (approval != null && (target == null || target.isBlank() || fingerprint == null || fingerprint.isBlank())) {
                throw new IllegalArgumentException("承認には対象と指紋が必要です");
            }
        }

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
        return new CheckResult(rule, ordered.isEmpty() ? Status.PASS : Status.FAIL, ordered, "");
    }

    public static CheckResult error(Rule rule, String message) {
        return error(rule, List.of(), message);
    }

    public static CheckResult error(Rule rule, List<Finding> findings, String message) {
        return new CheckResult(rule, Status.ERROR, findings, message);
    }

    public static CheckResult skipped(Rule rule, String message) {
        return new CheckResult(rule, Status.SKIPPED, List.of(), message);
    }
}
