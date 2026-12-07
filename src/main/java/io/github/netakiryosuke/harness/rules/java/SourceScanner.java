package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 型つきの構文木を使う規約が共有する、型・注釈・診断位置の参照。 */
public abstract class SourceScanner extends TreePathScanner<Void, Void> {
    protected final JavaAnalysis.Unit unit;
    protected final Rule rule;
    private final List<CheckResult.Finding> findings;

    protected SourceScanner(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings) {
        this.unit = unit;
        this.rule = rule;
        this.findings = findings;
    }

    protected Element currentElement() {
        return unit.trees().getElement(getCurrentPath());
    }

    protected TypeMirror type(Tree node) {
        return unit.trees().getTypeMirror(new TreePath(getCurrentPath(), node));
    }

    protected boolean subtype(TypeMirror actual, String qualifiedName) {
        TypeElement target = unit.elements().getTypeElement(qualifiedName);
        return actual != null && target != null
                && unit.types().isSubtype(unit.types().erasure(actual), unit.types().erasure(target.asType()));
    }

    protected Element enclosing(Tree.Kind kind) {
        for (TreePath path = getCurrentPath(); path != null; path = path.getParentPath()) {
            if (path.getLeaf().getKind() == kind) {
                return unit.trees().getElement(path);
            }
        }
        return null;
    }

    protected static String name(Element element) {
        return element instanceof TypeElement type ? type.getQualifiedName().toString() : "";
    }

    public static String annotationName(AnnotationMirror annotation) {
        return name(annotation.getAnnotationType().asElement());
    }

    protected static boolean annotated(Element element, Set<String> names) {
        return element != null && annotated(element.getAnnotationMirrors(), names);
    }

    protected static boolean annotated(List<? extends AnnotationMirror> annotations, Set<String> names) {
        return annotated(annotations, names, new HashSet<>());
    }

    private static boolean annotated(List<? extends AnnotationMirror> annotations, Set<String> names, Set<String> seen) {
        for (AnnotationMirror annotation : annotations) {
            String name = annotationName(annotation);
            if (names.contains(name) || seen.add(name)
                    && annotated(annotation.getAnnotationType().asElement().getAnnotationMirrors(), names, seen)) {
                return true;
            }
        }
        return false;
    }

    protected void report(Tree node, String message) {
        findings.add(unit.finding(rule, node, message));
    }
}
