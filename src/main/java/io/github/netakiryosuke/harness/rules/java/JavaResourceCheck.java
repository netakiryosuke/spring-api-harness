package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.*;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import io.github.netakiryosuke.harness.rules.CheckResult;

import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Filesから取得したリソースが、解放や所有権の移譲を経ずに残る箇所を検査する。 */
final class JavaResourceCheck extends SourceScanner {
    private static final Set<String> FILE_FACTORIES = Set.of("lines", "list", "walk", "find", "newBufferedReader",
            "newBufferedWriter", "newInputStream", "newOutputStream", "newDirectoryStream", "newByteChannel");
    private static final String CLOSEABLE = "java.lang.AutoCloseable";
    private static final String BASE_STREAM = "java.util.stream.BaseStream";
    private static final String UNRELEASED_FILE = "Filesから取得したリソースの解放を確認できません";

    private JavaResourceCheck(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        super(unit, JavaQualityRules.CLOSE, findings);
    }

    static void inspect(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        new JavaResourceCheck(unit, findings).scan(unit.tree(), null);
    }

    @Override
    public Void visitMethodInvocation(MethodInvocationTree node, Void unused) {
        if (currentElement() instanceof ExecutableElement method
                && name(method.getEnclosingElement()).equals("java.nio.file.Files")
                && FILE_FACTORIES.contains(method.getSimpleName().toString())) {
            checkFileResource(node);
        }
        return super.visitMethodInvocation(node, unused);
    }

    private void checkFileResource(MethodInvocationTree factory) {
        TreePath value = resourcePipeline(getCurrentPath());
        TreePath use = value.getParentPath();
        if (use.getLeaf() instanceof VariableTree declaration && declaration.getInitializer() == value.getLeaf()
                && unit.trees().getElement(use) instanceof VariableElement variable
                && variable.getKind() == ElementKind.LOCAL_VARIABLE && subtype(variable.asType(), CLOSEABLE)) {
            checkLocalResource(declaration, variable, use.getParentPath());
        } else if (discardedOrConsumed(value, use)) {
            report(factory, UNRELEASED_FILE);
        }
    }

    private boolean discardedOrConsumed(TreePath value, TreePath use) {
        if (use.getLeaf() instanceof ExpressionStatementTree) {
            return true;
        }
        TreePath call = receiverCall(value);
        return call != null && !closes(call) && (subtype(unit.trees().getTypeMirror(value), BASE_STREAM)
                || !subtype(unit.trees().getTypeMirror(call), CLOSEABLE) || borrowsReader(call));
    }

    private boolean borrowsReader(TreePath call) {
        // BufferedReader.lines() のストリームを閉じても、読み取り元のReaderは開いたままになる。
        return unit.trees().getElement(call) instanceof ExecutableElement method
                && name(method.getEnclosingElement()).equals("java.io.BufferedReader")
                && method.getSimpleName().contentEquals("lines") && method.getParameters().isEmpty();
    }

    private TreePath resourcePipeline(TreePath origin) {
        TreePath value = outsideWrappers(origin);
        // 中間操作を経由したストリームにも、元のリソースを閉じる責任が残る。
        TreePath call = receiverCall(value);
        while (call != null && subtype(unit.trees().getTypeMirror(value), BASE_STREAM)
                && unit.trees().getElement(call) instanceof ExecutableElement method && subtype(method.getReturnType(), BASE_STREAM)) {
            value = outsideWrappers(call);
            call = receiverCall(value);
        }
        return value;
    }

    private static TreePath outsideWrappers(TreePath value) {
        while (value.getParentPath().getLeaf() instanceof ParenthesizedTree
                || value.getParentPath().getLeaf() instanceof TypeCastTree) {
            value = value.getParentPath();
        }
        return value;
    }

    private static TreePath receiverCall(TreePath value) {
        TreePath access = value.getParentPath();
        if (access.getLeaf() instanceof MemberSelectTree select && select.getExpression() == value.getLeaf()) {
            TreePath call = access.getParentPath();
            if (call.getLeaf() instanceof MethodInvocationTree invocation && invocation.getMethodSelect() == select) {
                return call;
            }
        }
        return null;
    }

