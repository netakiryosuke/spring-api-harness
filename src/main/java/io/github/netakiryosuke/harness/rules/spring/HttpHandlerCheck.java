package io.github.netakiryosuke.harness.rules.spring;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.Tree;
import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.java.JavaAnalysis;
import io.github.netakiryosuke.harness.rules.java.SourceScanner;
import io.github.netakiryosuke.harness.rules.spring.ControllerMappings.Handler;

import javax.lang.model.element.*;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** 検査する規約ごとに診断を作り、宣言が親にある場合は実装側の型を報告位置にする。 */
final class HttpHandlerCheck extends SourceScanner {
    private static final Set<String> REST = Set.of(ControllerMappings.WEB + "RestController", ControllerMappings.WEB + "ResponseBody");
    private static final Set<String> REQUEST_BODY = Set.of(ControllerMappings.WEB + "RequestBody");
    private static final String PATH_VARIABLE = ControllerMappings.WEB + "PathVariable";
    private static final String JSPECIFY_NULLABLE = "org.jspecify.annotations.Nullable";
    private static final Set<String> PATH_VARIABLES = Set.of(PATH_VARIABLE);
    private static final Set<String> BODY_VALIDATION = Set.of("jakarta.validation.Valid", "javax.validation.Valid",
            "org.springframework.validation.annotation.Validated");

    private final Map<TypeElement, ControllerMappings> controllers;

    HttpHandlerCheck(JavaAnalysis.Unit unit, Rule rule, List<CheckResult.Finding> findings,
                     Map<TypeElement, ControllerMappings> controllers) {
        super(unit, rule, findings);
        this.controllers = controllers;
    }

    @Override
    public Void visitClass(ClassTree node, Void unused) {
        if (currentElement() instanceof TypeElement type && annotated(type, SpringRules.CONTROLLER)) {
            ElementFilter.methodsIn(unit.elements().getAllMembers(type)).stream()
                    .filter(method -> !method.getEnclosingElement().equals(type)
                            && !method.getModifiers().contains(Modifier.ABSTRACT))
                    .forEach(method -> checkHandler(node, method, type));
        }
        return super.visitClass(node, unused);
    }

    @Override
    public Void visitMethod(MethodTree node, Void unused) {
        if (node.getBody() != null && currentElement() instanceof ExecutableElement method
                && method.getEnclosingElement() instanceof TypeElement owner && annotated(owner, SpringRules.CONTROLLER)) {
            checkHandler(node, method, owner);
        }
        return super.visitMethod(node, unused);
    }

    private void checkHandler(Tree node, ExecutableElement method, TypeElement owner) {
        ControllerMappings controller = controllers.computeIfAbsent(owner, type -> new ControllerMappings(unit, type));
        controller.handler(method).ifPresent(handler -> {
            if (rule.equals(SpringRules.METHODS)) {
                Set<String> verbs = handler.verbs();
                if (verbs.size() == 1 && !verbs.contains(method.getSimpleName().toString())) {
                    reportHttp(node, node, method, "HTTPメソッドと一致する名前は " + verbs.iterator().next() + " です");
                }
            } else if (rule.equals(SpringRules.PATH)) {
                Pattern pattern = unit.inputs().settings().get(SpringRules.PATH_PATTERN);
                controller.paths(handler).filter(path -> !path.contains("${") && !pattern.matcher(path).matches())
                        .forEach(path -> reportHttp(node, node, method, "Mappingのパスが命名形式と一致しません: " + path));
            } else if (rule.equals(SpringRules.PATH_VARIABLE)) {
                controller.fixedPathVariables(handler).ifPresent(names -> checkRequiredVariables(node, handler, names));
            } else if (rule.equals(SpringRules.DTO)) {
                if (annotated(owner, REST) || handler.declarations().stream().anyMatch(declaration -> annotated(declaration, REST))
                        || subtype(handler.signature().getReturnType(), "org.springframework.http.HttpEntity")) {
                    checkDtos(node, handler);
                }
            } else if (rule.equals(SpringRules.VALIDATION) || rule.equals(SpringRules.BODY_CONSTRAINTS)) {
                checkInputValidation(node, handler);
            }
        });
    }

    private void checkInputValidation(Tree node, Handler handler) {
        ExecutableElement method = handler.method();
        RequestBodyConstraints constraints = new RequestBodyConstraints(unit);
        for (int i = 0; i < method.getParameters().size(); i++) {
            List<VariableElement> parameters = handler.parameters(i);
            if (handler.signature().getParameterTypes().get(i) instanceof DeclaredType body
                    && parameters.stream().anyMatch(parameter -> annotated(parameter, REQUEST_BODY))) {
                boolean applicationObject = constraints.applicationObject(body);
                if (rule.equals(SpringRules.BODY_CONSTRAINTS) && applicationObject && !constraints.hasConstraint(body)) {
                    reportHttpInput(node, method, i, "Bean Validation制約がないRequestBodyの型: " + body);
                } else if (rule.equals(SpringRules.VALIDATION) && parameters.stream().noneMatch(parameter -> annotated(parameter, BODY_VALIDATION))
                        && (applicationObject ? constraints.hasConstraint(body) : constrained((TypeElement) body.asElement(), new HashSet<>()))) {
                    reportHttpInput(node, method, i, "入力の検証またはパス変数の設定が規約に一致しません");
                }
            }
            if (rule.equals(SpringRules.VALIDATION) && invalidPathVariable(parameters)) {
                reportHttpInput(node, method, i, "入力の検証またはパス変数の設定が規約に一致しません");
            }
        }
    }

