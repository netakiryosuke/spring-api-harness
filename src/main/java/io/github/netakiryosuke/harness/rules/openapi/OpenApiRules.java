package io.github.netakiryosuke.harness.rules.openapi;

import io.github.netakiryosuke.harness.rules.Rule;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** OpenAPI文書に適用するSpectralの標準規約。 */
public enum OpenApiRules {
    /** APIの操作を名前で参照できるよう、OpenAPI 3.0・3.1の各HTTP操作にoperationIdを付ける。 */
    OPERATION_ID("operation-operationId", "各API操作にoperationIdを付ける", "該当する操作にoperationIdを追加してください。"),
    /** クライアント生成等で操作名が衝突しないよう、同じ文書内で一意にする。 */
    UNIQUE_OPERATION_ID("operation-operationId-unique", "operationIdを文書内で一意にする",
            "各操作に重複しないIDを付けてください。"),
    /** 操作名を利用側の命名方針に統一するため、指定された正規表現と照合する。 */
    OPERATION_ID_PATTERN("operation-id-pattern", "operationIdを指定された命名形式にする",
            "operationIdをプロジェクトの命名形式に合わせてください。");

    public static final List<Rule> RULES = Stream.of(values()).map(rule -> rule.definition).toList();

    private final String code;
    private final Rule definition;

    OpenApiRules(String code, String description, String guidance) {
        this.code = code;
        this.definition = new Rule("openapi", "spectral." + code, "Spectral", 1, description, guidance);
    }

    public static String engineCodes(List<Rule> enabled) {
        return Stream.of(values()).filter(rule -> enabled.contains(rule.definition)).map(rule -> rule.code)
                .collect(Collectors.joining(","));
    }

    public static Rule patternRule() {
        return OPERATION_ID_PATTERN.definition;
    }
}
