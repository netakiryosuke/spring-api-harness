package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.BlockTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.SourcePositions;
import com.sun.source.util.TreePath;
import com.sun.source.util.Trees;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;

import javax.lang.model.element.Element;

/** ファイル内の位置が変わっても、同じ文にある別の参照を区別できるようにする。 */
public record JavaStatement(String scope, String text, int offset) {
    public static JavaStatement resolve(TreePath path, Trees trees, CharSequence source) {
        if (path == null) {
            return null;
        }
        TreePath owner = path;
        while (owner != null && !(owner.getLeaf() instanceof MethodTree || owner.getLeaf() instanceof ClassTree)) {
            owner = owner.getParentPath();
        }
        Element element = owner == null ? null : trees.getElement(owner);
        if (owner != null && element == null) {
            return null;
        }
        String scope = element == null ? Tree.Kind.COMPILATION_UNIT.name() : element.getEnclosingElement() + "#" + element;
        return containing(path, trees.getSourcePositions(), source, scope);
    }

    static JavaStatement containing(TreePath path, SourcePositions positions, CharSequence source, String scope) {
        CompilationUnitTree unit = path.getCompilationUnit();
        Tree anchor = anchor(path);
        long from = positions.getStartPosition(unit, anchor);
        long to = positions.getEndPosition(unit, anchor);
        long start = positions.getStartPosition(unit, path.getLeaf());
        if (from < 0 || from > start || start >= to || to > source.length()) {
            return null;
        }
        String text = source.subSequence((int) from, (int) to).toString().replace("\r\n", "\n");
        int offset = source.subSequence((int) from, (int) start).toString().replace("\r\n", "\n").length();
        return new JavaStatement(scope, text, offset);
    }

    private static Tree anchor(TreePath path) {
        Tree anchor = null;
        for (TreePath cursor = path; cursor.getParentPath() != null; cursor = cursor.getParentPath()) {
            Tree leaf = cursor.getLeaf();
            TreePath parent = cursor.getParentPath();
            if (parent.getLeaf() instanceof BlockTree && parent.getParentPath().getLeaf() instanceof MethodTree
                    || parent.getLeaf() instanceof ClassTree && (leaf instanceof VariableTree || leaf instanceof BlockTree)
                    || parent.getLeaf() instanceof MethodTree method
                    && (leaf instanceof VariableTree || leaf == method.getReturnType())) {
                anchor = leaf;
            } else if (anchor == null && leaf instanceof AnnotationTree) {
                // コンテナ注釈に並んだ別のクエリの変更は、この一件の承認に影響させない。
                anchor = leaf;
            }
        }
        return anchor == null ? path.getLeaf() : anchor;
    }

    public CheckResult.Finding identify(Rule rule, CheckResult.Finding finding, String kind, String subject, String detail) {
        String target = scope + " @ " + kind;
        return finding.identifiedBy(target, rule.fingerprint(finding.file(), target, text, Integer.toString(offset), subject, detail));
    }
}
