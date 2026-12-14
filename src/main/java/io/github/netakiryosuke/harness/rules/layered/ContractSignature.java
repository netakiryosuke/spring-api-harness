package io.github.netakiryosuke.harness.rules.layered;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaType;
import com.tngtech.archunit.core.domain.JavaTypeVariable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** DTO・Commandの承認は、行番号やメソッド本体に依存せず、宣言した契約の変更で失効させる。 */
final class ContractSignature {
    static String of(JavaClass type) {
        List<String> parts = new ArrayList<>();
        parts.add("type " + type.getModifiers().stream().sorted().toList() + " " + parameters(type.getTypeParameters()));
        type.getSuperclass().ifPresent(parent -> parts.add("extends " + parent.getName()));
        type.getInterfaces().stream().map(JavaType::getName).sorted().forEach(name -> parts.add("implements " + name));
        type.getFields().stream().filter(field -> !field.getModifiers().contains(JavaModifier.SYNTHETIC))
                .map(field -> "field " + field.getModifiers().stream().sorted().toList()
                        + " " + field.getName() + " " + field.getType().getName())
                .sorted().forEach(parts::add);
        Stream.concat(type.getConstructors().stream(), type.getMethods().stream())
                .filter(member -> !member.getModifiers().contains(JavaModifier.SYNTHETIC))
                .map(ContractSignature::signature).sorted().forEach(parts::add);
        return String.join("\n", parts);
    }

    private static String signature(JavaCodeUnit member) {
        return "method " + member.getModifiers().stream().sorted().toList() + " " + parameters(member.getTypeParameters())
                + " " + member.getName() + member.getParameterTypes().stream().map(JavaType::getName).toList()
                + " " + member.getReturnType().getName()
                + " throws " + member.getExceptionTypes().stream().map(JavaType::getName).sorted().toList();
    }

    private static List<String> parameters(List<? extends JavaTypeVariable<?>> variables) {
        return variables.stream().map(variable -> variable.getName() + " extends "
                + variable.getUpperBounds().stream().map(JavaType::getName).toList()).toList();
    }

    private ContractSignature() {}
}
