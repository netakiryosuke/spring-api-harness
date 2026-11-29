import groovy.json.JsonSlurper

def runs = { module ->
    def report = new File(basedir, module + "/target/spring-api-harness/results.sarif")
    new JsonSlurper().parse(report).runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
}
assert runs(".").values().every { it.properties.status == "SKIPPED" }
["orders": "WAIVED", "billing": "FAIL"].each { module, status ->
    def checks = runs(module)
    assert checks["layered.domain-dependency"].properties.status == "PASS"
    def imports = checks["checkstyle.AvoidStarImport"]
    assert imports.properties.status == status
    assert imports.properties.approvalModule == module
    assert imports.results.size() == 1
    assert imports.results[0].properties.status == status
}
return true
