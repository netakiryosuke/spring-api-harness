package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.util.ElementFilter;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** 同じ宣言を継承しても型引数とパスは実装ごとに異なるため、具体的なControllerを単位に解決する。 */
final class ControllerMappings {
    static final String WEB = "org.springframework.web.bind.annotation.";
    private static final Map<String, String> HTTP_METHOD = Map.of(WEB + "GetMapping", "get", WEB + "PostMapping", "post",
            WEB + "PutMapping", "put", WEB + "PatchMapping", "patch", WEB + "DeleteMapping", "delete");
    private static final Set<String> REQUEST_MAPPING = Set.of(WEB + "RequestMapping");
    private static final Pattern REPEATED_SLASHES = Pattern.compile("/{2,}");
    private static final Pattern SIMPLE_VARIABLE = Pattern.compile("\\{\\*?([\\p{L}\\p{N}_$.-]+)}");

    private final JavaAnalysis.Unit unit;
    private final TypeElement owner;
    private final List<TypeElement> hierarchy;
    private final Map<ExecutableElement, Optional<Handler>> handlers = new HashMap<>();
    private List<String> prefixes;

    ControllerMappings(JavaAnalysis.Unit unit, TypeElement owner) {
        this.unit = unit;
        this.owner = owner;
        this.hierarchy = SpringAnnotations.hierarchy(unit.types(), owner);
    }

    record Handler(List<ExecutableElement> declarations, ExecutableType signature,
                   List<SpringAnnotations.Resolved> mappings) {
        ExecutableElement method() {
            return declarations.getFirst();
        }

        List<VariableElement> parameters(int index) {
            return declarations.stream().map(declaration -> (VariableElement) declaration.getParameters().get(index)).toList();
        }

        Set<String> verbs() {
            Set<String> verbs = new HashSet<>();
            for (SpringAnnotations.Resolved mapping : mappings) {
                String verb = HTTP_METHOD.get(mapping.name());
                if (verb != null) {
                    verbs.add(verb);
                }
                mapping.values("method").stream().filter(VariableElement.class::isInstance)
                        .map(VariableElement.class::cast).map(value -> value.getSimpleName().toString().toLowerCase(Locale.ROOT))
                        .forEach(verbs::add);
            }
            return verbs;
        }
    }

    Optional<Handler> handler(ExecutableElement method) {
        return handlers.computeIfAbsent(method, this::resolve);
    }

    private Optional<Handler> resolve(ExecutableElement method) {
        List<ExecutableElement> declarations = new ArrayList<>();
        declarations.add(method);
        hierarchy.stream().filter(type -> !type.equals(owner))
                .flatMap(type -> ElementFilter.methodsIn(type.getEnclosedElements()).stream())
                .filter(candidate -> unit.elements().overrides(method, candidate, owner)).forEach(declarations::add);
        List<SpringAnnotations.Resolved> mappings = firstMappings(declarations);
        if (mappings.isEmpty()) {
            return Optional.empty();
        }
        ExecutableType signature = (ExecutableType) unit.types().asMemberOf((DeclaredType) owner.asType(), method);
        return Optional.of(new Handler(List.copyOf(declarations), signature, mappings));
    }

    Stream<String> paths(Handler handler) {
        // 型側のMappingは、パスを使う規約が有効なときだけ解決する。
        if (prefixes == null) {
            prefixes = declaredPaths(firstMappings(hierarchy));
        }
        List<String> suffixes = declaredPaths(handler.mappings());
        return prefixes.stream().flatMap(prefix -> suffixes.stream().map(suffix -> join(prefix, suffix)));
    }

    /** 正規表現の入れ子や外部設定を含むMappingは、変数の不在を断定できない。 */
    Optional<Set<String>> fixedPathVariables(Handler handler) {
        List<String> candidates = paths(handler).limit(2).toList();
        if (candidates.size() != 1) {
            return Optional.empty();
        }
        String path = candidates.getFirst();
        if (path.contains("${") || path.contains("#{")) {
            return Optional.empty();
        }
        String remaining = SIMPLE_VARIABLE.matcher(path).replaceAll("");
        if (remaining.contains("{") || remaining.contains("}")) {
            return Optional.empty();
        }
        Set<String> variables = new HashSet<>();
        SIMPLE_VARIABLE.matcher(path).results().forEach(match -> variables.add(match.group(1)));
        return Optional.of(variables);
    }

    private static String join(String prefix, String suffix) {
        String path = REPEATED_SLASHES.matcher("/" + prefix + "/" + suffix).replaceAll("/");
        return path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    private List<SpringAnnotations.Resolved> firstMappings(Collection<? extends Element> declarations) {
        return declarations.stream().map(this::mappings).filter(matches -> !matches.isEmpty()).findFirst().orElse(List.of());
    }

    private List<SpringAnnotations.Resolved> mappings(Element element) {
        List<SpringAnnotations.Resolved> result = new ArrayList<>();
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            List<SpringAnnotations.Resolved> request = SpringAnnotations.find(unit.elements(), annotation, REQUEST_MAPPING);
            result.addAll(request.isEmpty() ? SpringAnnotations.find(unit.elements(), annotation, HTTP_METHOD.keySet()) : request);
        }
        return List.copyOf(result);
    }

    private static List<String> declaredPaths(List<SpringAnnotations.Resolved> mappings) {
        Set<String> values = new LinkedHashSet<>();
        for (SpringAnnotations.Resolved mapping : mappings) {
            for (String key : List.of("path", "value")) {
                mapping.values(key).stream().filter(String.class::isInstance).map(String.class::cast).forEach(values::add);
            }
        }
        return values.isEmpty() ? List.of("") : List.copyOf(values);
    }
}
