import groovy.json.JsonSlurper

def report = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/results.sarif"))
assert report.version == "2.1.0"
def runs = report.runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
assert runs.keySet().containsAll(["layered.domain-dependency", "java.no-var"])
assert ["java.no-var", "layered.domain-dependency"].every { runs[it].properties.status == "FAIL" }
["java.no-static-import", "java.unnecessary-qualified-type"].each {
    def run = runs[it]
    assert run.properties.status == "FAIL"
    assert run.results.size() == 1
    def finding = run.results[0]
    def location = finding.locations[0].physicalLocation
    assert finding.properties.waivable && finding.partialFingerprints["harnessFinding/v1"]
    assert location.artifactLocation.uri == "src/test/java/example/OrderFixture.java"
    assert location.region.startLine > 0 && location.region.startColumn > 0
}
assert runs.values().every { it.invocations[0].executionSuccessful }
def inferred = runs["java.no-var"].results
assert inferred.collectEntries { [(it.properties.target): it.locations[0].physicalLocation.artifactLocation.uri] } == [
    "var first": "src/main/java/example/domain/Order.java",
    "var value": "src/test/java/example/OrderFixture.java"
]
assert inferred.every { it.properties.waivable && it.partialFingerprints["harnessFinding/v1"] }
def dependencies = runs["layered.domain-dependency"].results
assert dependencies.any { it.message.text.contains("OrderDao") }
assert dependencies.every { it.locations[0].physicalLocation.artifactLocation.uri == "src/main/java/example/domain/Order.java" }
assert dependencies.every {
    !it.properties.waivable && !it.containsKey("partialFingerprints") && !it.containsKey("suppressions")
}
def console = new File(basedir, "build.log").getText("UTF-8")
assert inferred.every {
    def location = it.locations[0].physicalLocation
    location.region.startLine > 0 && location.region.startColumn > 0 &&
        console.contains("${it.ruleId} ${location.artifactLocation.uri}:${location.region.startLine}:${location.region.startColumn} ")
}
assert dependencies.any {
    def location = it.locations[0].physicalLocation
    location.region?.startLine > 0 && !location.region.startColumn &&
        console.contains("${it.ruleId} ${location.artifactLocation.uri}:${location.region.startLine} ")
}
assert dependencies.any {
    def location = it.locations[0].physicalLocation
    !location.region && console.contains("${it.ruleId} ${location.artifactLocation.uri} ")
}
return true
