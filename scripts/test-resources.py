"""Exercise the optional resource goal using real SQLFluff and Spectral installations."""

import json
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

WRAPPER = Path(__file__).resolve().parents[1] / "mvnw"
PLUGIN = "io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT"
SQL = "sqlfluff.CP01"
ALIAS = "sqlfluff.AL06"
OAS = "spectral.operation-operationId"


def run(project, group, python, spectral, expected):
    result = subprocess.run([WRAPPER, "-B", "-ntp", "-f", project / "pom.xml", "verify",
                             f"-Dharness.python={python}", f"-Dharness.spectralPackage={spectral}"],
                            cwd=project, capture_output=True, text=True)
    success = all(status in {"PASS", "WAIVED", "SKIPPED"} for status in expected.values())
    assert (result.returncode == 0) == success, result.stdout + result.stderr
    path = project / "target" / "spring-api-harness" / f"{group}.sarif"
    report = json.loads(path.read_text(encoding="utf-8"))["runs"]
    actual = {r["tool"]["driver"]["rules"][0]["id"]: r["properties"]["status"] for r in report}
    assert expected == actual, report
    print(f"{group}: {actual}", flush=True)
    return report


def configure(project, group, filename):
    config = f"<resourceSet>{group}</resourceSet><files><file>{filename}</file></files>"
    group_id, artifact_id, version = PLUGIN.split(":")
    (project / "pom.xml").write_text(f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>resource-test</artifactId>
    <version>1</version><packaging>pom</packaging>
    <build><plugins><plugin><groupId>{group_id}</groupId><artifactId>{artifact_id}</artifactId>
    <version>{version}</version><configuration>{config}<sqlDialect>ansi</sqlDialect></configuration>
    <executions><execution><goals><goal>check-resources</goal></goals></execution></executions>
    </plugin></plugins></build></project>""", encoding="utf-8")


def exercise(project, python, spectral):
    def check(group, expected):
        return run(project, group, python, spectral, expected)

    sql = project / "query.sql"
    configure(project, "sql", sql.name)
    sql.write_text("""SELECT accounts.id FROM accounts;
SELECT accounts.id FROM accounts AS accounts;
SELECT buyer.id FROM accounts AS buyer JOIN accounts AS seller ON buyer.id = seller.id;
""", encoding="utf-8")
    check("sql", {SQL: "PASS", ALIAS: "PASS"})
    sql.write_text("select a.id FROM accounts AS a; -- noqa\n", encoding="utf-8")
    report = check("sql", {SQL: "FAIL", ALIAS: "FAIL"})
    for rule_run in report:
        assert rule_run["tool"]["driver"]["rules"][0]["properties"]["waivable"] is False
        finding, = rule_run["results"]
        assert finding["properties"]["waivable"] is False
        assert "partialFingerprints" not in finding and "suppressions" not in finding
    sql.write_text("select ord.id FROM orders AS ord;", encoding="utf-8")
    check("sql", {SQL: "FAIL", ALIAS: "PASS"})
    sql.write_text("SELECT FROM )", encoding="utf-8")
    check("sql", {SQL: "ERROR", ALIAS: "ERROR"})
    spec = project / "api.yaml"
    configure(project, "openapi", spec.name)
    valid = """openapi: 3.0.3
info: {title: Test, version: '1'}
paths:
  /orders:
    get:
      operationId: getOrders
      responses:
        '200': {description: OK}
"""
    spec.write_text(valid, encoding="utf-8")
    check("openapi", {OAS: "PASS"})
    spec.write_text(valid.replace("      operationId: getOrders\n", ""), encoding="utf-8")
    run_with_violation, = check("openapi", {OAS: "FAIL"})
    finding, = run_with_violation["results"]
    entry = dict(module=run_with_violation["properties"]["approvalModule"], ruleId=OAS,
                 file=finding["properties"]["file"], target=finding["properties"]["target"],
                 fingerprint=finding["partialFingerprints"]["harnessFinding/v1"],
                 disposition="accepted", approvedBy="Fixture", reason="Integration test")
    ledger = project / ".harness" / "exceptions.json"
    ledger.parent.mkdir()
    ledger.write_text(json.dumps({"version": 1, "exceptions": [entry]}), encoding="utf-8")
    check("openapi", {OAS: "WAIVED"})
    spec.write_text(spec.read_text(encoding="utf-8").replace("/orders", "/accounts"), encoding="utf-8")
    check("openapi", {OAS: "FAIL"})
    spec.write_text(valid.replace("    get:", "    $ref: './absent.yaml#/orders'\n    get:"), encoding="utf-8")
    check("openapi", {OAS: "ERROR"})


if __name__ == "__main__":
    python, spectral = (Path(arg).absolute() for arg in sys.argv[1:])
    with TemporaryDirectory() as work:
        exercise(Path(work), python, spectral)
