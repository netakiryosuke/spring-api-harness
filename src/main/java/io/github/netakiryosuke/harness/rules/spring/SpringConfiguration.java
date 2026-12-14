package io.github.netakiryosuke.harness.rules.spring;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleSettings.Key;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class SpringConfiguration {
    static final Key<ProxyMode> PROXY_TARGET_CLASS = new Key<>("spring.proxyTargetClass", SpringConfiguration::proxyValue);
    static final Key<String> CONFIGURATION_DIRECTORY = Key.text("spring.configurationDirectory");
    private static final String CIRCULAR_KEY = "spring.main.allow-circular-references";
    private static final String PROXY_KEY = "spring.aop.proxy-target-class";
    private static final Pattern FILE = Pattern.compile("application(?:-[^/]+)?\\.(?:properties|yaml|yml)");
    private static final Pattern SEPARATOR = Pattern.compile("[#!]---[ \\t\\f]*");

    enum ProxyMode { CLASS, INTERFACE, DEFAULT, UNKNOWN }

    private record ProfileDocument(Path file, List<String> profiles, List<String> platforms) {}

    static CheckResult circularReferences(StaticRuleSet.Inputs inputs, Rule rule) {
        List<CheckResult.Finding> findings = new ArrayList<>();
        try {
            List<Path> files = files(inputs);
            if (files.isEmpty()) {
                return CheckResult.skipped(rule, "Springのapplication設定ファイルがありません");
            }
            for (Path file : files) {
                String relative = inputs.base().relativize(file).toString().replace('\\', '/');
                String content = Files.readString(file).replace("\r\n", "\n");
                int index = 0;
                for (Object document : documents(file, content)) {
                    if (settings(document, CIRCULAR_KEY).stream().anyMatch("true"::equalsIgnoreCase)) {
                        findings.add(finding(rule, relative, content, index));
                    }
                    index++;
                }
            }
            return CheckResult.completed(rule, findings);
        } catch (IOException | RuntimeException failure) {
            return CheckResult.error(rule, failure.toString());
        }
    }

    static ProxyMode proxyMode(StaticRuleSet.Inputs inputs) throws IOException {
        ProxyMode override = inputs.settings().get(PROXY_TARGET_CLASS);
        if (override != null) {
            if (override == ProxyMode.UNKNOWN) {
                throw new IllegalArgumentException("spring.proxyTargetClass には true または false を指定してください");
            }
            return override;
        }
        ProxyMode defaultMode = ProxyMode.DEFAULT;
        Map<ProfileDocument, ProxyMode> profileModes = new LinkedHashMap<>();
        List<Path> ordered = files(inputs).stream().sorted(Comparator.comparing(Path::getParent)
                .thenComparing(file -> file.getFileName().toString().endsWith(".properties")).thenComparing(Path::getFileName)).toList();
        for (Path file : ordered) {
            boolean defaultFile = file.getFileName().toString().startsWith("application.");
            for (Object document : documents(file, Files.readString(file))) {
                for (String value : settings(document, PROXY_KEY)) {
                    ProxyMode mode = proxyValue(value);
                    List<String> profiles = settings(document, "spring.config.activate.on-profile");
                    List<String> platforms = settings(document, "spring.config.activate.on-cloud-platform");
                    if (defaultFile && profiles.isEmpty() && platforms.isEmpty()) {
                        defaultMode = mode;
                    } else {
                        String filename = file.getFileName().toString();
                        Path key = file.resolveSibling(filename.substring(0, filename.lastIndexOf('.')));
                        profileModes.put(new ProfileDocument(key, profiles, platforms), mode);
                    }
                }
            }
        }
        if (defaultMode == ProxyMode.CLASS || profileModes.containsValue(ProxyMode.CLASS)) {
            return ProxyMode.CLASS;
        }
        if (defaultMode != ProxyMode.DEFAULT && profileModes.containsValue(ProxyMode.UNKNOWN)) {
            return ProxyMode.UNKNOWN;
        }
        return defaultMode;
    }

    private static ProxyMode proxyValue(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return ProxyMode.CLASS;
        }
        if ("false".equalsIgnoreCase(value)) {
            return ProxyMode.INTERFACE;
        }
        return ProxyMode.UNKNOWN;
    }

    private static List<Path> files(StaticRuleSet.Inputs inputs) throws IOException {
        Path resources = inputs.base().resolve(inputs.settings().getOrDefault(CONFIGURATION_DIRECTORY, "src/main/resources"));
        if (Files.notExists(resources)) {
            return List.of();
        }
        try (Stream<Path> entries = Files.walk(resources)) {
            return entries.filter(Files::isRegularFile).filter(path -> FILE.matcher(path.getFileName().toString()).matches())
                    .sorted().toList();
        }
    }

    private static Iterable<Object> documents(Path file, String content) throws IOException {
        if (file.getFileName().toString().endsWith(".properties")) {
            List<Object> documents = new ArrayList<>();
            for (StringBuilder part : propertyDocuments(content)) {
                Properties properties = new Properties();
                properties.load(new StringReader(part.toString()));
                documents.add(properties);
            }
            return documents;
        }
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setAllowRecursiveKeys(false);
        return new Yaml(new SafeConstructor(options)).loadAll(content);
    }

    private static List<StringBuilder> propertyDocuments(String content) {
        List<StringBuilder> documents = new ArrayList<>();
        StringBuilder document = new StringBuilder();
        boolean hasProperties = false;
        boolean continued = false;
        char previousComment = 0;
        for (String line : content.lines().toList()) {
            String stripped = line.stripLeading();
            char prefix = stripped.isEmpty() ? 0 : stripped.charAt(0);
            boolean comment = !continued && (prefix == '#' || prefix == '!');
            if (comment && prefix != previousComment && SEPARATOR.matcher(line).matches()) {
                if (hasProperties) {
                    documents.add(document);
                }
                document = new StringBuilder();
                hasProperties = false;
                continue;
            }
            if (comment && !hasProperties && !documents.isEmpty()) {
                // A comment immediately after a separator belongs to the preceding Boot document.
                document = documents.removeLast().append(document);
                hasProperties = true;
            }
            document.append(line).append('\n');
            if ((!comment && !stripped.isEmpty()) || continued) {
                hasProperties = true;
                previousComment = 0;
            } else if (comment) {
                previousComment = prefix;
            }
            int trailing = line.length();
            while (trailing > 0 && line.charAt(trailing - 1) == '\\') {
                trailing--;
            }
            continued = !comment && (line.length() - trailing) % 2 != 0;
        }
        if (hasProperties) {
            documents.add(document);
        }
        return documents;
    }

    private static List<String> settings(Object document, String remainingKey) {
        if (!(document instanceof Map<?, ?> values)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        String target = normalized(remainingKey);
        for (Map.Entry<?, ?> entry : values.entrySet()) {
            if (entry.getKey() instanceof String key) {
                String name = normalized(key);
                if (target.equals(name) && entry.getValue() != null) {
                    result.add(entry.getValue().toString().strip());
                } else if (target.startsWith(name + ".") && !key.isEmpty()) {
                    result.addAll(settings(entry.getValue(), target.substring(name.length() + 1)));
                }
            }
        }
        return result;
    }

    private static String normalized(String key) {
        return key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static CheckResult.Finding finding(Rule rule, String file, String content, int document) {
        String target = CIRCULAR_KEY + " (document " + (document + 1) + ")";
        return new CheckResult.Finding(file, 0, 0, CIRCULAR_KEY + " が有効です")
                .identifiedBy(target, rule.fingerprint(file, target, content));
    }

    private SpringConfiguration() {}
}
