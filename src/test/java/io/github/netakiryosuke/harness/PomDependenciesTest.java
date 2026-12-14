package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.dependencies.PomDependencies;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

class PomDependenciesTest {
    private static PomDependencies model(String properties, String dependencies) throws Exception {
        String xml = "<project xmlns='http://maven.apache.org/POM/4.0.0'>" + properties
                + "<dependencies>" + dependencies + "</dependencies></project>";
        return PomDependencies.read(xml.getBytes(StandardCharsets.UTF_8));
    }

    private static String dependency(String name, String version) {
        return "<dependency><groupId>example</groupId><artifactId>" + name
                + "</artifactId><version>" + version + "</version></dependency>";
    }

    @Test
    void reportsAdditionRemovalAndPropertyVersionChangeIndividually() throws Exception {
        String lib = dependency("shared", "${lib.version}");
        PomDependencies before = model("<properties><lib.version>1</lib.version></properties>", lib + dependency("old", "1"));
        PomDependencies after = model("<properties><lib.version>2</lib.version></properties>", lib + dependency("new", "3"));
        List<CheckResult.Finding> changes = before.changesTo("app/pom.xml", after);
        Assertions.assertEquals(3, changes.size());
        Assertions.assertTrue(changes.stream().allMatch(c -> c.file().equals("app/pom.xml")));
        Assertions.assertTrue(changes.stream().anyMatch(c -> c.message().contains("1 → 2")));
    }

    @Test
    void tracksVersionReferencesOverriddenByProfilesEvenWhenDefaultsMatch() throws Exception {
        String properties = """
                <properties>
                  <primary.version>1</primary.version><secondary.version>1</secondary.version><other>old</other>
                </properties>
                <profiles><profile><id>dev</id><activation><activeByDefault>true</activeByDefault></activation>
                  <properties><secondary.version>2</secondary.version></properties>
                </profile></profiles>
                """;
        String primary = dependency("lib", "${primary.version}");
        String secondary = dependency("lib", "${secondary.version}");
        PomDependencies before = model(properties, primary);
        PomDependencies after = model(properties, secondary);
        List<CheckResult.Finding> changes = before.changesTo("pom.xml", after);
        Assertions.assertEquals(1, changes.size());
        Assertions.assertTrue(changes.getFirst().message().contains("${secondary.version}"));
        Assertions.assertNotEquals(changes.getFirst().fingerprint(),
                before.changesTo("pom.xml", model(properties.replace(">2<", ">3<"), secondary), true)
                        .getFirst().fingerprint());
        Assertions.assertTrue(after.changesTo("pom.xml", model(properties.replace("old", "new"), secondary)).isEmpty());
        Assertions.assertTrue(before.changesTo("pom.xml", model(properties, dependency("lib", "1"))).isEmpty());
    }

    @Test
    void ignoresFormattingAndDependencyOrder() throws Exception {
        String a = dependency("a", "2");
        String b = dependency("b", "3");
        Assertions.assertTrue(model("", a + b).changesTo("pom.xml", model("", "\n" + b + "  " + a)).isEmpty());
    }

