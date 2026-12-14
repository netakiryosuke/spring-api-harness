package io.github.netakiryosuke.harness.rules.sql;

import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** SQLファイルとJava内SQLに適用するSQLFluffの標準規約。 */
public enum SqlRules {
    /** SQLの文構造を読み取りやすくするため、SELECTやFROMなどのキーワードを大文字にする。 */
    KEYWORDS("CP01", false, 1, "SQLキーワードを大文字にする", "キーワードを大文字にしてください。",
            "select id from orders;", "SELECT id FROM orders;"),

    /** SQLでどの表を参照しているか追いやすくするため、表に別名を付ける場合は2文字以上とする。 */
    ALIASES("AL06", false, 1, "明示した表別名を2文字以上にする",
            "表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。",
            "SELECT o.id FROM orders AS o;", "SELECT orders.id FROM orders;"),
    /** 表名と別名の境界を明示するため、別名にはASを付ける。 */
    EXPLICIT_ALIAS("AL01", true, 1, "表別名にASを付ける", "FROM orders AS ord のように記述してください。",
            "-- PostgreSQL\nSELECT ord.id FROM orders ord;", "SELECT ord.id FROM orders AS ord;"),
    /** 複数の表があるとき、各列の出所が分かるように修飾する。 */
    QUALIFIED_COLUMN("RF02", true, 1, "複数表を参照するクエリの列を修飾する", "表名または表別名を列名の前に記述してください。",
            "SELECT id FROM orders\nINNER JOIN customers ON orders.customer_id = customers.id;",
            "SELECT orders.id FROM orders\nINNER JOIN customers ON orders.customer_id = customers.id;"),
    /** 結合の意味が明確になるよう、INNER JOINのINNERを省略しない。 */
    JOIN_TYPE("AM05", true, 1, "JOINの種類を明示する", "INNER JOINなどの結合種別を明記してください。",
            "SELECT orders.id FROM orders\nJOIN customers ON orders.customer_id = customers.id;",
            "SELECT orders.id FROM orders\nINNER JOIN customers ON orders.customer_id = customers.id;"),
    /** 意図しない直積を防ぐため、通常のJOINには結合条件を付ける。 */
    JOIN_CONDITION("AM08", true, 1, "JOINの条件を明示する", "ONまたはUSINGを使い、直積ならCROSS JOINを使ってください。",
            "SELECT orders.id FROM orders\nINNER JOIN customers;",
            "SELECT orders.id FROM orders\nINNER JOIN customers ON orders.customer_id = customers.id;"),
    /** FROM内のカンマ結合を禁止し、結合条件を追跡しやすくする。 */
    COMMA_JOIN("sql.no-comma-join", true, 1, "カンマ結合を禁止する", "明示的なJOINに置き換えてください。",
            "SELECT orders.id FROM orders, customers\nWHERE orders.customer_id = customers.id;",
            "SELECT orders.id FROM orders\nINNER JOIN customers ON orders.customer_id = customers.id;"),
    /** 結果列がテーブルやCTEの変更に引きずられないよう、投影列を列挙する。 */
    SELECT_WILDCARD("sql.no-select-wildcard", true, 1, "SELECTの投影列にワイルドカードを使わない",
            "必要な列を列挙してください。COUNT(*)は使用できます。",
            "SELECT * FROM orders;", "SELECT id, status FROM orders;");

    public static final List<Rule> RULES = Stream.of(values()).map(rule -> rule.definition).toList();

    private final String code;
    private final Rule definition;

    SqlRules(String code, boolean waivable, int revision, String description, String guidance,
             String detectionExample, String complianceExample) {
        this.code = code;
        this.definition = new Rule("sql", code.startsWith("sql.") ? code : "sqlfluff." + code,
                "SQLFluff", waivable, revision, description, guidance,
                new RuleExample("sql", detectionExample, complianceExample));
    }

    public static String engineCodes(List<Rule> enabled) {
        return Stream.of(values()).filter(rule -> enabled.contains(rule.definition)).map(rule -> rule.code)
                .collect(Collectors.joining(","));
    }

    public static boolean applicable(Rule rule, String dialect) {
        return !EXPLICIT_ALIAS.definition.equals(rule) || !"oracle".equalsIgnoreCase(dialect);
    }

    public static List<Rule> selected(List<String> ids, String dialect) {
        if (ids != null && (ids.isEmpty() || ids.stream().anyMatch(id -> RULES.stream().noneMatch(rule -> rule.id().equals(id))))) {
            throw new IllegalArgumentException("SQLのresourceRulesを確認してください: " + ids);
        }
        return RULES.stream().filter(rule -> applicable(rule, dialect) && (ids == null || ids.contains(rule.id()))).toList();
    }
}
