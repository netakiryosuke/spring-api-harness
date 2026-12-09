package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Springがボディを検証するときに適用できる、オブジェクトとそのプロパティの制約を探す。 */
final class RequestBodyConstraints {
    private static final Set<String> CONSTRAINT = Set.of("jakarta.validation.Constraint", "javax.validation.Constraint");
    private static final Set<String> CASCADE = Set.of("jakarta.validation.Valid", "javax.validation.Valid");
    private static final Set<String> CASCADED_CONTAINERS = Set.of("java.util.Map", "java.lang.Iterable", "java.util.Optional");
    private static final int MAX_GENERIC_EXPANSIONS = 8;

    private final JavaAnalysis.Unit unit;

    RequestBodyConstraints(JavaAnalysis.Unit unit) {
        this.unit = unit;
    }

    boolean applicationObject(DeclaredType body) {
        TypeElement type = (TypeElement) body.asElement();
        String base = unit.inputs().basePackage();
        return (type.getKind() == ElementKind.CLASS || type.getKind() == ElementKind.RECORD)
                && (unit.trees().getPath(type) != null || base != null
                && SpringRules.matchesPackage(unit.elements().getPackageOf(type).getQualifiedName().toString(), base));
    }

    boolean hasConstraint(DeclaredType body) {
        return beanHasConstraint(body, new ArrayList<>());
    }

    private boolean beanHasConstraint(DeclaredType bean, List<DeclaredType> visiting) {
        Element type = bean.asElement();
        if (!enter(bean, visiting)) {
            return false;
        }
        try {
            return containsConstraint(type.getAnnotationMirrors())
                    || type.getEnclosedElements().stream().anyMatch(member -> propertyHasConstraint(bean, member, visiting))
                    || unit.types().directSupertypes(bean).stream().filter(DeclaredType.class::isInstance)
                    .map(DeclaredType.class::cast).anyMatch(parent -> beanHasConstraint(parent, visiting));
        } finally {
            visiting.removeLast();
        }
    }

    private boolean propertyHasConstraint(DeclaredType owner, Element member, List<DeclaredType> visiting) {
        if (member.getModifiers().contains(Modifier.STATIC)) {
            return false;
        }
        TypeMirror property;
        TypeMirror resolved;
        if (member.getKind() == ElementKind.FIELD) {
            property = member.asType();
            resolved = unit.types().asMemberOf(owner, member);
        } else if (member instanceof ExecutableElement method && isGetter(method)) {
            property = method.getReturnType();
            resolved = ((ExecutableType) unit.types().asMemberOf(owner, method)).getReturnType();
        } else {
            return false;
        }
        boolean cascaded = cascaded(member.getAnnotationMirrors());
        return containsConstraint(member.getAnnotationMirrors()) || valueHasConstraint(property, cascaded, visiting)
                || !unit.types().isSameType(property, resolved) && valueHasConstraint(resolved, cascaded, visiting);
    }

    private static boolean isGetter(ExecutableElement method) {
        String name = method.getSimpleName().toString();
        TypeKind result = method.getReturnType().getKind();
        return method.getParameters().isEmpty() && result != TypeKind.VOID
                && (name.startsWith("get") && name.length() > 3
                || name.startsWith("is") && name.length() > 2 && result == TypeKind.BOOLEAN);
    }

    private boolean valueHasConstraint(TypeMirror type, boolean cascaded, List<DeclaredType> visiting) {
        if (containsConstraint(type.getAnnotationMirrors())) {
            return true;
        }
        boolean cascade = cascaded || cascaded(type.getAnnotationMirrors());
        return switch (type) {
            case ArrayType array -> valueHasConstraint(array.getComponentType(), cascade, visiting);
            case DeclaredType declared -> declared.getTypeArguments().stream()
                    .anyMatch(argument -> valueHasConstraint(argument, false, visiting))
                    || cascade && cascadedBeanHasConstraint(declared, visiting);
            case WildcardType wildcard when wildcard.getExtendsBound() != null ->
                    valueHasConstraint(wildcard.getExtendsBound(), cascade, visiting);
            default -> false;
        };
    }

