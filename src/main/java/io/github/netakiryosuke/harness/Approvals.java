package io.github.netakiryosuke.harness;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Approvals {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final LinkOption NO_LINKS = LinkOption.NOFOLLOW_LINKS;

    record Entry(String project, String ruleId, String fingerprint, String approvedBy, String reason) {}
    private record Key(String project, String ruleId, String fingerprint) {}

    private final Map<Key, Entry> entries;

    private Approvals(Map<Key, Entry> entries) {
        this.entries = Map.copyOf(entries);
    }

    static Approvals load() throws IOException {
        // POMやエージェントが渡した環境変数から承認元を差し替えられないようにする。
        Path config = File.separatorChar == '\\' ? Path.of("C:/Program Files") : Path.of("/etc");
        try {
            config = config.toRealPath();
        } catch (NoSuchFileException e) {
            return new Approvals(Map.of());
        }
        return load(config.resolve("spring-api-harness/approvals.json"), config);
    }

    static Approvals load(Path file, Path systemDirectory) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(file, BasicFileAttributes.class, NO_LINKS);
        } catch (NoSuchFileException e) {
            return new Approvals(Map.of());
        }
        if (!attributes.isRegularFile() || !file.equals(file.toRealPath())) {
            throw new IOException("承認台帳には固定パスの通常ファイルが必要です: " + file);
        }
        String account = ProcessHandle.current().info().user()
                .orElseThrow(() -> new IOException("検証を実行するOSアカウントを確認できません"));
        var runner = file.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(account);
        for (Path path = file; path != null; path = path.getParent()) {
            // 読取専用に設定した所有者も権限を戻せるため、所有者と実効書込権の両方を調べる。
            if (Files.isWritable(path) || Files.getOwner(path, NO_LINKS).equals(runner)) {
                throw new IOException("実行者が変更できる承認台帳または親ディレクトリです: " + path);
            }
            if (path.equals(systemDirectory)) {
                break;
            }
        }
        try (var stream = Files.newInputStream(file, NO_LINKS)) {
            return read(stream);
        }
    }

    static Approvals read(InputStream stream) throws IOException {
        Entry[] records = JSON.readValue(stream, Entry[].class);
        if (records == null) {
            throw new IOException("承認台帳には配列が必要です");
        }
        var entries = new HashMap<Key, Entry>();
        for (Entry e : records) {
            if (e == null || blank(e.project()) || blank(e.ruleId()) || blank(e.approvedBy()) || blank(e.reason())
                    || e.fingerprint() == null || !e.fingerprint().matches("[0-9a-f]{64}")) {
                throw new IOException("承認の対象・承認者・理由を確認してください");
            }
            var key = new Key(e.project(), e.ruleId(), e.fingerprint());
            if (entries.putIfAbsent(key, e) != null) {
                throw new IOException("重複した承認です: " + e.fingerprint());
            }
        }
        return new Approvals(entries);
    }

    CheckResult apply(String project, CheckResult check) {
        if (!check.rule().waivable || !"FAIL".equals(check.status())) {
            return check;
        }
        Set<String> seen = new HashSet<>();
        Set<String> ambiguous = new HashSet<>();
        for (var finding : check.findings()) {
            if (!seen.add(finding.fingerprint())) {
                ambiguous.add(finding.fingerprint());
            }
        }
        List<CheckResult.Finding> findings = new ArrayList<>();
        for (var finding : check.findings()) {
            String id = finding.fingerprint();
            if (id == null || ambiguous.contains(id)) {
                findings.add(finding.withFingerprint(null));
            } else {
                findings.add(finding.withApproval(entries.get(new Key(project, check.rule().id, id))));
            }
        }
        boolean allApproved = !findings.isEmpty() && findings.stream().allMatch(f -> f.approval() != null);
        return new CheckResult(check.rule(), allApproved ? "WAIVED" : "FAIL", findings, check.reason());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