    @Test
    void failsWhenSharedPropertyAlsoChangesPluginOrScope() throws Exception {
        String extra = "<build><finalName>${v}</finalName></build>";
        PomDependencies before = model("<properties><v>1</v></properties>" + extra, dependency("a", "${v}"));
        PomDependencies after = model("<properties><v>2</v></properties>" + extra, dependency("a", "${v}"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> before.changesTo("pom.xml", after));

        String original = dependency("a", "1");
        PomDependencies normal = model("", original);
        PomDependencies testScope = model("", original.replace("</dependency>", "<scope>test</scope></dependency>"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> normal.changesTo("pom.xml", testScope));
    }

    @Test
    void comparesNewAndRemovedPomsAndIgnoresUnrelatedMetadata() throws Exception {
        PomDependencies before = model("<description>Hello</description>", dependency("lib", "1"));
        PomDependencies edited = model("<description>Updated</description>", dependency("lib", "1"));
        Assertions.assertEquals(0, before.changesTo("pom.xml", edited).size());
        Assertions.assertEquals(1, PomDependencies.absent().changesTo("module/pom.xml", before).size());
        Assertions.assertEquals(1, before.changesTo("module/pom.xml", PomDependencies.absent()).size());
    }

    @Test
    void rechecksManagedAdditionWhenTheNewModulesParentVersionChanges() throws Exception {
        String parent = "<parent><groupId>example</groupId><artifactId>parent</artifactId><version>1</version></parent>";
        String managed = "<dependency><groupId>example</groupId><artifactId>lib</artifactId></dependency>";
        CheckResult.Finding first = PomDependencies.absent().changesTo("app/pom.xml", model(parent, managed)).getFirst();
        CheckResult.Finding next = PomDependencies.absent().changesTo("app/pom.xml",
                model(parent.replace(">1<", ">2<"), managed)).getFirst();
        Assertions.assertNotEquals(first.fingerprint(), next.fingerprint());
    }

    @Test
    void tracksProjectCoordinatesUsedByAnImportedBom() throws Exception {
        String bom = """
                <dependencyManagement><dependencies><dependency>
                  <groupId>example</groupId><artifactId>bom</artifactId><version>${bom.version}</version>
                  <type>pom</type><scope>import</scope>
                </dependency></dependencies></dependencyManagement>
                <properties><bom.version>${project.version}</bom.version></properties>
                """;
        String managed = "<dependency><groupId>example</groupId><artifactId>lib</artifactId></dependency>";
        PomDependencies first = model("<version>1</version>" + bom, managed);
        PomDependencies next = model("<version>2</version>" + bom, managed);
        Assertions.assertThrows(IllegalArgumentException.class, () -> first.changesTo("pom.xml", next));
        Assertions.assertNotEquals(PomDependencies.absent().changesTo("pom.xml", first).getFirst().fingerprint(),
                PomDependencies.absent().changesTo("pom.xml", next).getFirst().fingerprint());
        Assertions.assertThrows(IllegalArgumentException.class, () -> model(bom, managed));
        Assertions.assertThrows(IllegalArgumentException.class, () -> model(bom.replace("${project.version}", "${env.BOM}"), managed));

        String parent = "<parent><groupId>example</groupId><artifactId>parent</artifactId><version>1</version></parent>";
        Assertions.assertTrue(model(parent + bom, managed).changesTo("pom.xml", model(parent + bom, managed)).isEmpty());
        String fixed = dependency("lib", "5");
        Assertions.assertTrue(model("<version>1</version>", fixed).changesTo("pom.xml", model("<version>2</version>", fixed)).isEmpty());
        String direct = dependency("lib", "${project.version}");
        Assertions.assertEquals("example:lib:jar: 1 → 2", model("<version>1</version>", direct)
                .changesTo("pom.xml", model("<version>2</version>", direct)).getFirst().target());
    }

    @Test
    void rejectsAddedAndRemovedPomsWithProfileDependencies() throws Exception {
        String profile = """
                <profiles><profile><id>dev</id><activation><activeByDefault>true</activeByDefault></activation>
                <dependencies>%s</dependencies></profile></profiles>
                """;
        PomDependencies withDependency = model(profile.formatted(dependency("lib", "2")), "");
        Assertions.assertThrows(IllegalArgumentException.class, () -> PomDependencies.absent().changesTo("pom.xml", withDependency));
        Assertions.assertThrows(IllegalArgumentException.class, () -> withDependency.changesTo("pom.xml", PomDependencies.absent()));
        Assertions.assertTrue(withDependency.changesTo("pom.xml", withDependency).isEmpty());
        Assertions.assertTrue(PomDependencies.absent().changesTo("pom.xml", model(profile.formatted(""), "")).isEmpty());
    }

    @Test
    void reorderingDependencyOptionsAndExclusionsPreservesTheApproval() throws Exception {
        String first = "<exclusion><groupId>example</groupId><artifactId>a</artifactId></exclusion>";
        String second = first.replace(">a<", ">b<");
        String scope = "<scope>test</scope>";
        String optional = "<optional>true</optional>";
        String prefix = "<dependency><groupId>example</groupId><artifactId>lib</artifactId><version>1</version>";
        PomDependencies original = model("", prefix + scope + optional + "<exclusions>" + first + second + "</exclusions></dependency>");
        String reordered = prefix + "<exclusions>" + second + first + "</exclusions>" + optional + scope + "</dependency>";
        PomDependencies equivalent = model("", reordered);
        Assertions.assertTrue(original.changesTo("pom.xml", equivalent).isEmpty());
        Assertions.assertEquals(PomDependencies.absent().changesTo("pom.xml", original).getFirst().fingerprint(),
                PomDependencies.absent().changesTo("pom.xml", equivalent).getFirst().fingerprint());
        Assertions.assertThrows(IllegalArgumentException.class, () -> original.changesTo("pom.xml", model("", reordered.replace(">a<", ">c<"))));
    }

    @Test
    void preservesBomImportOrderInDependencyManagement() throws Exception {
        String management = "<dependencyManagement><dependencies>%s</dependencies></dependencyManagement>";
        String bom = "<dependency><groupId>example</groupId><artifactId>%s</artifactId>"
                + "<version>1</version><type>pom</type><scope>import</scope></dependency>";
        String a = bom.formatted("a");
        String b = bom.formatted("b");
        PomDependencies first = model(management.formatted(a + b), "");
        PomDependencies second = model(management.formatted(b + a), "");
        Assertions.assertThrows(IllegalArgumentException.class, () -> first.changesTo("pom.xml", second));
    }

    @Test
    void rejectsDuplicateOrUnresolvedDeclarations() {
        String a = dependency("a", "1");
        Assertions.assertThrows(IllegalArgumentException.class, () -> model("", a + a));
        Assertions.assertThrows(IllegalArgumentException.class, () -> model("", dependency("a", "${missing}")));
    }
}
