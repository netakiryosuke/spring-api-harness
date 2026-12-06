package io.github.netakiryosuke.harness.rules.openapi;

import io.github.netakiryosuke.harness.rules.Rule;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** OpenAPI文書に適用するSpectralの標準規約。 */
public enum OpenApiRules {
    /** APIの操作を名前で参照できるよう、OpenAPI 3.0・3.1の各HTTP操作にoperationIdを付ける。 */
    OPERATION_ID("operation-operationId", true, 1, "各API操作にoperationIdを付ける", "該当する操作にoperationIdを追加してください。");

    public static final List<Rule> RULES = Stream.of(values()).map(rule -> rule.definition).toList();
    private static final String ENGINE_CODES = Stream.of(values()).map(rule -> rule.code).collect(Collectors.joining(","));

    private final String code;
    private final Rule definition;

    OpenApiRules(String code, boolean waivable, int revision, String description, String guidance) {
        this.code = code;
        this.definition = new Rule("openapi", "spectral." + code, "Spectral", waivable, revision, description, guidance);
    }

    public static String engineCodes() {
        return ENGINE_CODES;
    }
}
