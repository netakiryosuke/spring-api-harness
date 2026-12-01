import groovy.json.JsonSlurper

def runs = { module ->
    def report = new File(basedir, module + "/target/spring-api-harness/results.sarif")
    new JsonSlurper().parse(report).runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
}
assert runs(".").values().every { it.properties.status == "SKIPPED" }
["orders", "billing"].each { module ->
    def checks = runs(module)
    assert checks.keySet() == ["layered.domain-dependency", "java.no-var"] as Set
    assert checks["java.no-var"].properties.status == "PASS"
    def domain = checks["layered.domain-dependency"]
    assert domain.properties.status == "PASS"
    assert domain.properties.approvalModule == module
    assert domain.results.isEmpty()
}
return true
