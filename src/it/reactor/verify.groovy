import groovy.json.JsonSlurper

def runs = { module ->
    def report = new File(basedir, module + "/target/spring-api-harness/results.sarif")
    def entries = new JsonSlurper().parse(report).runs
    assert entries.collect { it.tool.driver.rules[0].id }.containsAll(["layered.domain-dependency", "java.no-var"])
    entries.collectEntries { [(it.tool.driver.rules[0].id): it] }
}
assert runs(".").values().every { it.properties.status == "SKIPPED" }
["orders", "billing"].each { module ->
    def checks = runs(module)
    assert checks["java.no-var"].properties.status == "PASS"
    assert checks["java.no-static-import"].properties.status == "PASS"
    def domain = checks["layered.domain-dependency"]
    assert domain.properties.status == "PASS"
    assert domain.properties.approvalModule == module
    assert domain.results.isEmpty()
}
return true
