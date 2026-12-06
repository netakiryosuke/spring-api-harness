package io.github.netakiryosuke.harness.rules.java;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;

import com.sun.source.tree.*;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;

import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 型を宣言箇所で読み取れるよう、変数、ラムダ引数、レコードパターンに明示した {@code var} を検出する。
 * 型を省略したラムダ引数と、型名として使われる旧Javaの {@code var} は許容する。
 */
final class ExplicitTypeCheck extends TreePathScanner<Void, Void> {
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u+([0-9a-fA-F]{4})");
    private final Rule rule;
    private final CompilationUnitTree unit;
    private final SourcePositions positions;
    private final String source;
    private final String file;
    private final List<CheckResult.Finding> findings;

    private ExplicitTypeCheck(Rule rule, CompilationUnitTree unit, SourcePositions positions, Path base,
                              List<CheckResult.Finding> findings) throws IOException {
        this.rule = rule;
        this.unit = unit;
        this.positions = positions;
        this.source = unit.getSourceFile().getCharContent(false).toString();
        this.file = base.relativize(Path.of(unit.getSourceFile().toUri())).toString().replace('\\', '/');
        this.findings = findings;
    }

    static void inspect(Rule rule, CompilationUnitTree unit, SourcePositions positions, Path base,
                        List<CheckResult.Finding> findings) throws IOException {
        new ExplicitTypeCheck(rule, unit, positions, base, findings).scan(unit, null);
    }

    @Override
    public Void visitVariable(VariableTree variable, Void unused) {
        // 型解決前のjavacはvarと、型を省いたラムダ引数の両方をnullで表す。
        if (variable.getType() == null) {
            TreePath path = getCurrentPath();
            int start = start(variable);
            String declaration = source.substring(start, end(variable));
            if (!(path.getParentPath().getLeaf() instanceof LambdaExpressionTree) || !singleIdentifier(declaration)) {
                String name = variable.getName().isEmpty() ? "_" : variable.getName().toString();
                String target = "var " + name;
                int line = (int) unit.getLineMap().getLineNumber(start);
                int column = Math.toIntExact(start - unit.getLineMap().getStartPosition(line) + 1);
                String message = target + " の宣言には明示型を使用してください。";
                findings.add(new CheckResult.Finding(file, line, column, message).identifiedBy(target, fingerprint(path, start)));
            }
        }
        return super.visitVariable(variable, unused);
    }

    private static boolean singleIdentifier(String spelling) {
        String decoded = UNICODE_ESCAPE.matcher(spelling).replaceAll(match ->
                Matcher.quoteReplacement(Character.toString(Integer.parseInt(match.group(1), 16))));
        return SourceVersion.isIdentifier(decoded);
    }

    private String fingerprint(TreePath path, int start) {
        // トップレベルの文を承認単位に含め、別の文の追加や行の移動で承認を失効させない。
        Tree anchor = path.getLeaf();
        List<String> owners = new ArrayList<>();
        for (TreePath cursor = path; cursor.getParentPath() != null; cursor = cursor.getParentPath()) {
            Tree leaf = cursor.getLeaf();
            TreePath parent = cursor.getParentPath();
            if (leaf instanceof ClassTree type) {
                owners.add(type.getSimpleName().toString());
            } else if (leaf instanceof MethodTree method) {
                List<String> parameters = method.getParameters().stream().map(p -> p.getType().toString()).toList();
                owners.add(method.getName() + "(" + String.join(",", parameters) + ")");
            }
            if (parent.getLeaf() instanceof BlockTree && parent.getParentPath().getLeaf() instanceof MethodTree
                    || parent.getLeaf() instanceof ClassTree && (leaf instanceof VariableTree || leaf instanceof BlockTree)) {
                anchor = leaf;
            }
        }
        int from = start(anchor);
        String statement = source.substring(from, end(anchor)).replace("\r\n", "\n");
        int offset = source.substring(from, start).replace("\r\n", "\n").length();
        return rule.fingerprint(file, owners.toString(), statement, Integer.toString(offset));
    }

    private int start(Tree tree) {
        return Math.toIntExact(positions.getStartPosition(unit, tree));
    }

    private int end(Tree tree) {
        return Math.toIntExact(positions.getEndPosition(unit, tree));
    }
}
