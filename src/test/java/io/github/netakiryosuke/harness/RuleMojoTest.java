package io.github.netakiryosuke.harness;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

class RuleMojoTest {
    @Test
    void numbersReportsAcrossExecutionsOnlyForTheSameOutputAndBuild() {
        Path build = Path.of("target");
        Path reports = build.resolve(Reports.DIRECTORY);
        Map<String, Object> context = new HashMap<>();
        CheckMojo first = new CheckMojo();
        first.setPluginContext(context);
        CheckMojo second = new CheckMojo();
        second.setPluginContext(context);
        Assertions.assertEquals(reports.resolve("results.sarif"), first.nextReport(build, "results"));
        Assertions.assertEquals(reports.resolve("results-2.sarif"), second.nextReport(build, "results"));
        Assertions.assertEquals(reports.resolve("sql.sarif"), second.nextReport(build, "sql"));
        Assertions.assertEquals(reports.resolve("openapi.sarif"), second.nextReport(build, "openapi"));
        second.setPluginContext(new HashMap<>());
        Assertions.assertEquals(reports.resolve("results.sarif"), second.nextReport(build, "results"));
    }
}
