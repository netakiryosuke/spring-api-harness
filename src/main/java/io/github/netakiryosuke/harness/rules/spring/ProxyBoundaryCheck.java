package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.util.ElementFilter;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Adviceを適用できない宣言とプロキシを経由しない呼び出しを検査する。 */
final class ProxyBoundaryCheck extends AdviceBoundaryCheck {
    private static final Set<String> PROXIED = Set.of("org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional", "javax.transaction.Transactional", "org.springframework.scheduling.annotation.Async");
    private static final String PROXYABLE = "org.springframework.context.annotation.Proxyable";

    private final SpringConfiguration.ProxyMode configuredProxyMode;

    ProxyBoundaryCheck(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings, SpringConfiguration.ProxyMode mode) {
        super(unit, SpringRules.PROXY, findings);
        configuredProxyMode = mode;
    }

    @Override
    public Void visitClass(ClassTree node, Void unused) {
        if (currentElement() instanceof TypeElement type && type.getModifiers().contains(Modifier.FINAL)
                && annotated(type, SpringRules.COMPONENT)) {
            ElementFilter.methodsIn(unit.elements().getAllMembers(type)).stream()
                    .filter(method -> !method.getEnclosingElement().equals(type)
                            && !method.getModifiers().contains(Modifier.ABSTRACT)
                            && !name(method.getEnclosingElement()).equals("java.lang.Object"))
                    .forEach(method -> checkFinalBoundary(node, method, type));
        }
        return super.visitClass(node, unused);
    }

    @Override
    public Void visitMethod(MethodTree node, Void unused) {
        if (node.getBody() != null && currentElement() instanceof ExecutableElement method) {
            if (annotated(method, PROXIED)
                    && (method.getModifiers().contains(Modifier.PRIVATE) || method.getModifiers().contains(Modifier.STATIC))) {
                report(node, "privateまたはstaticのメソッドではSpringのプロキシを経由できません");
            } else {
                checkFinalBoundary(node, method, (TypeElement) method.getEnclosingElement());
            }
        }
        return super.visitMethod(node, unused);
    }

    @Override
    public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
        if (currentElement() instanceof ExecutableElement method && eligibleBoundary(method)) {
            Element caller = enclosing(Tree.Kind.METHOD);
            if (caller != null && selfCall(node, caller.getEnclosingElement(), method)
                    && (annotatedMethod(method, PROXIED) || annotatedOwner(method.getEnclosingElement(), PROXIED))) {
                report(node, "同一Beanの自己呼び出しはSpringのプロキシを通りません");
            }
        }
        return super.visitMethodInvocation(node, unused);
    }

    private void checkFinalBoundary(Tree site, ExecutableElement method, TypeElement bean) {
        boolean finalClass = bean.getModifiers().contains(Modifier.FINAL);
        if (!eligibleBoundary(method) || !(finalClass || method.getModifiers().contains(Modifier.FINAL))) {
            return;
        }
        // 継承したメソッドの型注釈は宣言元を、プロキシ方式と公開インターフェースは実際のBeanを参照する。
        if ((annotatedMethod(method, bean, PROXIED) || annotatedOwner(method.getEnclosingElement(), PROXIED))
                && !canProxyFinal(method, bean)) {
            String message = finalClass
                    ? "finalクラスのサブクラスを作成できません。クラスプロキシを使う場合はfinalを外してください"
                    : "finalメソッドにSpringのAdviceを適用できません。クラスプロキシを使う場合はfinalを外してください";
            report(site, site instanceof ClassTree ? method.getEnclosingElement() + "#" + method + ": " + message : message);
        }
    }

    private boolean canProxyFinal(ExecutableElement method, TypeElement owner) {
        if (!method.getModifiers().contains(Modifier.PUBLIC)) {
            return false;
        }
        SpringConfiguration.ProxyMode mode = configuredProxyMode;
        for (AnnotationMirror annotation : owner.getAnnotationMirrors()) {
            if (!annotationName(annotation).equals(PROXYABLE)) {
                continue;
            }
            List<Object> values = SpringAnnotations.explicitValues(annotation, "value");
            if (values.stream().anyMatch(value -> value instanceof VariableElement constant
                    && constant.getSimpleName().contentEquals("TARGET_CLASS"))) {
                return false;
            }
            List<Object> interfaces = SpringAnnotations.explicitValues(annotation, "interfaces");
            if (!interfaces.isEmpty()) {
                return interfaces.stream().anyMatch(value -> value instanceof DeclaredType type
                        && type.asElement() instanceof TypeElement exposed
                        && interfaceExposes(method, owner, exposed));
            }
            if (values.stream().anyMatch(value -> value instanceof VariableElement constant
                    && constant.getSimpleName().contentEquals("INTERFACES"))) {
                mode = SpringConfiguration.ProxyMode.INTERFACE;
            }
        }
        boolean classProxy = mode == SpringConfiguration.ProxyMode.CLASS
                || mode == SpringConfiguration.ProxyMode.DEFAULT
                && unit.elements().getTypeElement("org.springframework.boot.SpringApplication") != null;
        return !classProxy && interfaceExposes(method, owner, owner);
    }

    private boolean interfaceExposes(ExecutableElement method, TypeElement owner, TypeElement type) {
        return overridesMatching(method, owner, type, candidate -> candidate.getEnclosingElement().getKind().isInterface(),
                new HashSet<>());
    }
}
