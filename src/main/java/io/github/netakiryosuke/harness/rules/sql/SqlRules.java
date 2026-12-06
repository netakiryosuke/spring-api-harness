package io.github.netakiryosuke.harness.rules.sql;

import io.github.netakiryosuke.harness.rules.Rule;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** SQLファイルとJava内SQLに適用するSQLFluffの標準規約。 */
public enum SqlRules {
    /** SQLの文構造を読み取りやすくするため、SELECTやFROMなどのキーワードを大文字にする。 */
    KEYWORDS("CP01", false, 1, "SQLキーワードを大文字にする", "キーワードを大文字にしてください。"),

    /** SQLでどの表を参照しているか追いやすくするため、表に別名を付ける場合は2文字以上とする。 */
    ALIASES("AL06", false, 1, "明示した表別名を2文字以上にする",
            "表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。");

    public static final List<Rule> RULES = Stream.of(values()).map(rule -> rule.definition).toList();
    private static final String ENGINE_CODES = Stream.of(values()).map(rule -> rule.code).collect(Collectors.joining(","));

    private final String code;
    private final Rule definition;

    SqlRules(String code, boolean waivable, int revision, String description, String guidance) {
        this.code = code;
        this.definition = new Rule("sql", "sqlfluff." + code, "SQLFluff", waivable, revision, description, guidance);
    }

    public static String engineCodes() {
        return ENGINE_CODES;
    }
}
