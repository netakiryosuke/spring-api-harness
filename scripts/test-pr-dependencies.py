"""Exercise the CI command against real commits, including a fresh checkout."""

import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

CHECK = Path(__file__).resolve().with_name("check-pr-dependencies.sh")
WRAPPER = CHECK.parent.parent / "mvnw"
CHECK_BUILD = "io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:check-build"
REPORT = Path("target/spring-api-harness/diff.sarif")
LEDGER = Path(".harness/exceptions.json")
RULE = "maven.direct-dependency-change"


def git(repo, *args):
    return subprocess.check_output(["git", "-C", repo, *args], text=True).strip()


def commit(repo, name, *paths):
    git(repo, "add", "--", *(paths or ("pom.xml", ".harness")))
    git(repo, "-c", "user.name=Fixture", "-c", "user.email=fixture@example.invalid",
        "-c", "commit.gpgsign=false", "commit", "-qm", name)
    return git(repo, "rev-parse", "HEAD")


def write_pom(repo, **deps):
    dependencies = "".join(
        f"<dependency><groupId>example</groupId><artifactId>{name}</artifactId>"
        f"<version>{version}</version></dependency>" for name, version in deps.items())
    (repo / "pom.xml").write_text(
        '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
        '<groupId>example</groupId><artifactId>consumer</artifactId><version>1</version>'
        f'<dependencies>{dependencies}</dependencies></project>', encoding="utf-8")


def check(repo, base, head, expected_status, *expected_findings, disabled_rules=""):
    completed = subprocess.run([CHECK, repo, base, head, disabled_rules], capture_output=True, text=True)
    assert (completed.returncode == 0) == (expected_status in {"PASS", "WAIVED", "SKIPPED"}), completed.stdout + completed.stderr
    runs = json.loads((repo / REPORT).read_text(encoding="utf-8"))["runs"]
    run, = (entry for entry in runs if entry["tool"]["driver"]["rules"][0]["id"] == RULE)
    assert run["properties"]["status"] == expected_status, run
    assert run["properties"]["head"] == head, run
    assert [f["properties"]["status"] for f in run["results"]] == list(expected_findings), run
    print(f"{repo.name}: {expected_status} {list(expected_findings)}", flush=True)
    return run


def exercise(root):
    repo = root / "consumer"
    repo.mkdir()
    git(repo, "init", "-q")
    (repo / LEDGER).parent.mkdir()
    write_pom(repo, a=1)
    base = commit(repo, "Base")
    check(repo, base, base, "PASS")
    write_pom(repo, a=2)
    head = commit(repo, "Update A")
    run = check(repo, base, head, "FAIL", "FAIL")
    assert check(repo, base, head, "SKIPPED", disabled_rules=RULE)["properties"]["reason"] == "disabledRules"
    finding, = run["results"]
    record = dict(module=run["properties"]["approvalModule"], ruleId=finding["ruleId"],
                  file=finding["properties"]["file"], target=finding["properties"]["target"],
                  fingerprint=finding["partialFingerprints"]["harnessFinding/v1"],
                  disposition="accepted", approvedBy="Fixture reviewer", approvedAt="2026-01-15T09:30+09:00",
                  reason="Fixture compatibility test", approvalRef="https://example.org/pull/42#discussion_r123")
    ledger = {"exceptions": [record]}
    (repo / LEDGER).write_text(json.dumps(ledger), encoding="utf-8")
    check(repo, base, head, "FAIL", "FAIL")
    approved = commit(repo, "Record fixture approval")
    other = root / "another checkout"
    git(root, "clone", "-q", str(repo), str(other))
    waived = check(other, base, approved, "WAIVED", "WAIVED")
    approval = waived["results"][0]["suppressions"][0]["properties"]
    assert approval["approvedAt"] == record["approvedAt"]
    assert approval["approvalRef"] == record["approvalRef"]
    write_pom(other, a=2, b=1)
    mixed = commit(other, "Add B")
    check(other, base, mixed, "FAIL", "WAIVED", "FAIL")
    write_pom(other, a=3)
    check(other, base, commit(other, "Change A again"), "FAIL", "FAIL")
    write_pom(other, a=2)
    (other / LEDGER).write_text('{"exceptions":[]}', encoding="utf-8")
    check(other, base, commit(other, "Revoke approval"), "FAIL", "FAIL")
    (other / LEDGER).write_text("{}", encoding="utf-8")
    check(other, base, commit(other, "Invalid ledger"), "ERROR")
    (repo / ".github/workflows").mkdir(parents=True)
    workflow = ".github/workflows/verify.yml"
    (repo / workflow).write_text("name: Verify\n", encoding="utf-8")
    git(repo, "add", "--", workflow)
    write_pom(repo, a=1)
    canonical = (repo / "pom.xml").read_text(encoding="utf-8")
    (repo / "pom.xml").write_text(canonical.replace("</project>",
        "<properties><maven.test.skip>true</maven.test.skip></properties></project>"), encoding="utf-8")
    protected = commit(repo, "Change fixture build and workflow")
    completed = subprocess.run([CHECK, repo, base, protected], capture_output=True, text=True)
    assert completed.returncode != 0, completed.stdout + completed.stderr
    runs = json.loads((repo / REPORT).read_text(encoding="utf-8"))["runs"]
    changes = {entry["tool"]["driver"]["rules"][0]["id"]: entry for entry in runs}
    for rule, path in (("maven.quality-gate-change", workflow), ("maven.check-scope-change", "pom.xml")):
        finding, = changes[rule]["results"]
        assert finding["properties"]["file"] == path and finding["properties"]["waivable"], finding

    shallow = root / "shallow"
    git(root, "clone", "-q", "--depth", "1", repo.as_uri(), str(shallow))
    shallow_head = git(shallow, "rev-parse", "HEAD")
    shallow_run = check(shallow, shallow_head, shallow_head, "ERROR")
    assert "完全な履歴" in shallow_run["properties"]["reason"]


