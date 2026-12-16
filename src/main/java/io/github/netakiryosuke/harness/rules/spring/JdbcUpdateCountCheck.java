package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.ExpressionStatementTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import java.util.List;
import java.util.regex.Pattern;

/** DDLや生成キー取得を区別できるように、SQLが確定する単独のupdate文を扱う。 */
final class JdbcUpdateCountCheck extends SourceScanner {
    private static final Pattern DML = Pattern.compile("^(INSERT|UPDATE|DELETE|MERGE)\\b", Pattern.CASE_INSENSITIVE);
    private static final String KEY_HOLDER = "org.springframework.jdbc.support.KeyHolder";

    JdbcUpdateCountCheck(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        super(unit, SpringRules.UPDATE_COUNT, findings);
    }

    @Override
    public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
        if (getCurrentPath().getParentPath().getLeaf() instanceof ExpressionStatementTree
                && currentElement() instanceof ExecutableElement method && method.getSimpleName().contentEquals("update")
                && method.getReturnType().getKind() == TypeKind.INT && updatesData(node, method)) {
            report(node, "Spring JDBCの更新件数を受け取っていません");
        }
        return super.visitMethodInvocation(node, unused);
    }

    private boolean updatesData(MethodInvocationTree call, ExecutableElement method) {
        TypeMirror owner = method.getEnclosingElement().asType();
        if (subtype(owner, SpringRules.STATEMENT_SPEC)) {
            return call.getArguments().isEmpty() && clientUpdatesData(call);
        }
        return !call.getArguments().isEmpty() && SpringRules.JDBC_APIS.stream().anyMatch(api -> subtype(owner, api))
                && method.getParameters().stream().noneMatch(parameter -> subtype(parameter.asType(), KEY_HOLDER))
                && isDml(call.getArguments().getFirst());
    }

    private boolean clientUpdatesData(MethodInvocationTree call) {
        while (call.getMethodSelect() instanceof MemberSelectTree select
                && select.getExpression() instanceof MethodInvocationTree receiver
                && unit.trees().getElement(TreePath.getPath(getCurrentPath(), receiver)) instanceof ExecutableElement method) {
            TypeMirror owner = method.getEnclosingElement().asType();
            if (method.getSimpleName().contentEquals("sql") && subtype(owner, SpringRules.JDBC_CLIENT)) {
                return receiver.getArguments().size() == 1 && isDml(receiver.getArguments().getFirst());
            }
            if (!subtype(owner, SpringRules.STATEMENT_SPEC)) {
                break;
            }
            call = receiver;
        }
        return false;
    }

    private boolean isDml(ExpressionTree sql) {
        Object value = sql instanceof LiteralTree literal ? literal.getValue()
                : unit.trees().getElement(TreePath.getPath(getCurrentPath(), sql)) instanceof VariableElement variable
                ? variable.getConstantValue() : null;
        return value instanceof String text && DML.matcher(text.stripLeading()).find();
    }
}
