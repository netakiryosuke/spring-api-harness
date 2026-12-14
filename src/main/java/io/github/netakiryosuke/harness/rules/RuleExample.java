package io.github.netakiryosuke.harness.rules;

/** カタログでは検出例と準拠例を同じ言語のコードブロックとして表示する。 */
public record RuleExample(String language, String detection, String compliance) {
    public RuleExample {
        if (language == null || language.isBlank() || detection == null || detection.isBlank()
                || compliance == null || compliance.isBlank()) {
            throw new IllegalArgumentException("規約の例には言語・検出例・準拠例が必要です");
        }
    }
}