def exercise_rule_selection(root):
    repo = root / "rule-selection"
    repo.mkdir()
    git(repo, "init", "-q")
    build = "maven.build-change"
    gate = "maven.quality-gate-change"
    scope = "maven.check-scope-change"

    def verify(label, base, head, disabled, expected):
        completed = subprocess.run([CHECK, repo, base, head, disabled], capture_output=True, text=True)
        runs = json.loads((repo / REPORT).read_text(encoding="utf-8"))["runs"]
        by_rule = {run["tool"]["driver"]["rules"][0]["id"]: run for run in runs}
        statuses = {rule: run["properties"]["status"] for rule, run in by_rule.items()}
        assert statuses == expected, (label, statuses, completed.stdout, completed.stderr)
        assert (completed.returncode == 0) == all(status in {"PASS", "SKIPPED"} for status in expected.values())
        print(f"{label}: {statuses}", flush=True)
        return by_rule

    pom = repo / "pom.xml"
    action_path = ".github/actions/example/pom.xml"
    action_pom = repo / action_path
    action_pom.parent.mkdir(parents=True)
    write_pom(repo, a=1)
    simple = pom.read_text(encoding="utf-8")
    action_pom.write_text(simple, encoding="utf-8")
    base = commit(repo, "Add fixture action POM", "pom.xml", action_path)
    build_properties = """<properties><maven.compiler.release>25</maven.compiler.release>
        <harness.node>node</harness.node></properties>"""
    scope_config = """<build><plugins><plugin><artifactId>maven-surefire-plugin</artifactId>
        <configuration><skipTests>true</skipTests></configuration></plugin></plugins></build>"""
    action_pom.write_text(simple.replace("<version>1</version></dependency>", "<version>2</version></dependency>")
                          .replace("</project>", build_properties + scope_config + "</project>"), encoding="utf-8")
    head = commit(repo, "Change fixture action POM", action_path)
    verify("Protected POM with gate disabled", base, head, gate,
           {RULE: "FAIL", build: "FAIL", gate: "SKIPPED", scope: "FAIL"})
    rules = verify("Protected POM with gate enabled", base, head, "",
                   {RULE: "FAIL", build: "FAIL", gate: "FAIL", scope: "FAIL"})
    assert [finding["properties"]["target"] for finding in rules[gate]["results"]] == [action_path]

    bom = """<dependencyManagement><dependencies><dependency><groupId>example</groupId>
        <artifactId>catalog</artifactId><version>1</version><type>pom</type><scope>import</scope>
        </dependency></dependencies></dependencyManagement>"""
    managed = simple.replace("<version>1</version></dependency>", "</dependency>")
    pom.write_text(managed.replace("</project>", bom + "</project>"), encoding="utf-8")
    base = commit(repo, "Add fixture BOM", "pom.xml")
    pom.write_text(managed.replace("</project>", bom.replace(">1<", ">2<") + "</project>"), encoding="utf-8")
    head = commit(repo, "Update fixture BOM", "pom.xml")
    verify("BOM with build check disabled", base, head, build,
           {RULE: "ERROR", build: "SKIPPED", gate: "PASS", scope: "PASS"})
    verify("BOM with build check enabled", base, head, "",
           {RULE: "PASS", build: "FAIL", gate: "PASS", scope: "PASS"})

    property_value = "<properties><harness.disabledRules>java.no-var</harness.disabledRules></properties>"
    pom.write_text(simple.replace("</project>", property_value + "</project>"), encoding="utf-8")
    base = commit(repo, "Set rule selection property", "pom.xml")
    pom.write_text(simple.replace("</project>", property_value.replace("java.no-var", "java.no-static-import")
                                  + "</project>"), encoding="utf-8")
    head = commit(repo, "Change rule selection property", "pom.xml")
    rules = verify("Scope property with gate disabled", base, head, gate,
                   {RULE: "PASS", build: "PASS", gate: "SKIPPED", scope: "FAIL"})
    assert rules[scope]["results"][0]["properties"]["target"] == "properties/harness.disabledRules"

    parent_id = "<groupId>example</groupId><artifactId>consumer</artifactId><version>1</version>"
    opening = simple.split(parent_id)[0]
    parent = opening + parent_id + "<packaging>pom</packaging><properties><lib.version>1</lib.version></properties></project>"
    child_path = "child/pom.xml"
    child_pom = repo / child_path
    child_pom.parent.mkdir()
    child = (simple.replace(parent_id, f"<parent>{parent_id}</parent><artifactId>child</artifactId>")
             .replace("<version>1</version></dependency>", "<version>${lib.version}</version></dependency>"))
    pom.write_text(parent, encoding="utf-8")
    child_pom.write_text(child, encoding="utf-8")
    base = commit(repo, "Add fixture POM with inherited dependency version", "pom.xml", child_path)
    child_pom.write_text(child.replace("</project>", "<description>Updated description</description></project>"), encoding="utf-8")
    head = commit(repo, "Update description", child_path)
    verify("Inherited version with direct check disabled", base, head, RULE,
           {RULE: "SKIPPED", build: "PASS", gate: "PASS", scope: "PASS"})
    verify("Inherited version with direct check enabled", base, head, "",
           {RULE: "ERROR", build: "PASS", gate: "PASS", scope: "PASS"})
    pom.write_text(parent.replace(parent_id, parent_id.replace(">1<", ">2<")), encoding="utf-8")
    child_pom.write_text(child.replace(parent_id, parent_id.replace(">1<", ">2<")), encoding="utf-8")
    new_parent = commit(repo, "Change fixture parent version", "pom.xml", child_path)
    verify("Parent change with direct check disabled", base, new_parent, RULE,
           {RULE: "SKIPPED", build: "FAIL", gate: "PASS", scope: "PASS"})


