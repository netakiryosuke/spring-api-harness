package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildChangesTest {
    @Test
    void buildPolicyDetectsPluginAndScopeChangesWithoutDependingOnWhitespace() throws Exception {
        String before = pom("<version>1</version><configuration><skipTests>false</skipTests></configuration>");
        String after = pom("<version>2</version><configuration><skipTests>true</skipTests></configuration>");
        Map<Rule, List<CheckResult.Finding>> delta = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after));
        assertEquals(1, delta.get(DependencyRules.BUILD_CHANGE).size());
        assertEquals(1, delta.get(DependencyRules.CHECK_SCOPE).size());
        assertTrue(BuildChanges.pomChanges("pom.xml", bytes(before), bytes(before.replace("><", ">\n<"))).isEmpty());
        assertEquals(DependencyRules.GATE_CHANGE, BuildChanges.forFile(".github/workflows/verify.yml"));
        assertNull(BuildChanges.forFile(".harness/exceptions.json"));
    }

    @Test
    void tracksPropertyReferencesInPluginSettingsAndApprovalFingerprints() throws Exception {
        String before = pom("<version>${surefire.version}</version>"
                + "<configuration><skipTests>${tests.disabled}</skipTests></configuration>")
                .replace("<build>", """
                        <properties>
                            <surefire.version>3.5.4</surefire.version>
                            <tests.disabled>${ci.disabled}</tests.disabled>
                            <ci.disabled>false</ci.disabled>
                            <other.version>1</other.version>
                        </properties><build>""");
        String after = before.replace("3.5.4", "3.6.1").replace(">false<", ">true<");
        Map<Rule, List<CheckResult.Finding>> delta = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after));
        assertTrue(delta.get(DependencyRules.BUILD_CHANGE).getFirst().target().endsWith("/version"));
        CheckResult.Finding skip = delta.get(DependencyRules.CHECK_SCOPE).getFirst();
        assertTrue(skip.target().endsWith("/configuration/skipTests"));
        assertNotEquals(skip.fingerprint(), BuildChanges.pomChanges("pom.xml", bytes(before),
                bytes(after.replace(">true<", ">${other.disabled}<"))).get(DependencyRules.CHECK_SCOPE).getFirst().fingerprint());
        assertTrue(BuildChanges.pomChanges("pom.xml", bytes(before), bytes(before.replace(">1<", ">2<"))).isEmpty());
    }

    @Test
    void reportsSourceAndResourceRootsAsScopeChanges() throws Exception {
        String before = pom("").replace("<plugins>", """
                <sourceDirectory>sources</sourceDirectory>
                <testSourceDirectory>tests</testSourceDirectory>
                <resources><resource><directory>assets</directory></resource></resources>
                <testResources><testResource><directory>fixtures</directory></testResource></testResources>
                <plugins>""");
        String after = before.replace("sources</", "src</").replace("tests</", "test</")
                .replace("assets</", "resources</").replace("fixtures</", "test-resources</");
        List<CheckResult.Finding> findings = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after))
                .get(DependencyRules.CHECK_SCOPE);
        assertEquals(Set.of("build/sourceDirectory", "build/testSourceDirectory", "build/resources", "build/testResources"),
                findings.stream().map(CheckResult.Finding::target).collect(Collectors.toSet()));
    }

    @Test
    void reportsPackagingModulesAndConfigurationMerging() throws Exception {
        String before = pom("<configuration><trimStackTrace>false</trimStackTrace></configuration>")
                .replace("<build>", "<packaging>pom</packaging><modules><module>api</module></modules><build>");
        String after = before.replace("<packaging>pom</packaging>", "<packaging>jar</packaging>")
                .replace("<module>api</module>", "<module>web</module>")
                .replace("<configuration>", "<configuration combine.self=\"override\" combine.children=\"append\">");
        List<CheckResult.Finding> findings = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after))
                .get(DependencyRules.CHECK_SCOPE);
        assertEquals(Set.of("packaging", "modules",
                "build/plugins/org.apache.maven.plugins:maven-surefire-plugin/configuration/@combine.self",
                "build/plugins/org.apache.maven.plugins:maven-surefire-plugin/configuration/@combine.children"),
                findings.stream().map(CheckResult.Finding::target).collect(Collectors.toSet()));
    }

    @Test
    void detectsPluginCoordinatePropertiesAndOnlyRelativeExecutionOrderWithinAPhase() throws Exception {
        String first = "<execution><id>create</id><phase>verify</phase></execution>";
        String second = "<execution><id>inspect</id><phase>verify</phase></execution>";
        String separate = "<execution><id>compile</id><phase>compile</phase></execution>";
        String before = pom("<executions>" + first + separate + second + "</executions>")
                .replace("<build>", "<properties><group>example.old</group></properties><build>")
                .replace("<artifactId>", "<groupId>${group}</groupId><artifactId>");
        String after = before.replace("example.old", "example.new").replace(first + separate + second, second + first + separate);
        List<CheckResult.Finding> findings = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after))
                .get(DependencyRules.BUILD_CHANGE);
        String plugin = "build/plugins/${group}:maven-surefire-plugin";
        assertEquals(Set.of(plugin, plugin + "/executions/order"),
                findings.stream().map(CheckResult.Finding::target).collect(Collectors.toSet()));
        assertTrue(BuildChanges.pomChanges("pom.xml", bytes(before),
                bytes(before.replace(first + separate, separate + first))).isEmpty());
    }

    @Test
    void executionWithoutAnExplicitPhaseCanRunInTheSamePhaseAsAnotherExecution() throws Exception {
        String implicit = "<execution><id>implicit</id><goals><goal>test</goal></goals></execution>";
        String explicit = "<execution><id>explicit</id><phase>test</phase><goals><goal>test</goal></goals></execution>";
        String before = pom("<executions>" + implicit + explicit + "</executions>");
        String after = before.replace(implicit + explicit, explicit + implicit);
        List<CheckResult.Finding> findings = BuildChanges.pomChanges("pom.xml", bytes(before), bytes(after))
                .get(DependencyRules.BUILD_CHANGE);
        assertEquals(1, findings.size(), findings.toString());
        assertTrue(findings.getFirst().target().endsWith("/executions/order"));
    }

    private static byte[] bytes(String source) {
        return source.getBytes(StandardCharsets.UTF_8);
    }

    private static String pom(String build) {
        return "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><build><plugins><plugin>"
                + "<artifactId>maven-surefire-plugin</artifactId>" + build + "</plugin></plugins></build></project>";
    }
}
