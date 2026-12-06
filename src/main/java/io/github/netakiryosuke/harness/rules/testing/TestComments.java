package io.github.netakiryosuke.harness.rules.testing;

import com.sun.source.tree.BlockTree;
import com.sun.source.tree.StatementTree;
import com.sun.source.util.SourcePositions;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 構造コメントは、テスト本体の直下にある文の間だけで数える。 */
final class TestComments {
    private static final String GIVEN = "Given";
    private static final String WHEN = "When";
    private static final String THEN = "Then";
    private static final String WHEN_AND_THEN = "When・Then";
    private static final Set<String> MARKERS = Set.of(GIVEN, WHEN, THEN, WHEN_AND_THEN);

    static boolean inOrder(JavaAnalysis.Unit unit, BlockTree body) {
        SourcePositions positions = unit.trees().getSourcePositions();
        int cursor = position(unit, positions.getStartPosition(unit.tree(), body));
        List<String> markers = new ArrayList<>();
        for (StatementTree statement : body.getStatements()) {
            int start = position(unit, positions.getStartPosition(unit.tree(), statement));
            if (start > cursor) {
                collect(unit.source(), cursor, start, markers);
            }
            // A single multi-variable declaration can be represented by overlapping statement ranges.
            cursor = Math.max(cursor, position(unit, positions.getEndPosition(unit.tree(), statement)));
        }
        int end = position(unit, positions.getEndPosition(unit.tree(), body));
        if (end > cursor) {
            collect(unit.source(), cursor, end, markers);
        }
        return markers.equals(List.of(GIVEN, WHEN, THEN)) || markers.equals(List.of(GIVEN, WHEN_AND_THEN));
    }

    private static int position(JavaAnalysis.Unit unit, long position) {
        if (position < 0 || position > unit.source().length()) {
            throw new IllegalStateException("JUnitテストのソース範囲を取得できません");
        }
        return (int) position;
    }

    private static void collect(String source, int from, int to, List<String> markers) {
        int lineStart = Math.max(source.lastIndexOf('\r', from - 1), source.lastIndexOf('\n', from - 1)) + 1;
        boolean lineEmpty = source.substring(lineStart, from).isBlank();
        String gap = translateUnicode(source.substring(from, to));
        for (int i = 0; i < gap.length(); i++) {
            if (gap.startsWith("/*", i)) {
                int end = gap.indexOf("*/", i + 2);
                if (end < 0) {
                    return;
                }
                lineEmpty = false;
                i = end + 1;
            } else if (gap.startsWith("//", i)) {
                int end = i + 2;
                while (end < gap.length() && !lineBreak(gap.charAt(end))) {
                    end++;
                }
                String comment = gap.substring(i + 2, end).strip();
                if (lineEmpty && MARKERS.contains(comment)) {
                    markers.add(comment);
                }
                i = end - 1;
            } else if (lineBreak(gap.charAt(i))) {
                lineEmpty = true;
            } else if (!Character.isWhitespace(gap.charAt(i))) {
                lineEmpty = false;
            }
        }
    }

    private static boolean lineBreak(char character) {
        return character == '\n' || character == '\r';
    }

    private static String translateUnicode(String text) {
        if (!text.contains("\\u")) {
            return text;
        }
        // Unicode escapes can introduce a comment delimiter or line terminator before javac lexes the input.
        StringBuilder translated = new StringBuilder(text.length());
        boolean escaped = false;
        int backslashes = 0;
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            boolean eligible = character == '\\' && (escaped || backslashes % 2 == 0);
            escaped = false;
            if (eligible && index + 1 < text.length() && text.charAt(index + 1) == 'u') {
                int digits = index + 2;
                while (digits < text.length() && text.charAt(digits) == 'u') {
                    digits++;
                }
                if (digits + 4 <= text.length()) {
                    character = (char) Integer.parseInt(text.substring(digits, digits + 4), 16);
                    index = digits + 3;
                    escaped = true;
                }
            }
            translated.append(character);
            backslashes = character == '\\' ? backslashes + 1 : 0;
        }
        return translated.toString();
    }

    private TestComments() {}
}
