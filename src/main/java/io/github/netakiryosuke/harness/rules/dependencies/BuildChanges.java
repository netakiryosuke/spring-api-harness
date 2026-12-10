package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

public final class BuildChanges {
    private static final String HARNESS = "spring-api-harness-maven-plugin";
    private static final Set<String> FILTERS = Set.of("skip", "skipTests", "skipITs", "testFailureIgnore", "includes",
            "excludes", "test", "groups", "excludedGroups", "disabledRules", "resourceRules", "ruleSets", "files",
            "basePackage", "ruleSettings", "sqlDialect");
    private static final Set<String> CHECK_SCOPE_PROPERTIES = Set.of("maven.test.skip", "skipTests", "skipITs",
            "maven.test.failure.ignore", "surefire.skip", "failsafe.skip", "harness.disabledRules");

    private record Key(Rule rule, String subject) {}

    private record OrderedItem(String id, List<String> phases) {
        boolean canSharePhase(OrderedItem other) {
            return phases.stream().anyMatch(phase -> other.phases.stream().anyMatch(candidate ->
                    phase.equals(candidate) || phase.isEmpty() || candidate.isEmpty()
                            || phase.contains("${") || candidate.contains("${")));
        }
    }

    private record Snapshot(Map<Key, String> fields, Map<Key, List<OrderedItem>> executionOrder) {
        Snapshot() {
            this(new LinkedHashMap<>(), new LinkedHashMap<>());
        }
    }

    /** ビルド環境、検査設定、対象範囲をPOM上の項目単位で比較する。 */
    public static Map<Rule, List<CheckResult.Finding>> pomChanges(String file, byte[] before, byte[] after) throws Exception {
        Snapshot previous = snapshot(before);
        Snapshot current = snapshot(after);
        Map<Key, String> old = previous.fields();
        Map<Key, String> next = current.fields();
        Set<Key> keys = new LinkedHashSet<>(old.keySet());
        keys.addAll(next.keySet());
        Map<Rule, List<CheckResult.Finding>> result = new LinkedHashMap<>();
        for (Key key : keys) {
            if (!Objects.equals(old.get(key), next.get(key))) {
                result.computeIfAbsent(key.rule(), ignored -> new ArrayList<>())
                        .add(finding(key.rule(), file, key.subject(), old.get(key), next.get(key)));
            }
        }
        previous.executionOrder().forEach((key, oldOrder) -> {
            List<OrderedItem> newOrder = current.executionOrder().get(key);
            if (newOrder != null && executionOrderChanged(oldOrder, newOrder)) {
                result.computeIfAbsent(key.rule(), ignored -> new ArrayList<>())
                        .add(finding(key.rule(), file, key.subject(), orderValue(oldOrder), orderValue(newOrder)));
            }
        });
        return result;
    }