    private void reportHttp(Tree declaration, Tree site, ExecutableElement method, String message) {
        report(site, declaration instanceof ClassTree ? method + ": " + message : message);
    }

    private void reportHttpInput(Tree declaration, ExecutableElement method, int index, String message) {
        if (declaration instanceof MethodTree tree) {
            report(tree.getParameters().get(index), message);
        } else {
            reportHttp(declaration, declaration, method,
                    "引数 " + method.getParameters().get(index).getSimpleName() + ": " + message);
        }
    }

    private void checkRequiredVariables(Tree node, Handler handler, Set<String> names) {
        for (int i = 0; i < handler.method().getParameters().size(); i++) {
            AnnotationMirror annotation = handler.parameters(i).stream()
                    .flatMap(parameter -> parameter.getAnnotationMirrors().stream())
                    .filter(candidate -> annotationName(candidate).equals(PATH_VARIABLE)).findFirst().orElse(null);
            if (annotation == null || SpringAnnotations.explicitValues(annotation, "required").contains(false)) {
                continue;
            }
            TypeMirror type = handler.signature().getParameterTypes().get(i);
            VariableElement parameter = handler.method().getParameters().get(i);
            if (subtype(type, "java.util.Optional") || nullable(parameter)) {
                continue;
            }
            Optional<String> explicit = explicitName(annotation);
            if (explicit.isEmpty() && (subtype(type, "java.util.Map") || unit.trees().getPath(parameter) == null)) {
                continue;
            }
            String name = explicit.orElseGet(() -> parameter.getSimpleName().toString());
            if (!names.contains(name)) {
                reportHttpInput(node, handler.method(), i, "必須のPathVariableがMappingのパスにありません: " + name);
            }
        }
    }

    private static boolean nullable(VariableElement parameter) {
        // Springは引数の宣言注釈を単純名で、型の注釈は最上位のJSpecifyだけで判定する。
        return parameter.getAnnotationMirrors().stream().anyMatch(annotation ->
                annotation.getAnnotationType().asElement().getSimpleName().contentEquals("Nullable")
                        && SpringAnnotations.runtimeVisible(annotation))
                || !parameter.asType().getKind().isPrimitive() && parameter.asType().getAnnotationMirrors().stream()
                        .anyMatch(annotation -> annotationName(annotation).equals(JSPECIFY_NULLABLE));
    }

    private boolean invalidPathVariable(List<VariableElement> parameters) {
        return unit.inputs().settings().contains(SpringRules.VARIABLE_PATTERN) && parameters.stream()
                .filter(parameter -> annotated(parameter, PATH_VARIABLES)).findFirst()
                .map(parameter -> !unit.inputs().settings().get(SpringRules.VARIABLE_PATTERN)
                        .matcher(pathVariableName(parameter)).matches()).orElse(false);
    }

    private static String pathVariableName(VariableElement parameter) {
        return parameter.getAnnotationMirrors().stream().filter(annotation -> annotationName(annotation).equals(PATH_VARIABLE))
                .findFirst().flatMap(HttpHandlerCheck::explicitName).orElseGet(() -> parameter.getSimpleName().toString());
    }

    private static Optional<String> explicitName(AnnotationMirror annotation) {
        return List.of("name", "value").stream().flatMap(key -> SpringAnnotations.explicitValues(annotation, key).stream())
                .filter(String.class::isInstance).map(String.class::cast).filter(name -> !name.isBlank()).findFirst();
    }

    private boolean constrained(TypeElement type, Set<TypeElement> visited) {
        if (!visited.add(type)) {
            return false;
        }
        return annotated(type, Set.of("jakarta.validation.Constraint", "javax.validation.Constraint"))
                || type.getEnclosedElements().stream().anyMatch(member -> annotated(member,
                Set.of("jakarta.validation.Constraint", "javax.validation.Constraint", "jakarta.validation.Valid", "javax.validation.Valid")))
                || unit.types().directSupertypes(type.asType()).stream().map(unit.types()::asElement)
                .anyMatch(parent -> parent instanceof TypeElement ancestor && constrained(ancestor, visited));
    }

    private void checkDtos(Tree node, Handler handler) {
        ExecutableElement method = handler.method();
        if (dedicatedDto(handler.signature().getReturnType())) {
            Tree site = node instanceof MethodTree tree ? tree.getReturnType() : node;
            reportHttp(node, site, method, "RESTレスポンスに専用の型を使用しています");
        }
        for (int i = 0; i < method.getParameters().size(); i++) {
            if (dedicatedDto(handler.signature().getParameterTypes().get(i)) && handler.parameters(i).stream()
                    .anyMatch(candidate -> annotated(candidate, REQUEST_BODY))) {
                reportHttpInput(node, method, i, "RESTリクエストボディに専用の型を使用しています");
            }
        }
    }

    private boolean dedicatedDto(TypeMirror type) {
        if (type instanceof javax.lang.model.type.ArrayType array) {
            return dedicatedDto(array.getComponentType());
        }
        if (type instanceof javax.lang.model.type.WildcardType wildcard) {
            return dedicatedDto(wildcard.getExtendsBound());
        }
        if (!(type instanceof DeclaredType declared)) {
            return false;
        }
        Element element = declared.asElement();
        String pkg = unit.elements().getPackageOf(element).getQualifiedName().toString();
        return SpringRules.inLayer(unit, element, "presentation")
                || SpringRules.matchesPackage(pkg, unit.inputs().settings().getOrDefault(SpringRules.REST_DTOS, List.of()))
                || declared.getTypeArguments().stream().anyMatch(this::dedicatedDto);
    }
}