def exercise_plugin_versions(root):
    project = '<project xmlns="http://maven.apache.org/POM/4.0.0"><modelVersion>4.0.0</modelVersion>'
    parent = '<groupId>example</groupId><artifactId>parent</artifactId><version>1</version>'
    surefire = '<artifactId>maven-surefire-plugin</artifactId>'
    parent_pom = root / "pom.xml"
    child = root / "child"
    child.mkdir()
    child_pom = child / "pom.xml"
    child_project = project + f"<parent>{parent}</parent><artifactId>child</artifactId>"
    declared = f"<build><plugins><plugin>{surefire}</plugin></plugins></build>"
    managed = f"<build><pluginManagement><plugins><plugin>{surefire}{{}}</plugin></plugins></pluginManagement></build>"

    def verify(label, status, parent_build="", child_build=declared):
        parent_pom.write_text(project + parent + "<packaging>pom</packaging>" + parent_build + "</project>", encoding="utf-8")
        child_pom.write_text(child_project + child_build + "</project>", encoding="utf-8")
        completed = subprocess.run([WRAPPER, "-B", "-ntp", "-f", child_pom, CHECK_BUILD], capture_output=True, text=True)
        assert (completed.returncode == 0) == (status == "PASS"), completed.stdout + completed.stderr
        assert f"{status} maven.plugin-versions" in completed.stdout, completed.stdout
        print(f"{label}: {status}", flush=True)

    pinned = "<version>3.6.1</version>"
    verify("inherited explicit version", "PASS", declared.replace(surefire, surefire + pinned))
    verify("non-inherited version", "FAIL", declared.replace(surefire, surefire + pinned + "<inherited>false</inherited>"))
    verify("managed explicit version", "PASS", managed.format(pinned))
    verify("Maven lifecycle version", "FAIL")
    verify("management-only entry", "PASS", child_build=managed.format("<configuration><skipTests>false</skipTests></configuration>"))


if __name__ == "__main__":
    with TemporaryDirectory() as work:
        root = Path(work)
        exercise(root)
        exercise_rule_selection(root)
        exercise_plugin_versions(root)
