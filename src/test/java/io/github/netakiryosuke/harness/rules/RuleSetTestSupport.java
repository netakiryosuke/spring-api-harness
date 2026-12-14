package io.github.netakiryosuke.harness.rules;

import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 規約セットごとのテストで使う、独立したサンプルモジュール。 */
public abstract class RuleSetTestSupport {
    @TempDir protected Path base;

    protected final Path annotation(String type, String methods) throws IOException {
        int dot = type.lastIndexOf('.');
        String name = type.substring(dot + 1);
        return file(type.replace('.', '/') + ".java", "package " + type.substring(0, dot)
                + "; @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) public @interface "
                + name + " {" + methods + "}");
    }

    protected final Path file(String path, String source) throws IOException {
        Path file = base.resolve(path);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, source);
    }

    protected final Map<String, CheckResult> run(StaticRuleSet set, List<Path> files, Map<String, String> settings) {
        return run(set, files, settings, List.of());
    }

    protected final Map<String, CheckResult> run(StaticRuleSet set, List<Path> files,
                                                 Map<String, String> settings, List<String> options) {
        return set.evaluate(inputs(files, settings, options), Set.of()).stream()
                .collect(Collectors.toMap(result -> result.rule().id(), result -> result));
    }

    protected final StaticRuleSet.Inputs inputs(List<Path> files, Map<String, String> settings, List<String> options) {
        return new StaticRuleSet.Inputs(base, base.resolve("classes"), List.of(base), files,
                "example", () -> new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                List.of(new StaticRuleSet.SourceSet(files, options))), settings);
    }
}
