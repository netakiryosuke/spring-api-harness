import groovy.json.JsonSlurper

def report = new JsonSlurper().parse(new File(basedir, "target/spring-api-harness/results.sarif"))
assert report.version == "2.1.0"
assert report.runs.every { it.properties.executionId == "default" }
def runs = report.runs.collectEntries { [(it.tool.driver.rules[0].id): it] }
assert runs.keySet().containsAll(["layered.domain-dependency", "java.no-var"])
assert ["java.no-var", "layered.domain-dependency"].every { runs[it].properties.status == "PASS" }
assert runs.values().every { it.properties.status in ["PASS", "SKIPPED"] && it.invocations[0].executionSuccessful }
assert runs.values().every { it.results.isEmpty() }
return true
