package io.github.netakiryosuke.harness.rules;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** カタログ、診断、例外台帳が共有する一件分の規約定義。 */
public record Rule(String set, String id, String tool, boolean waivable, int revision, String description, String guidance,
                   RuleExample example) {

    public Rule {
        if (example == null) {
            throw new IllegalArgumentException("規約に例が必要です: " + id);
        }
    }

    public Rule(String set, String id, String tool, int revision, String description, String guidance, RuleExample example) {
        this(set, id, tool, true, revision, description, guidance, example);
    }

    public String fingerprint(String file, String... identity) {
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
