package io.github.netakiryosuke.harness;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

/**
 * ハーネスが検査する規約。カタログ、SARIF、例外台帳は同じ規約IDを使う。
 */
enum Rule {
    /**
     * 宣言箇所で型を読み取れるよう、Javaの型推論に使う {@code var} を原則禁止する。
     * 本番・テストのソースで、変数宣言、ラムダの仮引数、レコードパターンに書かれた {@code var} を検出する。
     * @see ExplicitTypeCheck
     */
    NO_VAR("java", "java.no-var", "javac", true, 1, "Javaの型宣言でvarを使用しない",
            "変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。"),
    /**
     * ドメインモデルを外側の層の実装から独立させるため、{@code domain} の本番クラスから、
     * 同じベースパッケージの {@code application}・{@code infrastructure}・{@code presentation} への静的依存を禁止する。
     * 各層にはそのサブパッケージも含む。
     * @see DomainCheck#FORBIDDEN_TARGET_LAYERS
     */
    DOMAIN("layered", "layered.domain-dependency", "ArchUnit", false, 1,
            "同じベースパッケージ内でdomainから" + String.join("・", DomainCheck.FORBIDDEN_TARGET_LAYERS) + "への静的依存を禁止する",
            "Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。"),
    /**
     * 利用するライブラリの変更を人間がレビューできるよう、Mavenの直接依存の追加・削除・バージョン変更には個別の承認を求める。
     * Gitのmerge baseとheadのPOMを比較し、一致する承認がない変更を報告する。
     * @see DiffMojo
     * @see PomDependencies
     */
    DEPENDENCIES("dependencies", "maven.direct-dependency-change", "Git / Maven POM", 2, "直接依存の変更には個別承認を要する",
            "依存変更を確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。"),
    /**
     * SQLの文構造を読み取りやすくするため、{@code SELECT} や {@code FROM} などのキーワードは大文字で書く。
     * 指定したSQL方言でキーワードに小文字が含まれていれば違反とする。
     * @see ResourceMojo
     * @see JavaSqlMojo
     */
    KEYWORDS("sql", "sqlfluff.CP01", "SQLFluff", false, 1, "SQLキーワードを大文字にする",
            "キーワードを大文字にしてください。"),
    /**
     * SQLでどの表を参照しているか追いやすくするため、表に別名を付ける場合は2文字以上とする。
     * たとえば {@code FROM orders AS o} は1文字の表別名を使うため違反となる。
     * @see ResourceMojo
     * @see JavaSqlMojo
     */
    ALIASES("sql", "sqlfluff.AL06", "SQLFluff", false, 1, "明示した表別名を2文字以上にする",
            "表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。"),
    /**
     * APIの操作を名前で参照できるよう、指定したOpenAPI 3.0・3.1文書の各HTTP操作に
     * {@code operationId} が付いていることを確認する。
     * @see ResourceMojo
     */
    OPERATION_ID("openapi", "spectral.operation-operationId", "Spectral", 1, "各API操作にoperationIdを付ける",
            "該当する操作にoperationIdを追加してください。");

    private static final Set<String> RETIRED_IDS = Set.of("checkstyle.AvoidStarImport");
    private static final Map<String, Rule> BY_ID = indexById();

    private static Map<String, Rule> indexById() {
        Map<String, Rule> active = new HashMap<>();
        for (Rule rule : values()) {
            if (isRetired(rule.id) || active.putIfAbsent(rule.id, rule) != null) {
                throw new IllegalStateException("重複または廃止済みの規約ID: " + rule.id);
            }
        }
        return Map.copyOf(active);
    }

    static boolean isRetired(String id) {
        return id != null && RETIRED_IDS.contains(id);
    }

    static Rule byId(String id) {
        return id == null ? null : BY_ID.get(id);
    }

    final String set;
    final String id;
    final String tool;
    final boolean waivable;
    final int revision;
    final String description;
    final String guidance;

    // 未レビューの規約は個別申請を許す。確定した禁止規約だけ明示して上書きする。
    Rule(String set, String id, String tool, int revision, String description, String guidance) {
        this(set, id, tool, true, revision, description, guidance);
    }

    Rule(String set, String id, String tool, boolean waivable, int revision, String description, String guidance) {
        this.set = set;
        this.id = id;
        this.tool = tool;
        this.waivable = waivable;
        this.revision = revision;
        this.description = description;
        this.guidance = guidance;
    }

    String fingerprint(String file, String... identity) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            append(digest, id);
            append(digest, Integer.toString(revision));
            append(digest, file);
            for (String part : identity) {
                append(digest, part);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void append(MessageDigest digest, String text) {
        byte[] bytes = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(text == null ? -1 : bytes.length).array());
        digest.update(bytes);
    }
}
