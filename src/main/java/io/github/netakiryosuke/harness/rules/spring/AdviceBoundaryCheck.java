package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.*;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** プロキシとトランザクションの両方で、オーバーライドと同一Beanへの呼び出しを同じ条件で判断する。 */
abstract class AdviceBoundaryCheck extends SourceScanner {
    AdviceBoundaryCheck(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings) {
        super(unit, rule, findings);
    }

    final boolean annotatedOwner(Element owner, Set<String> names) {
        return annotated(unit.elements().getAllAnnotationMirrors(owner), names);
    }

    final boolean annotatedMethod(ExecutableElement method, Set<String> names) {
        return annotatedMethod(method, (TypeElement) method.getEnclosingElement(), names);
    }

    final boolean annotatedMethod(ExecutableElement method, TypeElement owner, Set<String> names) {
        return annotated(method, names) || overridesMatching(method, owner, owner,
                candidate -> annotated(candidate, names), new HashSet<>());
    }

    final boolean overridesMatching(ExecutableElement method, TypeElement owner, TypeElement type,
                                    Predicate<ExecutableElement> matches, Set<TypeElement> visited) {
        if (!visited.add(type)) {
            return false;
        }
        if (ElementFilter.methodsIn(type.getEnclosedElements()).stream()
                .anyMatch(candidate -> matches.test(candidate)
                        && (method.equals(candidate) || unit.elements().overrides(method, candidate, owner)))) {
            return true;
        }
        for (TypeMirror parent : unit.types().directSupertypes(type.asType())) {
            if (unit.types().asElement(parent) instanceof TypeElement ancestor
                    && overridesMatching(method, owner, ancestor, matches, visited)) {
                return true;
            }
        }
        return false;
    }

    static boolean eligibleBoundary(ExecutableElement method) {
        return method.getKind() == ElementKind.METHOD && !method.getModifiers().contains(Modifier.PRIVATE)
                && !method.getModifiers().contains(Modifier.STATIC);
    }

    final boolean selfCall(MethodInvocationTree node, Element owner, ExecutableElement target) {
        return sameReceiverType(owner, target) && (node.getMethodSelect() instanceof IdentifierTree
                || node.getMethodSelect() instanceof MemberSelectTree select
                && thisOrSuper(select.getExpression()));
    }

    final boolean sameReceiverType(Element owner, ExecutableElement target) {
        return owner != null && unit.types().isSubtype(unit.types().erasure(owner.asType()),
                unit.types().erasure(target.getEnclosingElement().asType()));
    }

    static boolean thisOrSuper(ExpressionTree expression) {
        return expression instanceof IdentifierTree receiver
                && (receiver.getName().contentEquals("this") || receiver.getName().contentEquals("super"));
    }
}
