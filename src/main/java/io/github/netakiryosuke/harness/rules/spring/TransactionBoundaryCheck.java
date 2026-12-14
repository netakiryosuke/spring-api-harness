package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.ddd.DomainSettings;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.type.TypeMirror;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** ユースケースから同一インスタンスのヘルパーと既知の同期コールバックをたどって書き込みを探す。 */
final class TransactionBoundaryCheck extends AdviceBoundaryCheck {
    private static final Set<String> TRANSACTIONAL = Set.of("org.springframework.transaction.annotation.Transactional",
            "jakarta.transaction.Transactional", "javax.transaction.Transactional");
    private static final String STREAM = "java.util.stream.Stream";
    private static final String BASE_STREAM = "java.util.stream.BaseStream";
    private static final Set<String> STREAM_FACTORIES = Set.of("of", "ofNullable", "empty", "iterate", "generate");

    TransactionBoundaryCheck(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        super(unit, SpringRules.TRANSACTION, findings);
    }

    @Override
    public Void visitMethod(MethodTree node, Void unused) {
        if (node.getBody() != null && currentElement() instanceof ExecutableElement method && eligibleBoundary(method)) {
            Element owner = method.getEnclosingElement();
            if (annotated(owner, SpringRules.COMPONENT) && SpringRules.inLayer(unit, owner, "application")
                    && !annotatedMethod(method, TRANSACTIONAL) && !annotatedOwner(owner, TRANSACTIONAL)
                    && writesIn(method, new HashSet<>())) {
                report(node, "DBへの書き込みを行うユースケースにTransactionalがありません");
            }
        }
        return super.visitMethod(node, unused);
    }

    private boolean writesIn(ExecutableElement method, Set<ExecutableElement> visited) {
        TreePath path = unit.trees().getPath(method);
        return path != null && visited.add(method) && writesIn(path, method.getEnclosingElement(), visited);
    }

    private boolean writesIn(TreePath path, Element owner, Set<ExecutableElement> visited) {
        boolean[] result = {false};
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
                if (!result[0] && unit.trees().getElement(getCurrentPath()) instanceof ExecutableElement target) {
                    result[0] = writes(target)
                            || selfCall(call, owner, target) && writesIn(target, visited)
                            || synchronousForEach(getCurrentPath(), target) && callbackWrites(new TreePath(getCurrentPath(),
                                    call.getArguments().getFirst()), owner, visited);
                }
                return result[0] ? null : super.visitMethodInvocation(call, unused);
            }

            @Override
            public Void visitClass(ClassTree nested, Void unused) {
                return null;
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree lambda, Void unused) {
                return null;
            }
        }.scan(path, null);
        return result[0];
    }

    private boolean synchronousForEach(TreePath call, ExecutableElement method) {
        String operation = method.getSimpleName().toString();
        if (!(operation.equals("forEach") || operation.equals("forEachOrdered")) || method.getParameters().size() != 1) {
            return false;
        }
        TypeMirror receiver = method.getEnclosingElement().asType();
        String callbackType = unit.types().erasure(method.getParameters().getFirst().asType()).toString();
        if (callbackType.equals("java.util.function.Consumer") && subtype(receiver, STREAM)) {
            return sequentialStream(call);
        }
        return operation.equals("forEach") && (callbackType.equals("java.util.function.Consumer") && subtype(receiver, "java.lang.Iterable")
                || callbackType.equals("java.util.function.BiConsumer") && subtype(receiver, "java.util.Map"));
    }

    private boolean sequentialStream(TreePath call) {
        // 終端側から見て最初の実行方式指定を優先する。引数など由来が不明なStreamは追わない。
        while (call.getLeaf() instanceof MethodInvocationTree invocation
                && invocation.getMethodSelect() instanceof MemberSelectTree select) {
            call = new TreePath(new TreePath(call, select), select.getExpression());
            if (!(call.getLeaf() instanceof MethodInvocationTree)
                    || !(unit.trees().getElement(call) instanceof ExecutableElement step)) {
                return false;
            }
            String operation = step.getSimpleName().toString();
            TypeMirror owner = step.getEnclosingElement().asType();
            if (subtype(owner, "java.util.Collection")) {
                return operation.equals("stream") && step.getParameters().isEmpty();
            }
            if (!subtype(owner, BASE_STREAM) || operation.equals("parallel")) {
                return false;
            }
            if (operation.equals("sequential")
                    || name(step.getEnclosingElement()).equals(STREAM) && STREAM_FACTORIES.contains(operation)) {
                return true;
            }
        }
        return false;
    }

    private boolean callbackWrites(TreePath path, Element owner, Set<ExecutableElement> visited) {
        while (path.getLeaf() instanceof ParenthesizedTree parentheses) {
            path = new TreePath(path, parentheses.getExpression());
        }
        if (path.getLeaf() instanceof LambdaExpressionTree lambda) {
            return writesIn(new TreePath(path, lambda.getBody()), owner, visited);
        }
        return path.getLeaf() instanceof MemberReferenceTree reference
                && unit.trees().getElement(path) instanceof ExecutableElement target
                && (writes(target)
                || thisOrSuper(reference.getQualifierExpression()) && sameReceiverType(owner, target) && writesIn(target, visited));
    }

    private boolean writes(ExecutableElement method) {
        String methodName = method.getSimpleName().toString();
        Element owner = method.getEnclosingElement();
        TypeMirror type = owner.asType();
        String pkg = unit.elements().getPackageOf(owner).getQualifiedName().toString();
        String base = unit.inputs().basePackage();
        List<String> repo = DomainSettings.repositories(unit.inputs().settings(), base);
        boolean repository = subtype(type, "org.springframework.data.repository.CrudRepository") || SpringRules.matchesPackage(pkg, repo);
        return annotated(method, Set.of("org.springframework.data.jpa.repository.Modifying"))
                || repository && (methodName.startsWith("save") || methodName.startsWith("delete"))
                || SpringRules.JDBC_APIS.stream().anyMatch(api -> subtype(type, api))
                && Set.of("update", "batchUpdate").contains(methodName)
                || name(owner).equals(SpringRules.STATEMENT_SPEC) && methodName.equals("update")
                || SpringRules.ENTITY_MANAGER.stream().anyMatch(api -> subtype(type, api))
                && Set.of("persist", "merge", "remove").contains(methodName);
    }
}
