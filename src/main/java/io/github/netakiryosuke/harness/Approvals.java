package io.github.netakiryosuke.harness;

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
import java.util.TreeSet;
import java.util.function.Consumer;

final class Approvals {
    static final String FILE = ".harness/exceptions.json";
    private static final int LEGACY_VERSION = 1;
    private static final int CURRENT_VERSION = 2;
    static final Approvals EMPTY = new Approvals(Set.of(), Map.of(), Set.of());
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS).build();

    record Entry(String module, String ruleId, String file, String target, String fingerprint,
                 String disposition, String approvedBy, String approvedAt, String reason) {}
    record Ledger(int version, List<String> nonWaivableRules, List<Entry> exceptions) {}
    record Scope(String module, Approvals approvals) {}
    private record Key(String module, String ruleId, String fingerprint) {}

    private final Set<String> denied;
    private final Map<Key, Entry> entries;
    private final List<String> ignoredRetiredIds;

    private Approvals(Set<String> denied, Map<Key, Entry> entries, Set<String> ignoredRetiredIds) {
        this.denied = Set.copyOf(denied);
        this.entries = Map.copyOf(entries);
        this.ignoredRetiredIds = List.copyOf(ignoredRetiredIds);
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
        if (ledger == null || (ledger.version() != LEGACY_VERSION && ledger.version() != CURRENT_VERSION)
                || ledger.exceptions() == null) {
            throw new IOException("台帳にはversion 1または2とexceptions配列が必要です");
        }
        Set<String> retired = new TreeSet<>();
        Set<String> denied = new HashSet<>();
        if (ledger.nonWaivableRules() != null) {
            for (String id : ledger.nonWaivableRules()) {
                if (resolveRule(id, ledger.version(), retired) == null) {
                    continue;
                }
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
            Rule rule = resolveRule(e.ruleId(), ledger.version(), retired);
            if (rule == null) {
                continue;
            }
            validateApprovedAt(e, ledger.version());
            if (!rule.waivable || denied.contains(rule.id)) {
                throw new IOException("申請不可の規約の承認を取り消してください: " + rule.id);
            }
            if (entries.putIfAbsent(new Key(e.module(), rule.id, e.fingerprint()), e) != null) {
                throw new IOException("重複した承認です: " + e.fingerprint());
            }
        }
        return new Approvals(denied, entries, retired);
    }

    private static Rule resolveRule(String id, int version, Set<String> retired) throws IOException {
        Rule active = Rule.byId(id);
        if (active != null) {
            return active;
        }
        if (!Rule.isRetired(id)) {
            throw new IOException("未知の規約ID: " + id);
        }
        if (version == LEGACY_VERSION) {
            retired.add(id);
            return null;
        }
        throw new IOException("廃止済みの規約IDを台帳から取り除いてください: " + id);
    }

    private static void validateApprovedAt(Entry entry, int version) throws IOException {
        String value = entry.approvedAt();
        if (value == null && version == LEGACY_VERSION) {
            return;
        }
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
        return rule.waivable && !denied.contains(rule.id);
    }

    void warnAboutRetiredRules(Consumer<String> warn) {
        if (!ignoredRetiredIds.isEmpty()) {
            warn.accept("旧台帳の廃止済み規約は無効です。台帳から取り除いてください: " + String.join(", ", ignoredRetiredIds));
        }
    }

    CheckResult apply(String module, CheckResult check) {
        if (!waivable(check.rule()) || !"FAIL".equals(check.status())) {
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
                Entry e = entries.get(new Key(module, check.rule().id, id));
                findings.add(finding.withApproval(e != null && e.file().equals(finding.file())
                        && e.target().equals(finding.target()) ? e : null));
            }
        }
        boolean allApproved = !findings.isEmpty() && findings.stream().allMatch(f -> f.approval() != null);
        return new CheckResult(check.rule(), allApproved ? "WAIVED" : "FAIL", findings, check.reason());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
