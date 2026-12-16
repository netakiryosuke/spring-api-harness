package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Approvals {
    static final String FILE = ".harness/exceptions.json";
    static final Approvals EMPTY = new Approvals(Set.of(), Map.of());
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    record Entry(String module, String ruleId, String file, String target, String fingerprint,
                 String disposition, String approvedBy, String approvedAt, String reason, String approvalRef) {
        CheckResult.Approval approval() {
            return new CheckResult.Approval(disposition, approvedBy, approvedAt, reason, approvalRef);
        }
    }
    record Ledger(List<String> nonWaivableRules, List<Entry> exceptions) {}
    record Scope(String module, Approvals approvals) {}
    private record Key(String module, String ruleId, String fingerprint) {}

    private final Set<String> denied;
    private final Map<Key, Entry> entries;

    private Approvals(Set<String> denied, Map<Key, Entry> entries) {
        this.denied = Set.copyOf(denied);
        this.entries = Map.copyOf(entries);
    }

    static Scope workingTree(Path project) throws IOException {
        Path module = project.toRealPath();
        Path root = module;
        Path standalone = null;
        for (Path current = module; current != null; current = current.getParent()) {
            if (Files.exists(current.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                root = current;
                break;
            }
            if (standalone == null && Files.exists(current.resolve(FILE), LinkOption.NOFOLLOW_LINKS)) {
                standalone = current;
                root = standalone;
            }
        }
        Path file = root.resolve(FILE);
        if (Files.isSymbolicLink(file.getParent()) || Files.isSymbolicLink(file)) {
            throw new IOException("台帳にはシンボリックリンクを使用できません: " + file);
        }
        String relative = root.relativize(module).toString().replace(File.separatorChar, '/');
        Approvals approvals = EMPTY;
        if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
            try (InputStream stream = Files.newInputStream(file)) {
                approvals = read(stream);
            }
        }
        return new Scope(relative.isEmpty() ? "." : relative, approvals);
    }

    static Approvals read(InputStream stream) throws IOException {
        Ledger ledger;
        try {
            ledger = JSON.readValue(stream, Ledger.class);
        } catch (JacksonException e) {
            throw new IOException("承認台帳のJSONが不正です: " + e.getOriginalMessage(), e);
        }
        if (ledger == null || ledger.exceptions() == null) {
            throw new IOException("台帳にはexceptions配列が必要です");
        }
        Set<String> denied = new HashSet<>();
        if (ledger.nonWaivableRules() != null) {
            for (String id : ledger.nonWaivableRules()) {
                resolveRule(id);
                if (!denied.add(id)) {
                    throw new IOException("申請不可の規約IDが重複しています: " + id);
                }
            }
        }
        Map<Key, Entry> entries = new HashMap<>();
        for (Entry e : ledger.exceptions()) {
            if (e == null || blank(e.module()) || blank(e.file()) || blank(e.target())
                    || blank(e.approvedBy()) || blank(e.reason()) || blank(e.disposition())
                    || !Set.of("accepted", "false-positive").contains(e.disposition())
                    || e.fingerprint() == null || !e.fingerprint().matches("[0-9a-f]{64}")) {
                throw new IOException("台帳の対象・指紋・区分・承認者・理由を確認してください");
            }
            Rule rule = resolveRule(e.ruleId());
            validateApprovedAt(e);
            String reference = e.approvalRef();
            if (reference != null && (reference.isBlank() || reference.chars().anyMatch(Character::isISOControl))) {
                throw new IOException("approvalRefには承認を確認できる参照先を1行で指定してください: " + rule.id());
            }
            if (!rule.waivable() || denied.contains(rule.id())) {
                throw new IOException("申請不可の規約の承認を取り消してください: " + rule.id());
            }
            if (entries.putIfAbsent(new Key(e.module(), rule.id(), e.fingerprint()), e) != null) {
                throw new IOException("重複した承認です: " + e.fingerprint());
            }
        }
        return new Approvals(denied, entries);
    }

    private static Rule resolveRule(String id) throws IOException {
        Rule active = RuleCatalog.byId(id);
        if (active != null) {
            return active;
        }
        if (RuleCatalog.isRetired(id)) {
            throw new IOException("廃止済みの規約IDを台帳から取り除いてください: " + id);
        }
        throw new IOException("未知の規約ID: " + id);
    }

    private static void validateApprovedAt(Entry entry) throws IOException {
        String value = entry.approvedAt();
        if (blank(value)) {
            throw new IOException("承認日時approvedAtが必要です: " + entry.ruleId() + " " + entry.target());
        }
        try {
            if (value.contains("T")) {
                OffsetDateTime.parse(value);
            } else {
                LocalDate.parse(value);
            }
        } catch (DateTimeParseException e) {
            throw new IOException("approvedAtに日付かオフセット付きの日時を指定してください: " + value, e);
        }
    }

    boolean waivable(Rule rule) {
        return rule.waivable() && !denied.contains(rule.id());
    }

    CheckResult apply(String module, CheckResult check) {
        if (!waivable(check.rule()) || check.status() != CheckResult.Status.FAIL) {
            return check;
        }
        Set<String> seen = new HashSet<>();
        Set<String> ambiguous = new HashSet<>();
        for (CheckResult.Finding finding : check.findings()) {
            if (!seen.add(finding.fingerprint())) {
                ambiguous.add(finding.fingerprint());
            }
        }
        List<CheckResult.Finding> findings = new ArrayList<>();
        for (CheckResult.Finding finding : check.findings()) {
            String id = finding.fingerprint();
            if (id == null || ambiguous.contains(id)) {
                findings.add(finding.identifiedBy(null, null));
            } else {
                Entry e = entries.get(new Key(module, check.rule().id(), id));
                CheckResult.Approval approval = e != null && e.file().equals(finding.file()) && e.target().equals(finding.target())
                        ? e.approval() : null;
                findings.add(finding.withApproval(approval));
            }
        }
        boolean allApproved = findings.stream().allMatch(f -> f.approval() != null);
        return new CheckResult(check.rule(), allApproved ? CheckResult.Status.WAIVED : CheckResult.Status.FAIL,
                findings, check.reason());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