    private boolean cascadedBeanHasConstraint(DeclaredType bean, List<DeclaredType> visiting) {
        DeclaredType container = cascadedContainer(bean);
        if (container == null) {
            return beanHasConstraint(bean, visiting);
        }
        if (container.getTypeArguments().isEmpty() || !enter(bean, visiting)) {
            return false;
        }
        try {
            // Mapの宣言に付いた@Validは値を検証する。キーは型引数に明示したときだけたどる。
            return valueHasConstraint(container.getTypeArguments().getLast(), true, visiting);
        } finally {
            visiting.removeLast();
        }
    }

    private boolean enter(DeclaredType type, List<DeclaredType> visiting) {
        List<DeclaredType> sameDeclaration = visiting.stream()
                .filter(previous -> previous.asElement().equals(type.asElement())).toList();
        if (sameDeclaration.stream().anyMatch(previous -> unit.types().isSameType(previous, type))) {
            return false;
        }
        if (sameDeclaration.size() >= MAX_GENERIC_EXPANSIONS) {
            // Recursive declarations such as Node<T> -> Node<List<T>> never revisit the same concrete type.
            int depth = typeDepth(type);
            if (sameDeclaration.stream().filter(previous -> typeDepth(previous) < depth).count() >= MAX_GENERIC_EXPANSIONS) {
                return false;
            }
        }
        visiting.add(type);
        return true;
    }

    private static int typeDepth(TypeMirror type) {
        return switch (type) {
            case DeclaredType declared -> 1 + Math.max(typeDepth(declared.getEnclosingType()),
                    declared.getTypeArguments().stream().mapToInt(RequestBodyConstraints::typeDepth).max().orElse(0));
            case ArrayType array -> 1 + typeDepth(array.getComponentType());
            case WildcardType wildcard when wildcard.getExtendsBound() != null -> 1 + typeDepth(wildcard.getExtendsBound());
            case WildcardType wildcard when wildcard.getSuperBound() != null -> 1 + typeDepth(wildcard.getSuperBound());
            default -> 0;
        };
    }

    private DeclaredType cascadedContainer(DeclaredType type) {
        if (CASCADED_CONTAINERS.contains(((TypeElement) type.asElement()).getQualifiedName().toString())) {
            return type;
        }
        for (TypeMirror parent : unit.types().directSupertypes(type)) {
            if (parent instanceof DeclaredType declared) {
                DeclaredType container = cascadedContainer(declared);
                if (container != null) {
                    return container;
                }
            }
        }
        return null;
    }

    private static boolean cascaded(List<? extends AnnotationMirror> annotations) {
        return annotations.stream().map(SourceScanner::annotationName).anyMatch(CASCADE::contains);
    }

    private boolean containsConstraint(List<? extends AnnotationMirror> annotations) {
        return annotations.stream().filter(SpringAnnotations::runtimeVisible).anyMatch(annotation -> declaresConstraint(annotation)
                || unit.elements().getElementValuesWithDefaults(annotation).entrySet().stream()
                .filter(entry -> entry.getKey().getSimpleName().contentEquals("value"))
                .anyMatch(entry -> entry.getValue().getValue() instanceof List<?> values && values.stream().anyMatch(value ->
                        value instanceof AnnotationValue attribute && attribute.getValue() instanceof AnnotationMirror nested
                                && SpringAnnotations.runtimeVisible(nested) && declaresConstraint(nested))));
    }

    private static boolean declaresConstraint(AnnotationMirror annotation) {
        return annotation.getAnnotationType().asElement().getAnnotationMirrors().stream()
                .map(SourceScanner::annotationName).anyMatch(CONSTRAINT::contains);
    }
}
