package io.github.netakiryosuke.harness;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

enum Rule {
    NO_VAR("java", "java.no-var", "javac", true, 1, "Javaの型宣言でvarを使用しない",
            "変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。"),
    DOMAIN("layered", "layered.domain-dependency", "ArchUnit", false, 1, "Domainから他のアプリケーション層への静的依存を禁止する",
            "Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。"),
    DEPENDENCIES("dependencies", "maven.direct-dependency-change", "Git / Maven POM", 2, "直接依存の変更には個別承認を要する",
            "依存変更を確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。"),
    KEYWORDS("sql", "sqlfluff.CP01", "SQLFluff", false, 1, "SQLキーワードを大文字にする",
            "キーワードを大文字にしてください。"),
    ALIASES("sql", "sqlfluff.AL06", "SQLFluff", false, 1, "明示した表別名を2文字以上にする",
            "表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。"),
    OPERATION_ID("openapi", "spectral.operation-operationId", "Spectral", 1, "各API操作にoperationIdを付ける",
            "該当する操作にoperationIdを追加してください。");

    static final String RETIRED_IMPORT_RULE = "checkstyle.AvoidStarImport";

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
