package io.github.netakiryosuke.harness.rules.ddd;

import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RepositorySignatures {
    private static final String REPOSITORY_DEFINITION = "org.springframework.data.repository.RepositoryDefinition";
    private static final Pattern DERIVED = Pattern.compile("(?:find|read|get|query|search|stream|count|exists|delete|remove)(?:[A-Z][a-zA-Z0-9_]*)?By[A-Z][a-zA-Z0-9_]*");
    private static final Pattern SIMPLE_PROPERTY = Pattern.compile("(?:find|read|get|query|search|count|exists|delete|remove)By([A-Z][a-z0-9]*)");
    private static final Set<String> CRUD = Set.of("findById", "findAll", "findAllById", "existsById", "count", "save", "saveAll",
            "saveAndFlush", "saveAllAndFlush", "delete", "deleteById", "deleteAll", "deleteAllById", "deleteAllInBatch",
            "deleteAllByIdInBatch", "getReferenceById", "flush", "findOne", "exists");
    private static final Set<String> SINGLE_ARGUMENT = Set.of("findById", "findAllById", "existsById", "save", "saveAll",
            "saveAndFlush", "saveAllAndFlush", "delete", "deleteById", "deleteAllById", "deleteAllByIdInBatch",
            "getReferenceById", "findOne", "exists");

    static Optional<String> violation(JavaAnalysis.Unit unit, ExecutableElement method, Predicate<Element> entity) {
        if (method.getEnclosingElement() instanceof TypeElement owner
                && springDataOverride(unit, owner, method, owner.asType(), new java.util.HashSet<>())) {
            return Optional.empty();
        }
        String name = method.getSimpleName().toString();
        if (!CRUD.contains(name) && !DERIVED.matcher(name).matches()) {
            return Optional.of("Spring DataのCRUDまたは派生クエリの命名と一致しません: " + name);
        }
        int count = method.getParameters().size();
        boolean byExample = count == 1 && unit.types().erasure(method.getParameters().getFirst().asType())
                .toString().equals("org.springframework.data.domain.Example");
        if (SINGLE_ARGUMENT.contains(name) && count != 1 || name.equals("flush") && count != 0
                || name.equals("count") && count != 0 && !byExample) {
            return Optional.of("標準CRUDの引数の数と一致しません: " + name);
        }
        TypeMirror returns = method.getReturnType();
        String result = unit.types().erasure(returns).toString();
        boolean pageable = method.getParameters().stream().anyMatch(parameter ->
                unit.types().erasure(parameter.asType()).toString().equals("org.springframework.data.domain.Pageable"));
        boolean valid = true;
        if (name.startsWith("exists")) {
            valid = returns.getKind() == TypeKind.BOOLEAN;
        } else if (name.startsWith("count")) {
            valid = returns.getKind() == TypeKind.LONG;
        } else if (name.equals("findById") || name.equals("findOne")) {
            valid = result.equals("java.util.Optional");
        } else if (name.equals("save") || name.equals("saveAndFlush")) {
            valid = count == 1 && unit.types().isSameType(returns, method.getParameters().getFirst().asType());
        } else if (name.startsWith("saveAll") || name.startsWith("findAll")) {
            TypeElement iterable = unit.elements().getTypeElement("java.lang.Iterable");
            valid = iterable != null && unit.types().isSubtype(returns, unit.types().erasure(iterable.asType()));
        } else if (name.startsWith("delete") || name.startsWith("remove") || name.equals("flush")) {
            valid = returns.getKind() == TypeKind.VOID || returns.getKind() == TypeKind.LONG
                    || name.startsWith("remove") && returns.getKind() == TypeKind.INT
                    || !CRUD.contains(name) && returnsDeletedEntities(unit, method, entity);
        }
        if (Set.of("org.springframework.data.domain.Page", "org.springframework.data.domain.Slice").contains(result)) {
            valid &= pageable || name.equals("findAll") && method.getParameters().stream().anyMatch(parameter ->
                    unit.types().erasure(parameter.asType()).toString().endsWith(".Specification"));
        }
        List<String> scalar = List.of("findBy", "getBy", "readBy", "searchBy", "queryBy");
        if (scalar.stream().anyMatch(name::startsWith)) {
            TypeElement domain = repositoryDomain(unit, method.getEnclosingElement());
            boolean singleEntity = returns instanceof DeclaredType declared
                    && (declared.asElement().equals(domain) || entity.test(declared.asElement()));
            valid &= result.equals("java.util.Optional") || result.equals("java.util.stream.Stream")
                    || singleEntity || returns.getKind() == TypeKind.DECLARED && unit.types().isSubtype(returns,
                    unit.types().erasure(unit.elements().getTypeElement("java.lang.Iterable").asType()));
        }
        if (!valid) {
            return Optional.of("Spring Dataの引数または戻り値の形式と一致しません: " + name);
        }
        return singlePropertyViolation(unit, method, name);
    }

    private static boolean returnsDeletedEntities(JavaAnalysis.Unit unit, ExecutableElement method, Predicate<Element> entity) {
        TypeMirror item = iterableItem(unit, method.getReturnType());
        if (item instanceof WildcardType wildcard) {
            item = wildcard.getExtendsBound();
        }
        if (item == null || !(unit.types().asElement(item) instanceof TypeElement type)) {
            return false;
        }
        TypeElement domain = repositoryDomain(unit, method.getEnclosingElement());
        return domain == null ? entity.test(type) : domain.equals(type);
    }

    private static TypeMirror iterableItem(JavaAnalysis.Unit unit, TypeMirror type) {
        if (!(type instanceof DeclaredType declaration)) {
            return null;
        }
        if (declaration.asElement().toString().equals("java.lang.Iterable")) {
            return declaration.getTypeArguments().isEmpty() ? null : declaration.getTypeArguments().getFirst();
        }
        for (TypeMirror parent : unit.types().directSupertypes(type)) {
            TypeMirror item = iterableItem(unit, parent);
            if (item != null) {
                return item;
            }
        }
        return null;
    }

    /** 単一の単純な派生プロパティを、使用しているRepositoryの対象型で照合する。 */
    private static Optional<String> singlePropertyViolation(JavaAnalysis.Unit unit, ExecutableElement method, String name) {
        Matcher match = SIMPLE_PROPERTY.matcher(name);
        if (!match.matches() || CRUD.contains(name) || method.getAnnotationMirrors().stream().anyMatch(annotation ->
                Set.of("org.springframework.data.jpa.repository.Query", "org.springframework.data.jpa.repository.NativeQuery")
                        .contains(annotation.getAnnotationType().toString()))) {
            return Optional.empty();
        }
        TypeElement domain = repositoryDomain(unit, method.getEnclosingElement());
        if (domain == null) {
            return Optional.empty();
        }
        String suffix = match.group(1);
        String property = Character.toLowerCase(suffix.charAt(0)) + suffix.substring(1);
        boolean found = unit.elements().getAllMembers(domain).stream().anyMatch(member ->
                member.getKind().isField() && member.getSimpleName().contentEquals(property)
                        || member instanceof ExecutableElement getter && getter.getParameters().isEmpty()
                        && Set.of(property, "get" + suffix, "is" + suffix).contains(getter.getSimpleName().toString()))
                || inheritedField(unit, domain, property);
        return found ? Optional.empty() : Optional.of("対象型に派生クエリのプロパティがありません: " + property);
    }

    private static boolean inheritedField(JavaAnalysis.Unit unit, TypeElement domain, String property) {
        for (Element parent = unit.types().asElement(domain.getSuperclass()); parent instanceof TypeElement type;
                parent = unit.types().asElement(type.getSuperclass())) {
            if (ElementFilter.fieldsIn(type.getEnclosedElements()).stream().anyMatch(field ->
                    !field.getModifiers().contains(Modifier.STATIC) && field.getSimpleName().contentEquals(property))) {
                return true;
            }
        }
        return false;
    }

    private static TypeElement repositoryDomain(JavaAnalysis.Unit unit, Element repository) {
        TypeElement generic = genericRepositoryDomain(unit, repository.asType(), new HashSet<>());
        return generic == null ? declaredDomain(repository) : generic;
    }

    private static TypeElement genericRepositoryDomain(JavaAnalysis.Unit unit, TypeMirror type, Set<String> visited) {
        if (!(type instanceof DeclaredType declaration) || !visited.add(type.toString())) {
            return null;
        }
        if (declaration.asElement().toString().equals("org.springframework.data.repository.Repository")
                && declaration.getTypeArguments().size() == 2
                && unit.types().asElement(declaration.getTypeArguments().getFirst()) instanceof TypeElement domain) {
            return domain;
        }
        for (TypeMirror ancestor : unit.types().directSupertypes(type)) {
            TypeElement domain = genericRepositoryDomain(unit, ancestor, visited);
            if (domain != null) {
                return domain;
            }
        }
        return null;
    }

    private static TypeElement declaredDomain(Element repository) {
        for (AnnotationMirror annotation : repository.getAnnotationMirrors()) {
            if (!annotation.getAnnotationType().toString().equals(REPOSITORY_DEFINITION)) {
                continue;
            }
            for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> attribute : annotation.getElementValues().entrySet()) {
                if (attribute.getKey().getSimpleName().contentEquals("domainClass")
                        && attribute.getValue().getValue() instanceof DeclaredType declared
                        && declared.asElement() instanceof TypeElement entity) {
                    return entity;
                }
            }
        }
        return null;
    }

    private static boolean springDataOverride(JavaAnalysis.Unit unit, TypeElement owner, ExecutableElement method,
                                              TypeMirror type, Set<String> visited) {
        for (TypeMirror parent : unit.types().directSupertypes(type)) {
            if (!(parent instanceof DeclaredType declared) || !visited.add(declared.toString())) {
                continue;
            }
            Element parentType = declared.asElement();
            if (parentType instanceof TypeElement parentElement && parentElement.getQualifiedName().toString().startsWith("org.springframework.data.")
                    && ElementFilter.methodsIn(parentElement.getEnclosedElements()).stream()
                    .anyMatch(candidate -> unit.elements().overrides(method, candidate, owner))) {
                return true;
            }
            if (springDataOverride(unit, owner, method, declared, visited)) {
                return true;
            }
        }
        return false;
    }

    private RepositorySignatures() {}
}
