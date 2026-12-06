"""Exercise the CI command against real commits, including a fresh checkout."""

import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

CHECK = Path(__file__).resolve().with_name("check-pr-dependencies.sh")
REPORT = Path("target/spring-api-harness/diff.sarif")
LEDGER = Path(".harness/exceptions.json")
RULE = "maven.direct-dependency-change"


def git(repo, *args):
    return subprocess.check_output(["git", "-C", repo, *args], text=True).strip()


def commit(repo, name):
    git(repo, "add", "--", "pom.xml", ".harness")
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


def check(repo, base, head, expected_status, *expected_findings):
    completed = subprocess.run([CHECK, repo, base, head], capture_output=True, text=True)
    assert (completed.returncode == 0) == (expected_status in {"PASS", "WAIVED"}), completed.stdout + completed.stderr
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
    finding, = run["results"]
    record = dict(module=run["properties"]["approvalModule"], ruleId=finding["ruleId"],
                  file=finding["properties"]["file"], target=finding["properties"]["target"],
                  fingerprint=finding["partialFingerprints"]["harnessFinding/v1"],
                  disposition="accepted", approvedBy="Fixture reviewer", approvedAt="2026-01-15T09:30+09:00",
                  reason="Fixture compatibility test")
    ledger = {"exceptions": [record]}
    (repo / LEDGER).write_text(json.dumps(ledger), encoding="utf-8")
    check(repo, base, head, "FAIL", "FAIL")
    approved = commit(repo, "Record fixture approval")
    other = root / "another checkout"
    git(root, "clone", "-q", str(repo), str(other))
    waived = check(other, base, approved, "WAIVED", "WAIVED")
    assert waived["results"][0]["suppressions"][0]["properties"]["approvedAt"] == record["approvedAt"]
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


if __name__ == "__main__":
    with TemporaryDirectory() as work:
        exercise(Path(work))