    private static boolean closes(TreePath call) {
        return call != null && call.getLeaf() instanceof MethodInvocationTree invocation
                && invocation.getMethodSelect() instanceof MemberSelectTree select && select.getIdentifier().contentEquals("close")
                && invocation.getArguments().isEmpty();
    }

    private void checkLocalResource(VariableTree node, VariableElement variable, TreePath owner) {
        if (!(owner.getLeaf() instanceof BlockTree block)) {
            return;
        }
        List<? extends StatementTree> statements = block.getStatements();
        List<? extends StatementTree> following = statements.subList(statements.indexOf(node) + 1, statements.size());
        Set<Tree> releases = new HashSet<>();
        TreePathScanner<Void, Void> uses = new TreePathScanner<>() {
            @Override
            public Void visitIdentifier(IdentifierTree id, Void unused) {
                if (variable.equals(unit.trees().getElement(getCurrentPath()))) {
                    TreePath value = resourcePipeline(getCurrentPath());
                    TreePath use = value.getParentPath();
                    Tree parent = use.getLeaf();
                    TreePath call = receiverCall(value);
                    if (closes(call)) {
                        releases.add(call.getParentPath().getLeaf());
                    } else if (parent instanceof ReturnTree) {
                        releases.add(parent);
                    } else if (parent instanceof TryTree statement && statement.getResources().contains(value.getLeaf())) {
                        releases.add(statement);
                    } else if (parent instanceof VariableTree alias && use.getParentPath().getLeaf() instanceof TryTree statement
                            && statement.getResources().contains(alias)) {
                        releases.add(statement);
                    }
                }
                return super.visitIdentifier(id, unused);
            }

            @Override
            public Void visitLambdaExpression(LambdaExpressionTree lambda, Void unused) {
                return null;
            }

            @Override
            public Void visitClass(ClassTree type, Void unused) {
                return null;
            }
        };
        for (StatementTree statement : following) {
            uses.scan(new TreePath(owner, statement), null);
        }
        if (releases.isEmpty() || flow(following, releases).contains(Flow.EARLY_RETURN)) {
            report(node, UNRELEASED_FILE);
        }
    }

    // 解放済みの経路は追跡を終える。所有権を返す経路はfinallyで返却先が変わり得る。
    private enum Flow { OPEN, TRANSFER, EARLY_RETURN }

    private static EnumSet<Flow> flow(List<? extends StatementTree> statements, Set<Tree> releases) {
        EnumSet<Flow> paths = EnumSet.of(Flow.OPEN);
        for (StatementTree statement : statements) {
            if (!paths.remove(Flow.OPEN)) {
                break;
            }
            paths.addAll(flow(statement, releases));
        }
        return paths;
    }

    /** 同一ブロックからの明示的なreturnを扱う。例外経路やループの実行回数は推定しない。 */
    private static EnumSet<Flow> flow(StatementTree statement, Set<Tree> releases) {
        if (statement instanceof ReturnTree) {
            return EnumSet.of(releases.contains(statement) ? Flow.TRANSFER : Flow.EARLY_RETURN);
        }
        if (releases.contains(statement)) {
            return EnumSet.noneOf(Flow.class);
        }
        if (statement instanceof BlockTree block) {
            return flow(block.getStatements(), releases);
        }
        if (statement instanceof SynchronizedTree locked) {
            return flow(locked.getBlock(), releases);
        }
        if (statement instanceof IfTree branch) {
            EnumSet<Flow> paths = flow(branch.getThenStatement(), releases);
            paths.addAll(flow(branch.getElseStatement(), releases));
            return paths;
        }
        if (statement instanceof TryTree attempt) {
            EnumSet<Flow> paths = flow(attempt.getBlock(), releases);
            for (CatchTree caught : attempt.getCatches()) {
                paths.addAll(flow(caught.getBlock(), releases));
            }
            if (paths.isEmpty() || attempt.getFinallyBlock() == null) {
                return paths;
            }
            EnumSet<Flow> cleanup = flow(attempt.getFinallyBlock(), releases);
            // finallyが解放もreturnもせず完了した経路だけ、元の制御フローを引き継ぐ。
            if (cleanup.remove(Flow.OPEN)) {
                cleanup.addAll(paths);
            }
            return cleanup;
        }
        return EnumSet.of(Flow.OPEN);
    }
}
