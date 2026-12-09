package io.github.netakiryosuke.harness.rules.java;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.ModuleTree;
import com.sun.source.tree.PackageTree;
import com.sun.source.tree.Scope;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;
import io.github.netakiryosuke.harness.rules.CheckResult;

import javax.lang.model.element.Element;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.TypeParameterElement;
import javax.lang.model.element.VariableElement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** パッケージ修飾を型名から除いても、使用箇所や同じファイルの別の参照が曖昧にならないか確認する。 */
final class UnnecessaryQualifiedTypeCheck extends SourceScanner {
    private record Reference(TreePath path, TypeElement type) {}

    private final List<Reference> references = new ArrayList<>();
    private final Map<String, Set<Element>> names = new HashMap<>();
    private final Map<TypeElement, List<? extends Element>> classMembers = new HashMap<>();

    private UnnecessaryQualifiedTypeCheck(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        super(unit, JavaQualityRules.QUALIFIED_TYPE, findings);
    }

    static void inspect(JavaAnalysis.Unit unit, List<CheckResult.Finding> findings) {
        UnnecessaryQualifiedTypeCheck check = new UnnecessaryQualifiedTypeCheck(unit, findings);
        check.scan(unit.tree(), null);
        for (Reference reference : check.references) {
            if (check.canShorten(reference)) {
                TypeElement type = reference.type();
                check.report(reference.path().getLeaf(), type.getQualifiedName()
                        + " は " + type.getSimpleName() + " で参照できます。必要に応じてimportしてください。");
            }
        }
    }

    @Override
    public Void visitImport(ImportTree node, Void unused) {
        return null;
    }

    @Override
    public Void visitModule(ModuleTree node, Void unused) {
        return null;
    }

    @Override
    public Void visitPackage(PackageTree node, Void unused) {
        return scan(node.getAnnotations(), unused);
    }

    @Override
    public Void visitClass(ClassTree node, Void unused) {
        if (getCurrentPath().getParentPath().getLeaf() == unit.tree() && currentElement() instanceof TypeElement type) {
            register(type);
        }
        return super.visitClass(node, unused);
    }

    @Override
    public Void visitIdentifier(IdentifierTree node, Void unused) {
        Element element = currentElement();
        // 局所型の参照はimportの追加で変わらない。短縮箇所で競合する場合はScopeで検出する。
        if ((element instanceof TypeElement type && type.getNestingKind() != NestingKind.LOCAL
                || element instanceof PackageElement)
                && unit.trees().getSourcePositions().getEndPosition(unit.tree(), node) >= 0) {
            register(element);
        }
        return super.visitIdentifier(node, unused);
    }

    @Override
    public Void visitMemberSelect(MemberSelectTree node, Void unused) {
        // 型の先頭のパッケージだけを検査する。Map.EntryではMapの名前解決を保つ。
        if (unit.trees().getSourcePositions().getEndPosition(unit.tree(), node) >= 0
                && currentElement() instanceof TypeElement type
                && unit.trees().getElement(new TreePath(getCurrentPath(), node.getExpression())) instanceof PackageElement) {
            register(type);
            references.add(new Reference(getCurrentPath(), type));
        }
        return super.visitMemberSelect(node, unused);
    }

    private void register(Element element) {
        names.computeIfAbsent(element.getSimpleName().toString(), name -> new HashSet<>()).add(element);
    }

    private boolean canShorten(Reference reference) {
        TypeElement type = reference.type();
        if (names.get(type.getSimpleName().toString()).size() > 1) {
            return false;
        }
        boolean checkVariables = expressionQualifier(reference.path());
        TypeElement declaredType = classInSupertypeClause(reference.path());
        boolean checkTypes = true;
        for (Scope scope = unit.trees().getScope(reference.path()); scope != null; scope = scope.getEnclosingScope()) {
            Iterable<? extends Element> local = scope.getLocalElements();
            if (hasConflict(local, type, checkTypes, checkVariables)) {
                return false;
            }
            TypeElement enclosing = scope.getEnclosingClass();
            // 継承したメンバーはScopeを補って確認する。同じクラスのextends・implements節ではスコープ外。
            if (enclosing != null && !enclosing.equals(declaredType)
                    && hasConflict(classMembers.computeIfAbsent(enclosing, unit.elements()::getAllMembers),
                    type, true, checkVariables)) {
                return false;
            }
            if (enclosing == null && checkTypes && containsType(local, type)) {
                // 解決済みの型は外側のimportスコープの同名型より優先される。変数は別に確認する。
                checkTypes = false;
            }
        }
        return true;
    }

    private TypeElement classInSupertypeClause(TreePath path) {
        for (TreePath parent = path.getParentPath(); parent != null; path = parent, parent = parent.getParentPath()) {
            if (parent.getLeaf() instanceof ClassTree declaration) {
                Tree section = path.getLeaf();
                return declaration.getExtendsClause() == section || declaration.getImplementsClause().contains(section)
                        ? (TypeElement) unit.trees().getElement(parent) : null;
            }
        }
        return null;
    }

    private static boolean containsType(Iterable<? extends Element> elements, TypeElement type) {
        for (Element element : elements) {
            if (type.equals(element)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasConflict(Iterable<? extends Element> elements, TypeElement type,
                                       boolean checkTypes, boolean checkVariables) {
        for (Element element : elements) {
            if (element.getSimpleName().contentEquals(type.getSimpleName()) && !element.equals(type)
                    && (checkTypes && (element instanceof TypeElement || element instanceof TypeParameterElement)
                    || checkVariables && element instanceof VariableElement)) {
                return true;
            }
        }
        return false;
    }

    private boolean expressionQualifier(TreePath path) {
        TreePath parent = path.getParentPath();
        while (parent.getLeaf() instanceof MemberSelectTree && unit.trees().getElement(parent) instanceof TypeElement) {
            parent = parent.getParentPath();
        }
        Tree leaf = parent.getLeaf();
        return leaf instanceof MemberReferenceTree reference && reference.getMode() == MemberReferenceTree.ReferenceMode.INVOKE
                || leaf instanceof MemberSelectTree select && !select.getIdentifier().contentEquals("class");
    }
}
