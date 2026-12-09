import groovy.json.JsonSlurper

def report = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/results.sarif"))
assert report.version == "2.1.0"
def runs = report.runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
assert runs.keySet().containsAll(["layered.domain-dependency", "java.no-var"])
assert ["java.no-var", "java.no-static-import", "java.unnecessary-qualified-type", "layered.domain-dependency"].every {
    runs[it].properties.status == "PASS"
}
assert runs.values().every { it.properties.status in ["PASS", "SKIPPED"] && it.invocations[0].executionSuccessful }
assert runs.values().every { it.results.isEmpty() }
new java.util.zip.ZipFile(new File(basedir, "target/spring-boot-1.jar")).withCloseable { jar ->
    def names = jar.entries()*.name
    assert names.any { it.startsWith("BOOT-INF/lib/spring-boot-") }
    assert !names.any { it =~ /BOOT-INF\/lib\/(archunit|checkstyle|spring-api-harness)/ }
}
assert ["java.optional-usage", "ddd.domain-model", "spring.constructor-injection"].every {
    runs[it].properties.status == "PASS"
}
assert runs["testing.no-inject-mocks"].properties.status == "SKIPPED"
def maven = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/maven.sarif"))
def buildRules = maven.runs.collectEntries { [(it.tool.driver.rules[0].id): it.properties.status] }
assert buildRules == ["maven.managed-versions": "PASS", "maven.plugin-versions": "PASS", "maven.version-properties": "SKIPPED"]
return true
