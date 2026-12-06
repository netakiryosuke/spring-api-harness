import groovy.json.JsonSlurper

def report = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/results.sarif"))
assert report.version == "2.1.0"
def runs = report.runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
assert runs.keySet().containsAll(["layered.domain-dependency", "java.no-var"])
assert ["java.no-var", "layered.domain-dependency"].every { runs[it].properties.status == "FAIL" }
assert runs.values().every { it.invocations[0].executionSuccessful }
def inferred = runs["java.no-var"].results
assert inferred.collectEntries { [(it.properties.target): it.locations[0].physicalLocation.artifactLocation.uri] } == [
    "var first": "src/main/java/example/domain/Order.java",
    "var value": "src/test/java/example/OrderFixture.java"
]
assert inferred.every { it.properties.waivable && it.partialFingerprints["harnessFinding/v1"] }
assert runs["layered.domain-dependency"].results.any { it.message.text.contains("OrderDao") }
assert runs["layered.domain-dependency"].results.every { it.locations[0].physicalLocation.artifactLocation.uri == "src/main/java/example/domain/Order.java" }
assert runs["layered.domain-dependency"].results.every {
    !it.properties.waivable && !it.containsKey("partialFingerprints") && !it.containsKey("suppressions")
}
return true
