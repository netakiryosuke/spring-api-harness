package io.github.netakiryosuke.harness;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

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
        assertEquals(3, changes.size());
        assertTrue(changes.stream().allMatch(c -> c.file().equals("app/pom.xml")));
        assertTrue(changes.stream().anyMatch(c -> c.message().contains("1 → 2")));
    }

    @Test
    void ignoresFormattingAndDependencyOrder() throws Exception {
        String a = dependency("a", "2");
        String b = dependency("b", "3");
        assertTrue(model("", a + b).changesTo("pom.xml", model("", "\n" + b + "  " + a)).isEmpty());
    }

    @Test
    void failsWhenSharedPropertyAlsoChangesPluginOrScope() throws Exception {
        String extra = "<build><finalName>${v}</finalName></build>";
        PomDependencies before = model("<properties><v>1</v></properties>" + extra, dependency("a", "${v}"));
        PomDependencies after = model("<properties><v>2</v></properties>" + extra, dependency("a", "${v}"));
        assertThrows(IllegalArgumentException.class, () -> before.changesTo("pom.xml", after));

        String original = dependency("a", "1");
        PomDependencies normal = model("", original);
        PomDependencies testScope = model("", original.replace("</dependency>", "<scope>test</scope></dependency>"));
        assertThrows(IllegalArgumentException.class, () -> normal.changesTo("pom.xml", testScope));
    }

    @Test
    void comparesNewAndRemovedPomsAndIgnoresUnrelatedMetadata() throws Exception {
        PomDependencies before = model("<description>Hello</description>", dependency("lib", "1"));
        PomDependencies edited = model("<description>Updated</description>", dependency("lib", "1"));
        assertEquals(0, before.changesTo("pom.xml", edited).size());
        assertEquals(1, PomDependencies.absent().changesTo("module/pom.xml", before).size());
        assertEquals(1, before.changesTo("module/pom.xml", PomDependencies.absent()).size());
    }

    @Test
    void rechecksManagedAdditionWhenTheNewModulesParentVersionChanges() throws Exception {
        String parent = "<parent><groupId>example</groupId><artifactId>parent</artifactId><version>1</version></parent>";
        String managed = "<dependency><groupId>example</groupId><artifactId>lib</artifactId></dependency>";
        CheckResult.Finding first = PomDependencies.absent().changesTo("app/pom.xml", model(parent, managed)).getFirst();
        CheckResult.Finding next = PomDependencies.absent().changesTo("app/pom.xml",
                model(parent.replace(">1<", ">2<"), managed)).getFirst();
        assertNotEquals(first.fingerprint(), next.fingerprint());
    }

    @Test
    void rejectsDuplicateOrUnresolvedDeclarations() {
        String a = dependency("a", "1");
        assertThrows(IllegalArgumentException.class, () -> model("", a + a));
        assertThrows(IllegalArgumentException.class, () -> model("", dependency("a", "${missing}")));
    }
}
