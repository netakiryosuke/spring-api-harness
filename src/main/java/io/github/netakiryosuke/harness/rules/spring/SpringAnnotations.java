package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.java.SourceScanner;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Resolves Spring aliases from compiler metadata without loading consumer application classes. */
public final class SpringAnnotations {
    private static final String ALIAS = "org.springframework.core.annotation.AliasFor";

    public record Resolved(String name, Map<String, AnnotationValue> values) {
        public List<Object> values(String attribute) {
            return unpack(values.get(attribute));
        }
    }

    /** ProxyableとPathVariableでは、省略した属性を明示的に指定した値と区別する。 */
    static List<Object> explicitValues(AnnotationMirror annotation, String attribute) {
        return annotation.getElementValues().entrySet().stream()
                .filter(entry -> entry.getKey().getSimpleName().contentEquals(attribute))
                .findFirst().map(entry -> unpack(entry.getValue())).orElse(List.of());
    }

    private static List<Object> unpack(AnnotationValue value) {
        if (value == null) {
            return List.of();
        }
        return value.getValue() instanceof List<?> items
                ? items.stream().map(item -> ((AnnotationValue) item).getValue()).toList()
                : List.of(value.getValue());
    }

    private record Attribute(String annotation, String name) {}

    /** Spring checks the concrete type before searching its interfaces and superclass. */
    public static List<TypeElement> hierarchy(Types types, TypeElement root) {
        Set<TypeElement> hierarchy = new LinkedHashSet<>();
        collectTypes(types, root, hierarchy);
        return List.copyOf(hierarchy);
    }

    private static void collectTypes(Types types, TypeElement type, Set<TypeElement> hierarchy) {
        if (!hierarchy.add(type)) {
            return;
        }
        for (TypeMirror parent : type.getInterfaces()) {
            if (types.asElement(parent) instanceof TypeElement ancestor) {
                collectTypes(types, ancestor, hierarchy);
            }
        }
        if (types.asElement(type.getSuperclass()) instanceof TypeElement parent) {
            collectTypes(types, parent, hierarchy);
        }
    }

    public static List<Resolved> find(Elements elements, AnnotationMirror root, Set<String> names) {
        List<Resolved> found = new ArrayList<>();
        collect(elements, root, names, new ArrayList<>(), new LinkedHashSet<>(), found);
        return found;
    }

    private static void collect(Elements elements, AnnotationMirror current, Set<String> names,
                                List<AnnotationMirror> path, Set<String> visited, List<Resolved> found) {
        String name = SourceScanner.annotationName(current);
        if (name.startsWith("java.lang.annotation.") || !runtimeVisible(current) || !visited.add(name)) {
            return;
        }
        path.add(current);
        if (names.contains(name)) {
            found.add(resolve(elements, path));
        } else {
            for (AnnotationMirror meta : current.getAnnotationType().asElement().getAnnotationMirrors()) {
                collect(elements, meta, names, path, visited, found);
            }
        }
        path.removeLast();
        visited.remove(name);
    }

    static boolean runtimeVisible(AnnotationMirror annotation) {
        return annotation.getAnnotationType().asElement().getAnnotationMirrors().stream()
                .filter(meta -> SourceScanner.annotationName(meta).equals("java.lang.annotation.Retention"))
                .flatMap(meta -> meta.getElementValues().values().stream())
                .anyMatch(value -> value.getValue() instanceof VariableElement constant
                        && constant.getSimpleName().contentEquals("RUNTIME"));
    }

