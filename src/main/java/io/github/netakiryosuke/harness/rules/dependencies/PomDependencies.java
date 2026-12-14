package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.CheckResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class PomDependencies {
    private static final String MAVEN = "http://maven.apache.org/POM/4.0.0";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^{}]+)}");
    private static final List<String> COORDINATES = List.of("groupId", "artifactId", "type", "classifier", "version");
    private static final Set<String> PROJECT_COORDINATES = Set.of("groupId", "artifactId", "version");
    private final Map<String, String> versions = new TreeMap<>();
    private final Map<String, String> options = new TreeMap<>();
    private final String dependencyContext;
    private final boolean hasProfileDependencies;

    private PomDependencies() {
        dependencyContext = null;
        hasProfileDependencies = false;
    }

    public static PomDependencies absent() {
        return new PomDependencies();
    }

    private PomDependencies(Document doc, boolean resolveDirect) {
        Element project = doc.getDocumentElement();
        if (!MAVEN.equals(project.getNamespaceURI()) || !"project".equals(project.getLocalName())) {
            throw new IllegalArgumentException("Maven POM 4.0.0の名前空間が必要です");
        }
        TreeSet<String> versionProperties = new TreeSet<>();
        TreeSet<String> dependencyProperties = new TreeSet<>();
        readDependencies(project, resolveDirect, versionProperties, dependencyProperties);
        // 親・BOM・プロファイルが変わったときは、未解決の版を同一だと判定できない。
        StringBuilder context = new StringBuilder();
        for (String name : List.of("parent", "dependencyManagement", "profiles")) {
            Element element = child(project, name);
            if (element != null) {
                String xml = canonical(element);
                token(context, xml);
                if (!name.equals("profiles")) {
                    collectProperties(xml, dependencyProperties);
                }
            }
        }
        Element profiles = child(project, "profiles");
        boolean profileDependencies = false;
        if (profiles != null) {
            for (Element profile : children(profiles)) {
                for (String name : List.of("dependencies", "dependencyManagement")) {
                    Element section = child(profile, name);
                    if (section != null) {
                        collectProperties(canonical(section), dependencyProperties);
                        if (name.equals("dependencies") && !children(section).isEmpty()) {
                            profileDependencies = true;
                        }
                    }
                }
            }
        }
        hasProfileDependencies = profileDependencies;
        TreeMap<String, String> shared = new TreeMap<>();
        trackProperties(project, dependencyProperties, shared, resolveDirect);

        // ビルド専用のプロファイルにも式は現れる。依存に使う値だけを上で必須とする。
        TreeSet<String> referencedProperties = new TreeSet<>();
        collectProperties(context.toString(), referencedProperties);
        String model = canonical(project);
        versionProperties.stream().filter(key -> model.contains("${" + key + "}")).forEach(referencedProperties::add);
        trackProperties(project, referencedProperties, shared, false);
        shared.forEach((key, value) -> { token(context, key); token(context, value); });
        dependencyContext = context.toString();
    }

    private void readDependencies(Element project, boolean resolveDirect, Set<String> versionProperties,
                                  Set<String> dependencyProperties) {
        Element dependencies = child(project, "dependencies");
        if (dependencies == null) {
            return;
        }
        for (Element dependency : children(dependencies)) {
            String coordinate = resolveDirect ? readDirectVersion(project, dependency) : null;
            for (Element field : children(dependency)) {
                if (named(field, "version")) {
                    Matcher property = PROPERTY.matcher(field.getTextContent().strip());
                    if (property.matches()) {
                        versionProperties.add(property.group(1));
                    }
                }
                if (MAVEN.equals(field.getNamespaceURI()) && COORDINATES.contains(field.getLocalName())) {
                    dependency.removeChild(field);
                }
            }
            String dependencyOptions = canonical(dependency, true);
            collectProperties(dependencyOptions, dependencyProperties);
            if (coordinate != null) {
                options.put(coordinate, dependencyOptions);
            }
        }
        project.removeChild(dependencies);
    }

    private String readDirectVersion(Element project, Element dependency) {
        if (!named(dependency, "dependency")) {
            throw new IllegalArgumentException("未知のdependencies子要素");
        }
        String declaration = value(dependency, "version", "(managed)");
        Matcher property = PROPERTY.matcher(declaration);
        String key = property.matches() ? property.group(1) : null;
        String version = key == null ? declaration : scalar(propertyField(project, key), key);
        String coordinate = String.join(":", value(dependency, "groupId", null),
                value(dependency, "artifactId", null), value(dependency, "type", "jar"),
                value(dependency, "classifier", ""));
        if (coordinate.contains("${") || version.contains("${") || versions.containsKey(coordinate)) {
            throw new IllegalArgumentException("重複または解決不能な直接依存: " + coordinate);
        }
        // 既定値が等しくても、プロファイルが上書きするプロパティへの参照変更は実効版を変え得る。
        versions.put(coordinate, key != null && overriddenInProfile(project, key, version)
                ? declaration + " (既定値 " + version + ")" : version);
        return coordinate;
    }

    private static boolean overriddenInProfile(Element project, String key, String version) {
        Element profiles = child(project, "profiles");
        if (profiles != null) {
            for (Element profile : children(profiles)) {
                Element override = child(child(profile, "properties"), key);
                if (override != null && !version.equals(override.getTextContent().strip())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void trackProperties(Element project, TreeSet<String> pending, Map<String, String> shared,
                                        boolean requireValue) {
        while (!pending.isEmpty()) {
            String key = pending.pollFirst();
            if (shared.containsKey(key)) {
                continue;
            }
            Element field = propertyField(project, key);
            if (field == null) {
                if (requireValue) {
                    throw new IllegalArgumentException("依存解決に使用するプロパティをPOMから確定できません: " + key);
                }
                continue;
            }
            String value = canonical(field);
            shared.put(key, value);
            collectProperties(value, pending);
        }
    }

    static Element propertyField(Element project, String key) {
        if (!key.startsWith("project.") && !key.startsWith("pom.")) {
            return child(child(project, "properties"), key);
        }
        String field = key.substring(key.indexOf('.') + 1);
        boolean fromParent = field.startsWith("parent.");
        String name = fromParent ? field.substring("parent.".length()) : field;
        if (!PROJECT_COORDINATES.contains(name)) {
            return null;
        }
        Element parent = child(project, "parent");
        Element value = child(fromParent ? parent : project, name);
        return !fromParent && value == null && !name.equals("artifactId") ? child(parent, name) : value;
    }

    static void collectProperties(String text, java.util.Set<String> keys) {
        PROPERTY.matcher(text).results().forEach(match -> keys.add(match.group(1)));
    }

    public static PomDependencies read(byte[] bytes) throws Exception {
        return read(bytes, true);
    }

    /** ビルド変更だけを比較するときは、直接依存の宣言を解決せずに参照先の設定を取得する。 */
    public static PomDependencies read(byte[] bytes, boolean resolveDirect) throws Exception {
        return new PomDependencies(readXml(bytes), resolveDirect);
    }

    static Document readXml(byte[] bytes) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
    }

    public List<CheckResult.Finding> changesTo(String file, PomDependencies after) {
        return changesTo(file, after, false);
    }

    /** 直接依存から確定できない条件が変わった場合は、その内容を別々に承認できるようにする。 */
    public java.util.Optional<CheckResult.Finding> contextChange(String file, PomDependencies after) {
        String before = java.util.Objects.toString(dependencyContext, "");
        String next = java.util.Objects.toString(after.dependencyContext, "");
        if (before.equals(next)) {
            return java.util.Optional.empty();
        }
        String target = "親POM・BOM・プロファイル・共有プロパティによる依存解決条件";
        return java.util.Optional.of(new CheckResult.Finding(file, 0, 0, target + "が変更されました")
                .identifiedBy(target, DependencyRules.BUILD_CHANGE.fingerprint(file, target, before, next)));
    }

    /** 依存解決条件を専用の規約が報告している場合、POMから確定できる直接依存の差分を並行して確認する。 */
    public List<CheckResult.Finding> changesTo(String file, PomDependencies after, boolean contextReviewedSeparately) {
        if ((dependencyContext == null && after.hasProfileDependencies)
                || (after.dependencyContext == null && hasProfileDependencies)) {
            throw new IllegalArgumentException(file + ": 追加・削除するPOMにプロファイル内の直接依存があります");
        }
        if (!contextReviewedSeparately && dependencyContext != null && after.dependencyContext != null
                && !dependencyContext.equals(after.dependencyContext)) {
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
                        .identifiedBy(target, DependencyRules.DIRECT_DEPENDENCIES.fingerprint(file, key, before, next,
                                options.get(key), after.options.get(key), dependencyContext, after.dependencyContext)));
            }
        }
        return changes;
    }

    static List<Element> children(Element element) {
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

    static Element child(Element parent, String name) {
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
        return scalar(field, name);
    }

    private static String scalar(Element field, String name) {
        if (field == null || !children(field).isEmpty() || field.getTextContent().isBlank()) {
            throw new IllegalArgumentException("POMの値を解決できません: " + name);
        }
        return field.getTextContent().strip();
    }

    static String canonical(Element element) {
        return canonical(element, false);
    }

    private static String canonical(Element element, boolean unordered) {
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
        List<String> parts = new ArrayList<>();
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                parts.add(canonical(child, unordered && (named(child, "exclusions") || named(child, "exclusion"))));
            } else if ((n.getNodeType() == Node.TEXT_NODE || n.getNodeType() == Node.CDATA_SECTION_NODE)
                    && !n.getTextContent().isBlank()) {
                parts.add(n.getTextContent().strip());
            }
        }
        if (unordered) {
            parts.sort(String::compareTo);
        }
        parts.forEach(part -> token(out, part));
        return out.toString();
    }

    private static void token(StringBuilder out, String text) {
        String value = java.util.Objects.toString(text, "");
        out.append(value.length()).append(':').append(value);
    }
}
