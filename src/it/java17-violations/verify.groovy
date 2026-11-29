import groovy.json.JsonSlurper

def report = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/results.sarif"))
assert report.version == "2.1.0"
def runs = report.runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
assert runs.keySet() == ["checkstyle.AvoidStarImport", "layered.domain-dependency"] as Set
assert runs.values().every { it.properties.status == "FAIL" && it.invocations[0].executionSuccessful }
assert runs["checkstyle.AvoidStarImport"].results.size() == 2
assert runs["layered.domain-dependency"].results.any { it.message.text.contains("OrderDao") }
assert runs.values().every { it.results.every { r -> r.locations[0].physicalLocation.artifactLocation.uri == "src/main/java/example/domain/Order.java" } }
assert runs["checkstyle.AvoidStarImport"].results.every {
    it.properties.waivable && it.partialFingerprints["harnessFinding/v1"] ==~ /[a-f0-9]{64}/
}
assert runs["layered.domain-dependency"].results.every {
    !it.properties.waivable && !it.containsKey("partialFingerprints") && !it.containsKey("suppressions")
}
return true