    private static Resolved resolve(Elements elements, List<AnnotationMirror> path) {
        List<Map<Attribute, AnnotationValue>> levels = new ArrayList<>();
        Map<Attribute, Set<Attribute>> links = new LinkedHashMap<>();
        Map<Attribute, AnnotationValue> defaults = new LinkedHashMap<>();
        for (AnnotationMirror annotation : path) {
            String type = SourceScanner.annotationName(annotation);
            Map<Attribute, AnnotationValue> values = new LinkedHashMap<>();
            for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
                    elements.getElementValuesWithDefaults(annotation).entrySet()) {
                ExecutableElement method = entry.getKey();
                Attribute attribute = new Attribute(type, method.getSimpleName().toString());
                values.put(attribute, entry.getValue());
                defaults.put(attribute, method.getDefaultValue());
                for (AnnotationMirror alias : method.getAnnotationMirrors()) {
                    if (SourceScanner.annotationName(alias).equals(ALIAS)) {
                        Attribute target = aliasTarget(alias, attribute);
                        links.computeIfAbsent(attribute, ignored -> new LinkedHashSet<>()).add(target);
                        links.computeIfAbsent(target, ignored -> new LinkedHashSet<>()).add(attribute);
                    }
                }
            }
            levels.add(values);
        }
        Map<String, AnnotationValue> values = new LinkedHashMap<>();
        for (Attribute attribute : levels.getLast().keySet()) {
            values.put(attribute.name(), resolveValue(attribute, levels, links, defaults));
        }
        return new Resolved(SourceScanner.annotationName(path.getLast()), Map.copyOf(values));
    }

    private static Attribute aliasTarget(AnnotationMirror alias, Attribute source) {
        String type = source.annotation();
        String name = source.name();
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry : alias.getElementValues().entrySet()) {
            String key = entry.getKey().getSimpleName().toString();
            Object value = entry.getValue().getValue();
            if (key.equals("annotation") && value instanceof DeclaredType declared && declared.asElement() instanceof TypeElement annotation
                    && !annotation.getQualifiedName().contentEquals("java.lang.annotation.Annotation")) {
                type = annotation.getQualifiedName().toString();
            } else if ((key.equals("value") || key.equals("attribute")) && value instanceof String other && !other.isEmpty()) {
                name = other;
            }
        }
        return new Attribute(type, name);
    }

    private static AnnotationValue resolveValue(Attribute target, List<Map<Attribute, AnnotationValue>> levels,
                                                Map<Attribute, Set<Attribute>> links, Map<Attribute, AnnotationValue> defaults) {
        Set<Attribute> aliases = new LinkedHashSet<>();
        ArrayDeque<Attribute> pending = new ArrayDeque<>();
        pending.add(target);
        while (!pending.isEmpty()) {
            Attribute attribute = pending.removeFirst();
            if (aliases.add(attribute)) {
                pending.addAll(links.getOrDefault(attribute, Set.of()));
            }
        }
        AnnotationValue selected = null;
        for (Map<Attribute, AnnotationValue> level : levels) {
            AnnotationValue fallback = null;
            AnnotationValue supplied = null;
            AnnotationValue sharedDefault = null;
            boolean seen = false;
            for (Attribute alias : aliases) {
                AnnotationValue value = level.get(alias);
                if (value == null) {
                    continue;
                }
                AnnotationValue declaredDefault = defaults.get(alias);
                if (seen && !same(declaredDefault, sharedDefault)) {
                    throw new IllegalArgumentException("合成アノテーションのAliasForの既定値が一致しません: "
                            + target.annotation() + "." + target.name());
                }
                sharedDefault = declaredDefault;
                seen = true;
                if (same(value, declaredDefault)) {
                    fallback = value;
                } else if (supplied != null && !same(value, supplied)) {
                    throw new IllegalArgumentException("合成アノテーションのAliasForが競合しています: "
                            + target.annotation() + "." + target.name());
                } else {
                    supplied = value;
                }
            }
            if (selected == null) {
                selected = supplied == null ? fallback : supplied;
            }
        }
        if (selected != null) {
            return selected;
        }
        throw new IllegalArgumentException("合成アノテーションの属性を解決できません: " + target);
    }

    private static boolean same(AnnotationValue left, AnnotationValue right) {
        return left != null && right != null && left.toString().equals(right.toString());
    }

    private SpringAnnotations() {}
}
