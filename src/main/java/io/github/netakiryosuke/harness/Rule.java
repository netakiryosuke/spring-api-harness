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
 * ハーネスが識別する現役規約。カタログ、SARIF、例外照合はここにあるIDを共有する。
 * Javadocには検査範囲と実装の参照先を置く。利用者向けの説明と修正指針はカタログの生成にも使う。
 * 規約の意味を変更するときはrevisionを上げ、廃止したIDは再利用しない。
 */
enum Rule {
    /**
     * 本番・テストのJavaソースで明示的な {@code var} 宣言を検出する。
     * ラムダ引数とレコードパターンを含む。型を省略したラムダ引数やJava 8の型名は対象外。
     * @see ExplicitTypeCheck
     */
    NO_VAR("java", "java.no-var", "javac", true, 1, "Javaの型宣言でvarを使用しない",
            "変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。"),
    /**
     * コンパイル済みの本番クラスを調べ、同じベースパッケージ内の層間の静的依存を検出する。
     * 依存元・依存先には各層のサブパッケージを含む。
     * @see DomainCheck#FORBIDDEN_TARGET_LAYERS
     */
    DOMAIN("layered", "layered.domain-dependency", "ArchUnit", false, 1,
            "同じベースパッケージ内でdomainから" + String.join("・", DomainCheck.FORBIDDEN_TARGET_LAYERS) + "への静的依存を禁止する",
            "Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。"),
    /**
     * Gitのmerge baseとheadのPOMを比較し、直接依存の追加・削除・版変更を一件ずつ照合する。
     * 推移依存のグラフは対象外。
     * @see DiffMojo
     * @see PomDependencies
     */
    DEPENDENCIES("dependencies", "maven.direct-dependency-change", "Git / Maven POM", 2, "直接依存の変更には個別承認を要する",
            "依存変更を確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。"),
    /**
     * SQLFluffのCP01を {@code capitalisation_policy = upper} で実行する。
     * 設定は同梱の {@code sql.py}。SQLファイルと、Javaから抽出したネイティブSQLに共通。
     * @see ResourceMojo
     * @see JavaSqlMojo
     */
    KEYWORDS("sql", "sqlfluff.CP01", "SQLFluff", false, 1, "SQLキーワードを大文字にする",
            "キーワードを大文字にしてください。"),
    /**
     * SQLFluffのAL06を {@code min_alias_length = 2} で実行する。
     * 設定は同梱の {@code sql.py}。表別名の長さを検査し、表名との一致や列別名は検査しない。
     * @see ResourceMojo
     * @see JavaSqlMojo
     */
    ALIASES("sql", "sqlfluff.AL06", "SQLFluff", false, 1, "明示した表別名を2文字以上にする",
            "表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。"),
    /**
     * 指定されたOpenAPI 3.0・3.1文書の各操作にoperationIdがあるか、同梱の {@code openapi.cjs} とSpectralで検査する。
     * スキーマ違反や参照解決の失敗は検証エラーとして扱う。Controllerとの照合は対象外。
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
