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
OAS_UNIQUE = "spectral.operation-operationId-unique"
OAS_PATTERN = "spectral.operation-id-pattern"
SQL_ADDITIONS = ("sqlfluff.AL01", "sqlfluff.RF02", "sqlfluff.AM05", "sqlfluff.AM08",
                 "sql.no-comma-join", "sql.no-select-wildcard")


def sql_status(base, alias=None, **overrides):
    defaults = {code: base if base in {"ERROR", "SKIPPED"} else "PASS" for code in SQL_ADDITIONS}
    return {SQL: base, ALIAS: base if alias is None else alias, **defaults, **overrides}


def openapi_status(status, unique=None, pattern=None):
    return {OAS: status, OAS_UNIQUE: unique or ("ERROR" if status == "ERROR" else "PASS"),
            OAS_PATTERN: pattern or ("ERROR" if status == "ERROR" else "SKIPPED")}


def run_for(report, rule):
    return next(entry for entry in report if entry["tool"]["driver"]["rules"][0]["id"] == rule)


def run(project, group, python, spectral, expected, *maven_options):
    result = subprocess.run([WRAPPER, "-B", "-ntp", "-f", project / "pom.xml", "verify",
                             f"-Dharness.python={python}", f"-Dharness.spectralPackage={spectral}", *maven_options],
                            cwd=project, capture_output=True, text=True)
    success = all(status in {"PASS", "WAIVED", "SKIPPED"} for status in expected.values())
    assert (result.returncode == 0) == success, result.stdout + result.stderr
    path = project / "target" / "spring-api-harness" / f"{group}.sarif"
    report = json.loads(path.read_text(encoding="utf-8"))["runs"]
    actual = {r["tool"]["driver"]["rules"][0]["id"]: r["properties"]["status"] for r in report}
    assert len(report) == len(expected) and expected == actual, report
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
SELECT buyer.id FROM accounts AS buyer INNER JOIN accounts AS seller ON buyer.id = seller.id;
""", encoding="utf-8")
    adapter = WRAPPER.parent / "src/main/resources/io/github/netakiryosuke/harness/sql.py"
    unrecognized = subprocess.run([python, "-I", adapter, sql, "ansi", "CP01,UNKNOWN_RULE"],
                                  capture_output=True, text=True)
    assert unrecognized.returncode != 0 and "differ from configured rules" in unrecognized.stderr, unrecognized
    check("sql", sql_status("PASS"))
    sql.write_text("select a.id FROM accounts AS a; -- noqa\n", encoding="utf-8")
    report = check("sql", sql_status("FAIL"))
    for rule_run in (run_for(report, SQL), run_for(report, ALIAS)):
        assert rule_run["tool"]["driver"]["rules"][0]["properties"]["waivable"] is False
        finding, = rule_run["results"]
        assert finding["properties"]["waivable"] is False
        assert "partialFingerprints" not in finding and "suppressions" not in finding
    sql.write_text("select ord.id FROM orders AS ord;", encoding="utf-8")
    check("sql", sql_status("FAIL", "PASS"))
    sql.write_text("SELECT id FROM orders ord INNER JOIN inventory AS inv ON ord.id = inv.id;\n"
                   "SELECT ord.* FROM orders AS ord, inventory AS inv WHERE ord.id = inv.id;",
                   encoding="utf-8")
    check("sql", sql_status("PASS", **{"sqlfluff.AL01": "FAIL", "sqlfluff.RF02": "FAIL",
                                      "sql.no-comma-join": "FAIL", "sql.no-select-wildcard": "FAIL"}))
    sql.write_text("SELECT FROM )", encoding="utf-8")
    check("sql", sql_status("ERROR"))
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
    check("openapi", openapi_status("PASS"))
    spec.write_text(valid.replace("      operationId: getOrders\n", ""), encoding="utf-8")
    run_with_violation = run_for(check("openapi", openapi_status("FAIL")), OAS)
    finding, = run_with_violation["results"]
    entry = dict(module=run_with_violation["properties"]["approvalModule"], ruleId=OAS,
                 file=finding["properties"]["file"], target=finding["properties"]["target"],
                 fingerprint=finding["partialFingerprints"]["harnessFinding/v1"],
                 disposition="accepted", approvedBy="Fixture", approvedAt="2026-01-15", reason="Integration test")
    ledger = project / ".harness" / "exceptions.json"
    ledger.parent.mkdir()
    ledger.write_text(json.dumps({"exceptions": [entry]}), encoding="utf-8")
    approved = run_for(check("openapi", openapi_status("WAIVED")), OAS)
    finding, = approved["results"]
    suppression, = finding["suppressions"]
    assert suppression["justification"] == entry["reason"]
    assert suppression["properties"] == {key: entry[key] for key in ("approvedBy", "approvedAt", "disposition")}
    spec.write_text(spec.read_text(encoding="utf-8").replace("/orders", "/accounts"), encoding="utf-8")
    check("openapi", openapi_status("FAIL"))
    spec.write_text(valid + "  /duplicate:\n    get:\n      operationId: getOrders\n"
                    "      responses:\n        '200': {description: OK}\n", encoding="utf-8")
    check("openapi", openapi_status("PASS", unique="FAIL"))
    spec.write_text(valid, encoding="utf-8")
    run(project, "openapi", python, spectral, openapi_status("PASS", pattern="FAIL"), "-Dharness.operationIdPattern=^read[A-Z]")
    spec.write_text(valid.replace("    get:", "    $ref: './absent.yaml#/orders'\n    get:"), encoding="utf-8")
    check("openapi", openapi_status("ERROR"))


def exercise_java_sql(project, python, spectral):
    source = project / "src/main/java/example/Queries.java"
    source.parent.mkdir(parents=True)
    valid = (Path(__file__).parent / "fixtures/java-sql/Queries.java").read_text(encoding="utf-8")
    group_id, artifact_id, version = PLUGIN.split(":")
    (project / "pom.xml").write_text(f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
      <modelVersion>4.0.0</modelVersion><parent><groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-parent</artifactId><version>4.2.0</version><relativePath/></parent>
      <groupId>example</groupId><artifactId>java-sql</artifactId><version>1</version>
      <properties><maven.compiler.release>8</maven.compiler.release></properties>
      <dependencies><dependency><groupId>org.springframework.boot</groupId>
      <artifactId>spring-boot-starter-data-jpa</artifactId></dependency></dependencies>
      <build><plugins><plugin><groupId>{group_id}</groupId><artifactId>{artifact_id}</artifactId>
      <version>{version}</version><configuration><sqlDialect>postgres</sqlDialect></configuration>
      <executions><execution><goals><goal>check-java-sql</goal></goals></execution></executions>
      </plugin></plugins></build></project>""", encoding="utf-8")

    def check(text, status):
        source.write_text(text, encoding="utf-8")
        return run(project, "java-sql", python, spectral, sql_status(status), "-Dmaven.compiler.release=25")

    report = check(valid, "PASS")
    assert int(report[0]["properties"]["statements"]) == 12, report
    invalid = valid.replace("SELECT orders.id FROM orders", "select a.id FROM orders AS a")
    invalid = invalid.replace("SELECT orders.id\n", "select a.id\n").replace("FROM orders\n", "FROM orders AS a\n")
    invalid = invalid.replace("SELECT COUNT(*) FROM orders", "select COUNT(*) FROM orders AS a")
    invalid = invalid.replace("UPDATE orders SET id = ", "update orders SET id = (SELECT COUNT(*) FROM orders AS a) + ")
    report = check(invalid, "FAIL")
    for rule_run in (run_for(report, SQL), run_for(report, ALIAS)):
        locations = [f["locations"][0]["physicalLocation"] for f in rule_run["results"]]
        assert all(loc["artifactLocation"]["uri"] == "src/main/java/example/Queries.java" for loc in locations)
        hit_lines = {loc["region"]["startLine"] for loc in locations}
        markers = ["@NamedNativeQuery(", "template.queryForList(", "operations.queryForList(", "namedTemplate.queryForList(",
                   "named.queryForList(", "operations.batchUpdate(", "em.createNativeQuery(", "@Query(value", "countQuery =", "@NativeQuery("]
        markers.append("select a.id" if rule_run["tool"]["driver"]["rules"][0]["id"] == SQL else "FROM orders AS a")
        for marker in markers:
            assert any(n in hit_lines for n, line in enumerate(invalid.splitlines(), 1)
                       if line.lstrip().startswith(marker)), (marker, hit_lines)
        assert not any(n in hit_lines for n, line in enumerate(invalid.splitlines(), 1)
                       if 'from Order o' in line or 'from unrelated x' in line)
    dynamic = valid.replace("String orderSql = ORDER_IDS;", "String orderSql = ORDER_IDS; orderSql += System.lineSeparator();")
    report = check(dynamic, "ERROR")
    assert "Queries.java:" in report[0]["properties"]["reason"]
    writes = ["++n", "--n", "n++", "(n)--"]
    body = "\n".join(f'{{ int n = 10; {write}; client.sql("SELECT " + n); }}' for write in writes)
    mutated = valid.replace("String orderSql = ORDER_IDS;", body + "\nString orderSql = ORDER_IDS;")
    report = check(mutated, "ERROR")
    for line, statement in enumerate(mutated.splitlines(), 1):
        if statement.lstrip().startswith("{ int n"):
            assert f"Queries.java:{line} SQLを静的に確定できません" in report[0]["properties"]["reason"]
    check('package example; class Queries { void sql(String s) {} void f() { sql("select a.id from orders a"); } }', "SKIPPED")


if __name__ == "__main__":
    python, spectral = (Path(arg).absolute() for arg in sys.argv[1:])
    with TemporaryDirectory() as work:
        exercise(Path(work), python, spectral)
    with TemporaryDirectory() as work:
        exercise_java_sql(Path(work), python, spectral)