    private static boolean executionOrderChanged(List<OrderedItem> before, List<OrderedItem> after) {
        Map<String, Integer> positions = new LinkedHashMap<>();
        for (int i = 0; i < after.size(); i++) {
            positions.put(after.get(i).id(), i);
        }
        for (int i = 0; i < before.size(); i++) {
            OrderedItem first = before.get(i);
            Integer firstPosition = positions.get(first.id());
            if (firstPosition == null) {
                continue;
            }
            for (OrderedItem second : before.subList(i + 1, before.size())) {
                Integer secondPosition = positions.get(second.id());
                if (secondPosition != null && secondPosition < firstPosition
                        && (first.canSharePhase(second) || after.get(firstPosition).canSharePhase(after.get(secondPosition)))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String orderValue(List<OrderedItem> order) {
        return order.stream().map(item -> item.id() + "\0" + String.join("\0", item.phases()))
                .collect(Collectors.joining("\1"));
    }

    /** Git差分で検出する保護ファイルの種類を返す。例外台帳は承認内容そのものとして別に扱う。 */
    public static Rule forFile(String path) {
        if (path.equals("mvnw") || path.equals("mvnw.cmd") || path.startsWith(".mvn/wrapper/")
                || path.equals(".mvn/jvm.config") || path.equals(".mvn/extensions.xml")) {
            return DependencyRules.BUILD_CHANGE;
        }
        if (path.equals(".mvn/maven.config")) {
            return DependencyRules.CHECK_SCOPE;
        }
        if (path.startsWith(".github/workflows/") || path.startsWith(".github/actions/")
                || path.equals(".github/CODEOWNERS") || path.equals("action.yml") || path.equals("action.yaml")
                || path.startsWith(".harness/") && !path.equals(".harness/exceptions.json")) {
            return DependencyRules.GATE_CHANGE;
        }
        return null;
    }

    /** ファイルの内容を出力せず、Gitが記録したモードとオブジェクトIDで変更を識別する。 */
    public static CheckResult.Finding fileChange(Rule rule, String path, String before, String after) {
        return finding(rule, path, path, before, after);
    }

    private static CheckResult.Finding finding(Rule rule, String file, String subject, String before, String after) {
        String change = before == null ? "追加" : after == null ? "削除" : "変更";
        return new CheckResult.Finding(file, 0, 0, subject + " の" + change)
                .identifiedBy(subject, rule.fingerprint(file, subject, before, after));
    }

    private static Snapshot snapshot(byte[] bytes) throws Exception {
        Snapshot snapshot = new Snapshot();
        if (bytes == null) {
            return snapshot;
        }
        Element root = PomDependencies.readXml(bytes).getDocumentElement();
        Map<String, Map<String, String>> profileProperties = new TreeMap<>();
        Map<String, Element> rootManagement = managedPlugins(PomDependencies.child(root, "build"));
        collect(snapshot, root, "", rootManagement);
        Element profiles = PomDependencies.child(root, "profiles");
        if (profiles != null) {
            for (Element profile : PomDependencies.children(profiles)) {
                String id = content(PomDependencies.child(profile, "id"));
                String path = "profiles/" + id + "/";
                Map<String, Element> management = new LinkedHashMap<>(rootManagement);
                management.putAll(managedPlugins(PomDependencies.child(profile, "build")));
                collect(snapshot, profile, path, management);
                Element properties = PomDependencies.child(profile, "properties");
                if (properties != null) {
                    for (Element property : PomDependencies.children(properties)) {
                        profileProperties.computeIfAbsent(property.getLocalName(), ignored -> new TreeMap<>())
                                .put(path, PomDependencies.canonical(property));
                    }
                }
            }
        }
        snapshot.fields().replaceAll((key, value) -> withProperties(value, root, profileProperties));
        return snapshot;
    }

    private static String withProperties(String value, Element root, Map<String, Map<String, String>> profiles) {
        Set<String> visited = new LinkedHashSet<>();
        TreeSet<String> pending = new TreeSet<>();
        PomDependencies.collectProperties(value, pending);
        StringBuilder snapshot = new StringBuilder(value);
        while (!pending.isEmpty()) {
            String name = pending.pollFirst();
            if (!visited.add(name)) {
                continue;
            }
            Element property = PomDependencies.propertyField(root, name);
            if (property != null) {
                addProperty(snapshot, pending, name, PomDependencies.canonical(property));
            }
            profiles.getOrDefault(name, Map.of()).forEach((path, definition) ->
                    addProperty(snapshot, pending, path + name, definition));
        }
        return snapshot.toString();
    }

    private static void addProperty(StringBuilder snapshot, Set<String> pending, String name, String value) {
        snapshot.append(name.length()).append(':').append(name).append(value.length()).append(':').append(value);
        PomDependencies.collectProperties(value, pending);
    }

    private static void collect(Snapshot snapshot, Element model, String prefix, Map<String, Element> managed) {
        Map<Key, String> values = snapshot.fields();
        String packaging = content(PomDependencies.child(model, "packaging"));
        if (!packaging.isEmpty() && !packaging.equals("jar")) {
            values.put(new Key(DependencyRules.CHECK_SCOPE, prefix + "packaging"), packaging);
        }
        addSection(values, DependencyRules.CHECK_SCOPE, model, "modules", prefix);
        if (prefix.isEmpty()) {
            // Profile sections already participate in the dependency context comparison.
            addSection(values, DependencyRules.BUILD_CHANGE, model, "repositories", prefix);
            addSection(values, DependencyRules.BUILD_CHANGE, model, "pluginRepositories", prefix);
        }
        Element properties = PomDependencies.child(model, "properties");
        if (properties != null) {
            for (Element property : PomDependencies.children(properties)) {
                String key = property.getLocalName();
                if (CHECK_SCOPE_PROPERTIES.contains(key) || key.startsWith("harness.skip")) {
                    values.put(new Key(DependencyRules.CHECK_SCOPE, prefix + "properties/" + key), PomDependencies.canonical(property));
                } else if (key.equals("java.version") || key.startsWith("maven.compiler.")
                        || key.equals("spring-boot.version")) {
                    values.put(new Key(DependencyRules.BUILD_CHANGE, prefix + "properties/" + key), PomDependencies.canonical(property));
                } else if (key.startsWith("harness.")) {
                    values.put(new Key(DependencyRules.GATE_CHANGE, prefix + "properties/" + key), PomDependencies.canonical(property));
                }
            }
        }
        Element build = PomDependencies.child(model, "build");
        if (build != null) {
            plugins(snapshot, PomDependencies.child(build, "plugins"), prefix + "build/plugins/", true, managed);
            Element management = PomDependencies.child(build, "pluginManagement");
            if (management != null) {
                plugins(snapshot, PomDependencies.child(management, "plugins"), prefix + "build/pluginManagement/", false, Map.of());
            }
            addSection(values, DependencyRules.BUILD_CHANGE, build, "extensions", prefix + "build/");
            for (String section : List.of("sourceDirectory", "testSourceDirectory", "resources", "testResources")) {
                addSection(values, DependencyRules.CHECK_SCOPE, build, section, prefix + "build/");
            }
        }
    }

    private static void plugins(Snapshot snapshot, Element list, String prefix, boolean ordered, Map<String, Element> managed) {
        if (list == null) {
            return;
        }
        Map<Key, String> values = snapshot.fields();
        List<OrderedItem> pluginOrder = new ArrayList<>();
        for (Element plugin : PomDependencies.children(list)) {
            String artifact = content(PomDependencies.child(plugin, "artifactId"));
            String coordinate = coordinate(plugin);
            String id = prefix + coordinate;
            Rule rule = artifact.equals(HARNESS) ? DependencyRules.GATE_CHANGE : DependencyRules.BUILD_CHANGE;
            for (String section : List.of("version", "extensions", "dependencies", "inherited")) {
                addSection(values, rule, plugin, section, id + "/");
            }
            values.put(new Key(rule, id), coordinate);
            configuration(values, rule, plugin, id + "/");
            Element executions = PomDependencies.child(plugin, "executions");
            Map<String, String> phases = managedPhases(managed.get(coordinate));
            if (executions != null) {
                for (Element execution : PomDependencies.children(executions)) {
                    String executionId = content(PomDependencies.child(execution, "id"));
                    Element phaseElement = PomDependencies.child(execution, "phase");
                    String phase = phaseElement == null ? phases.getOrDefault(effectiveId(executionId), "") : content(phaseElement);
                    snapshot.executionOrder().computeIfAbsent(new Key(rule, id + "/executions/order"),
                            ignored -> new ArrayList<>()).add(new OrderedItem(executionId, List.of(phase)));
                    phases.put(effectiveId(executionId), phase);
                    String path = id + "/executions/" + executionId + "/";
                    for (String section : List.of("phase", "goals", "inherited")) {
                        addSection(values, rule, execution, section, path);
                    }
                    configuration(values, rule, execution, path);
                }
            }
            if (ordered && !phases.isEmpty()) {
                pluginOrder.add(new OrderedItem(coordinate, phases.values().stream().distinct().sorted().toList()));
            }
        }
        if (ordered) {
            snapshot.executionOrder().put(new Key(DependencyRules.BUILD_CHANGE, prefix + "order"), pluginOrder);
        }
    }

    private static Map<String, Element> managedPlugins(Element build) {
        Element plugins = PomDependencies.child(PomDependencies.child(build, "pluginManagement"), "plugins");
        Map<String, Element> managed = new LinkedHashMap<>();
        if (plugins != null) {
            for (Element plugin : PomDependencies.children(plugins)) {
                managed.put(coordinate(plugin), plugin);
            }
        }
        return managed;
    }

    private static Map<String, String> managedPhases(Element plugin) {
        Element executions = PomDependencies.child(plugin, "executions");
        Map<String, String> phases = new LinkedHashMap<>();
        if (executions != null) {
            for (Element execution : PomDependencies.children(executions)) {
                phases.put(effectiveId(content(PomDependencies.child(execution, "id"))), content(PomDependencies.child(execution, "phase")));
            }
        }
        return phases;
    }

    private static String effectiveId(String id) {
        return id.isEmpty() ? "default" : id;
    }

    private static String coordinate(Element plugin) {
        String group = content(PomDependencies.child(plugin, "groupId"));
        return (group.isEmpty() ? "org.apache.maven.plugins" : group) + ":" + content(PomDependencies.child(plugin, "artifactId"));
    }

    private static void configuration(Map<Key, String> values, Rule rule, Element owner, String prefix) {
        Element config = PomDependencies.child(owner, "configuration");
        if (config != null) {
            for (String attribute : List.of("combine.self", "combine.children")) {
                if (config.hasAttribute(attribute)) {
                    values.put(new Key(DependencyRules.CHECK_SCOPE, prefix + "configuration/@" + attribute), config.getAttribute(attribute));
                }
            }
            for (Element entry : PomDependencies.children(config)) {
                String key = entry.getLocalName();
                values.put(new Key(FILTERS.contains(key) ? DependencyRules.CHECK_SCOPE : rule, prefix + "configuration/" + key), PomDependencies.canonical(entry));
            }
        }
    }

    private static void addSection(Map<Key, String> values, Rule rule, Element project, String section, String prefix) {
        Element child = PomDependencies.child(project, section);
        if (child != null) {
            values.put(new Key(rule, prefix + section), PomDependencies.canonical(child));
        }
    }

    private static String content(Element element) {
        return element == null ? "" : element.getTextContent().strip();
    }

    private BuildChanges() {}
}
