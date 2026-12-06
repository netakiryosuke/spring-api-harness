package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;

import java.io.IOException;
import java.io.BufferedReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

final class SpringConfiguration {
    private static final String CIRCULAR_KEY = "spring.main.allow-circular-references";
    private static final Pattern FILE = Pattern.compile("application(?:-[^/]+)?\\.(?:properties|yaml|yml)");

    static CheckResult circularReferences(StaticRuleSet.Inputs inputs, Rule rule) {
        List<CheckResult.Finding> findings = new ArrayList<>();
        Path resources = inputs.base().resolve(inputs.settings().getOrDefault("spring.configurationDirectory", "src/main/resources"));
        if (Files.notExists(resources)) {
            return CheckResult.skipped(rule, "Springの設定ディレクトリがありません");
        }
        try (Stream<Path> entries = Files.walk(resources)) {
            List<Path> files = entries.filter(Files::isRegularFile).filter(path -> FILE.matcher(path.getFileName().toString()).matches())
                    .sorted().toList();
            if (files.isEmpty()) {
                return CheckResult.skipped(rule, "Springのapplication設定ファイルがありません");
            }
            for (Path file : files) {
                String relative = inputs.base().relativize(file).toString().replace('\\', '/');
                if (file.getFileName().toString().endsWith(".properties")) {
                    Properties properties = new Properties();
                    try (BufferedReader reader = Files.newBufferedReader(file)) {
                        properties.load(reader);
                    }
                    if (properties.stringPropertyNames().stream().anyMatch(key -> normalized(key).equals(normalized(CIRCULAR_KEY))
                            && "true".equalsIgnoreCase(properties.getProperty(key).strip()))) {
                        findings.add(finding(rule, relative, Files.readString(file), 0));
                    }
                } else {
                    String content = Files.readString(file);
                    LoaderOptions options = new LoaderOptions();
                    options.setAllowDuplicateKeys(false);
                    options.setAllowRecursiveKeys(false);
                    int index = 0;
                    for (Object document : new Yaml(new SafeConstructor(options)).loadAll(content)) {
                        if (yamlEnabled(document, CIRCULAR_KEY)) {
                            findings.add(finding(rule, relative, content, index));
                        }
                        index++;
                    }
                }
            }
            return CheckResult.completed(rule, findings);
        } catch (IOException | RuntimeException failure) {
            return CheckResult.error(rule, failure.toString());
        }
    }

    private static boolean yamlEnabled(Object document, String remainingKey) {
        if (!(document instanceof Map<?, ?> values)) {
            return false;
        }
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            if (entry.getKey() instanceof String key) {
                String normalized = normalized(key);
                String target = normalized(remainingKey);
                if (target.equals(normalized) && "true".equalsIgnoreCase(String.valueOf(entry.getValue()).strip())) {
                    return true;
                }
                if (target.startsWith(normalized + ".") && !key.isEmpty() && yamlEnabled(entry.getValue(),
                        target.substring(normalized.length() + 1))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String normalized(String key) {
        return key.replace("-", "").replace("_", "").toLowerCase(java.util.Locale.ROOT);
    }

    private static CheckResult.Finding finding(Rule rule, String file, String content, int document) {
        String target = CIRCULAR_KEY + " (document " + (document + 1) + ")";
        return new CheckResult.Finding(file, 0, 0, CIRCULAR_KEY + " が有効です")
                .identifiedBy(target, rule.fingerprint(file, target, content));
    }

    private SpringConfiguration() {}
}
