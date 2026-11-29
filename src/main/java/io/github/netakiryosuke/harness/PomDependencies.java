package io.github.netakiryosuke.harness;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class PomDependencies {
    private static final String MAVEN = "http://maven.apache.org/POM/4.0.0";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^{}]+)}");
    private static final List<String> COORDINATES = List.of("groupId", "artifactId", "type", "classifier", "version");
    private final Map<String, String> versions = new TreeMap<>();
    private final Map<String, String> options = new TreeMap<>();
    private final String dependencyContext;

    private PomDependencies() {
        dependencyContext = null;
    }

    static PomDependencies absent() {
        return new PomDependencies();
    }

    private PomDependencies(Document doc) {
        Element project = doc.getDocumentElement();
        if (!MAVEN.equals(project.getNamespaceURI()) || !"project".equals(project.getLocalName())) {
            throw new IllegalArgumentException("Maven POM 4.0.0の名前空間が必要です");
        }
        Element dependencies = child(project, "dependencies");
        Element properties = child(project, "properties");
        TreeSet<String> versionProperties = new TreeSet<>();
        if (dependencies != null) {
            for (Element dependency : children(dependencies)) {
                if (!named(dependency, "dependency")) {
                    throw new IllegalArgumentException("未知のdependencies子要素");
                }
                String version = value(dependency, "version", "(managed)");
                Matcher match = PROPERTY.matcher(version);
                if (match.matches()) {
                    String key = match.group(1);
                    versionProperties.add(key);
                    version = value(properties, key, null);
                }
                String coordinate = String.join(":", value(dependency, "groupId", null),
                        value(dependency, "artifactId", null), value(dependency, "type", "jar"),
                        value(dependency, "classifier", ""));
                if (coordinate.contains("${") || version.contains("${") || versions.put(coordinate, version) != null) {
                    throw new IllegalArgumentException("重複または解決不能な直接依存: " + coordinate);
                }
                for (String key : COORDINATES) {
                    Element field = child(dependency, key);
                    if (field != null) {
                        dependency.removeChild(field);
                    }
                }
                options.put(coordinate, canonical(dependency));
            }
            project.removeChild(dependencies);
        }
        // 親・BOM・プロファイルが変わったときは、未解決の版を同一だと判定できない。
        StringBuilder context = new StringBuilder();
        for (String name : List.of("parent", "dependencyManagement", "profiles")) {
            Element element = child(project, name);
            if (element != null) {
                token(context, canonical(element));
            }
        }
        TreeSet<String> requiredProperties = new TreeSet<>();
        collectProperties(context.toString(), requiredProperties);
        options.values().forEach(value -> collectProperties(value, requiredProperties));
        String model = canonical(project);
        versionProperties.stream().filter(key -> model.contains("${" + key + "}")).forEach(requiredProperties::add);
        TreeMap<String, String> shared = new TreeMap<>();
        TreeSet<String> visited = new TreeSet<>();
        while (!requiredProperties.isEmpty()) {
            String key = requiredProperties.pollFirst();
            if (visited.add(key)) {
                Element property = child(properties, key);
                if (property != null) {
                    String value = canonical(property);
                    shared.put(key, value);
                    collectProperties(value, requiredProperties);
                }
            }
        }
        shared.forEach((key, value) -> { token(context, key); token(context, value); });
        dependencyContext = context.toString();
    }

    private static void collectProperties(String text, java.util.Set<String> keys) {
        PROPERTY.matcher(text).results().forEach(match -> keys.add(match.group(1)));
    }

    static PomDependencies read(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return new PomDependencies(factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)));
    }

    List<CheckResult.Finding> changesTo(String file, PomDependencies after) {
        if (dependencyContext != null && after.dependencyContext != null && !dependencyContext.equals(after.dependencyContext)) {
            throw new IllegalArgumentException(file + ": 親・BOM・プロファイル・共有プロパティを含む依存解決の確認が必要です");
        }
        List<CheckResult.Finding> changes = new ArrayList<>();
        TreeSet<String> keys = new TreeSet<>(versions.keySet());
        keys.addAll(after.versions.keySet());
        for (String key : keys) {
            String before = versions.get(key);
            String next = after.versions.get(key);
            if (before != null && next != null && !options.get(key).equals(after.options.get(key))) {
                throw new IllegalArgumentException(file + ": scope、exclusions等が変更されました: " + key);
            }
            if (!java.util.Objects.equals(before, next)) {
                String target = key + " "
                        + (before == null ? "(追加前)" : before) + " → " + (next == null ? "(削除)" : next);
                changes.add(new CheckResult.Finding(file, 0, 0, target)
                        .identifiedBy(target, Rule.DEPENDENCIES.fingerprint(file, key, before, next,
                                options.get(key), after.options.get(key), dependencyContext, after.dependencyContext)));
            }
        }
        return changes;
    }

    private static List<Element> children(Element element) {
        List<Element> list = new ArrayList<>();
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                list.add(child);
            }
        }
        return list;
    }

    private static boolean named(Element element, String name) {
        return MAVEN.equals(element.getNamespaceURI()) && name.equals(element.getLocalName());
    }

    private static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        List<Element> matches = children(parent).stream().filter(e -> named(e, name)).toList();
        if (matches.size() > 1) {
            throw new IllegalArgumentException("POM要素の重複: " + name);
        }
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private static String value(Element parent, String name, String fallback) {
        Element field = child(parent, name);
        if (field == null && fallback != null) {
            return fallback;
        }
        if (field == null || !children(field).isEmpty() || field.getTextContent().isBlank()) {
            throw new IllegalArgumentException("POMの値を解決できません: " + name);
        }
        return field.getTextContent().strip();
    }

    private static String canonical(Element element) {
        StringBuilder out = new StringBuilder();
        token(out, element.getNamespaceURI());
        token(out, element.getLocalName());
        TreeMap<String, String> attributes = new TreeMap<>();
        for (int i = 0; i < element.getAttributes().getLength(); i++) {
            Node a = element.getAttributes().item(i);
            if (!XMLConstants.XMLNS_ATTRIBUTE_NS_URI.equals(a.getNamespaceURI())) {
                attributes.put(a.getNodeName(), a.getNodeValue());
            }
        }
        attributes.forEach((key, value) -> { token(out, key); token(out, value); });
        out.append('|');
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                token(out, canonical(child));
            } else if ((n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE)
                    && !n.getTextContent().isBlank()) {
                token(out, n.getTextContent().strip());
            }
        }
        return out.toString();
    }

    private static void token(StringBuilder out, String text) {
        String value = java.util.Objects.toString(text, "");
        out.append(value.length()).append(':').append(value);
    }
}
