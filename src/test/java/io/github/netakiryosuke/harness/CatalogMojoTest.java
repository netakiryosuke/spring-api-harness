package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.RuleExample;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class CatalogMojoTest {
    @Test
    void rendersBothExamplesUnderEachRuleHeading() {
        String catalog = CatalogMojo.render(Approvals.EMPTY);
        for (Rule rule : RuleCatalog.rules()) {
            int heading = catalog.indexOf("\n## " + rule.id() + "\n");
            Assertions.assertTrue(heading >= 0, rule.id());
            int next = catalog.indexOf("\n## ", heading + 1);
            String section = catalog.substring(heading, next < 0 ? catalog.length() : next);
            RuleExample example = rule.example();
            String fence = "\n\n```" + example.language() + "\n";
            Assertions.assertTrue(section.contains("**検出例**" + fence + example.detection().stripTrailing() + "\n```"), rule.id());
            Assertions.assertTrue(section.contains("**準拠例**" + fence + example.compliance().stripTrailing() + "\n```"), rule.id());
        }
    }
}
