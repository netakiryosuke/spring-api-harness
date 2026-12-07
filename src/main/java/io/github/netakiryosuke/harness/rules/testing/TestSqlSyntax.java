package io.github.netakiryosuke.harness.rules.testing;

import io.github.netakiryosuke.harness.rules.spring.SpringAnnotations;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JdbcTestが使用する区切りとコメントに従い、各文の先頭にあるDDLを調べる。 */
record TestSqlSyntax(String separator, List<String> lineComments, String blockStart, String blockEnd) {
    static final TestSqlSyntax DEFAULT = new TestSqlSyntax(";", List.of("--"), "/*", "*/");
    private static final String EOF_SEPARATOR = "^^^ END OF SCRIPT ^^^";
    private static final Pattern DDL = Pattern.compile("(?i)(CREATE|ALTER|DROP|RENAME|COMMENT|TRUNCATE)\\b");
    private static final Pattern QUOTED = Pattern.compile(
            "(?s)'(?:''|\\\\.|[^'\\\\])*+(?:'|\\z)|\"(?:\"\"|\\\\.|[^\"\\\\])*+(?:\"|\\z)");

    private record Scan(String command, boolean separated) {}

    TestSqlSyntax with(SpringAnnotations.Resolved config) {
        List<String> comments = config.values("commentPrefixes").stream().map(String.class::cast).toList();
        if (comments.isEmpty()) {
            String legacy = value(config, "commentPrefix", "");
            comments = legacy.isEmpty() ? lineComments : List.of(legacy);
        }
        if (comments.stream().anyMatch(String::isEmpty)) {
            throw new IllegalArgumentException("@SqlConfigのコメント接頭辞は空にできません");
        }
        return new TestSqlSyntax(value(config, "separator", separator), comments,
                value(config, "blockCommentStartDelimiter", blockStart), value(config, "blockCommentEndDelimiter", blockEnd));
    }

    String ddlCommand(String sql) {
        Scan result = scan(sql, separator);
        if (result.command() == null && !result.separated() && !separator.equals(EOF_SEPARATOR) && !separator.equals("\n")) {
            return scan(sql, "\n").command();
        }
        return result.command();
    }

    private Scan scan(String sql, String delimiter) {
        Matcher quoted = QUOTED.matcher(sql);
        Matcher ddl = DDL.matcher(sql);
        boolean atStart = true;
        boolean separated = false;
        int index = 0;
        while (index < sql.length()) {
            char current = sql.charAt(index);
            if (current == '\\' && index + 1 < sql.length()) {
                index += 2;
                atStart = false;
            } else if ((current == '\'' || current == '"') && quoted.region(index, sql.length()).lookingAt()) {
                index = quoted.end();
                atStart = false;
            } else if (sql.startsWith(delimiter, index)) {
                index += delimiter.length();
                atStart = true;
                separated = true;
            } else if (startsLineComment(sql, index)) {
                index++;
                while (index < sql.length() && sql.charAt(index) != '\n' && sql.charAt(index) != '\r') {
                    index++;
                }
            } else if (sql.startsWith(blockStart, index)) {
                int end = sql.indexOf(blockEnd, index + blockStart.length());
                if (end < 0) {
                    throw new IllegalArgumentException("@SqlのSQLに閉じていないブロックコメントがあります");
                }
                index = end + blockEnd.length();
            } else {
                if (!Character.isWhitespace(current)) {
                    if (atStart && ddl.region(index, sql.length()).lookingAt()) {
                        return new Scan(ddl.group(), separated);
                    }
                    atStart = false;
                }
                index++;
            }
        }
        return new Scan(null, separated);
    }

    private boolean startsLineComment(String sql, int index) {
        for (String prefix : lineComments) {
            if (sql.startsWith(prefix, index)) {
                return true;
            }
        }
        return false;
    }

    private static String value(SpringAnnotations.Resolved config, String attribute, String fallback) {
        return config.values(attribute).stream().map(String.class::cast).filter(text -> !text.isEmpty())
                .findFirst().orElse(fallback);
    }
}
