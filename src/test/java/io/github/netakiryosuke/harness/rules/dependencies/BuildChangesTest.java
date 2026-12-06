package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    private static byte[] bytes(String source) {
        return source.getBytes(StandardCharsets.UTF_8);
    }

    private static String pom(String build) {
        return "<project xmlns=\"http://maven.apache.org/POM/4.0.0\"><build><plugins><plugin>"
                + "<artifactId>maven-surefire-plugin</artifactId>" + build + "</plugin></plugins></build></project>";
    }
}
