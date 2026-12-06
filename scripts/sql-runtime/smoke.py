"""Verify upstream SQL setup without Python on PATH using a staged or published plugin."""

import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
from xml.etree import ElementTree

ROOT = Path(__file__).resolve().parents[2]
WINDOWS = os.name == "nt"
WRAPPER = ROOT / ("mvnw.cmd" if WINDOWS else "mvnw")
MODEL = ElementTree.parse(ROOT / "pom.xml")
GROUP, ARTIFACT, VERSION = (MODEL.findtext("{*}" + key) for key in ("groupId", "artifactId", "version"))
SQL_EXECUTIONS = """<execution><id>files</id><goals><goal>check-resources</goal></goals>
  <configuration><resourceSet>sql</resourceSet><files><file>query.sql</file></files></configuration></execution>
  <execution><id>java</id><goals><goal>check-java-sql</goal></goals></execution>"""
JAVA_EXECUTION = "<execution><goals><goal>check</goal></goals></execution>"
SOURCE = '''package example;
import org.springframework.jdbc.core.simple.JdbcClient;
class Orders {
    void find(JdbcClient client) {
        client.sql("""
                SELECT orders.id
                FROM orders
                WHERE orders.id = :id
                """);
    }
}
'''


def consumer_pom(executions, version):
    return f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
      <modelVersion>4.0.0</modelVersion><parent><groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-parent</artifactId><version>4.2.0</version><relativePath/></parent>
      <groupId>example</groupId><artifactId>orders</artifactId><version>1</version>
      <properties><java.version>25</java.version></properties>
      <dependencies><dependency><groupId>org.springframework</groupId><artifactId>spring-jdbc</artifactId>
      </dependency></dependencies><build><plugins><plugin>
      <groupId>{GROUP}</groupId><artifactId>{ARTIFACT}</artifactId><version>{version}</version>
      <configuration><sqlDialect>postgres</sqlDialect></configuration>
      <executions>{executions}</executions></plugin></plugins></build></project>"""


def consumer_env(work):
    env = {**os.environ, "MAVEN_SKIP_RC": "true"}
    for key in ("VIRTUAL_ENV", "PYTHONPATH", "PYTHONHOME", "MAVEN_ARGS", "MAVEN_OPTS"):
        env.pop(key, None)
    if WINDOWS:
        system = Path(os.environ["SystemRoot"]) / "System32"
        paths = [system, system / "WindowsPowerShell/v1.0"]
    else:
        commands = work / "path"
        commands.mkdir()
        for name in ("sh", "bash", "uname", "dirname", "basename", "ls", "expr", "readlink", "tr", "cut",
                     "sed", "awk", "grep", "head", "tail", "cat", "which", "find", "sort", "xargs", "realpath",
                     "tar", "gzip"):
            executable = shutil.which(name)
            if executable:
                (commands / name).symlink_to(executable)
        paths = [commands]
    paths.append(Path(env["JAVA_HOME"]) / "bin")
    env["PATH"] = os.pathsep.join(map(str, paths))
    assert not any(shutil.which(name, path=env["PATH"]) for name in ("python", "python3", "py", "pip", "pip3"))
    return env


def stage_plugin(work):
    stage = work / "stage"
    jar = ROOT / f"target/{ARTIFACT}-{VERSION}.jar"
    subprocess.run([WRAPPER, "-B", "-ntp", "org.apache.maven.plugins:maven-deploy-plugin:3.2.0:deploy-file",
                    f"-Dfile={jar}", f"-DpomFile={ROOT / 'pom.xml'}",
                    "-DrepositoryId=trial", f"-Durl={stage.as_uri()}"], cwd=ROOT, check=True)
    settings = work / "settings.xml"
    settings.write_text(f"""<settings><profiles><profile><id>trial</id><pluginRepositories><pluginRepository>
      <id>trial</id><url>{stage.as_uri()}</url><snapshots><enabled>true</enabled></snapshots>
      </pluginRepository></pluginRepositories></profile></profiles><activeProfiles><activeProfile>trial</activeProfile>
      </activeProfiles></settings>""", encoding="utf-8")
    return settings


def smoke(work, central):
    version = central or VERSION
    if central is None:
        settings = stage_plugin(work)
    else:
        settings = work / "settings.xml"
        settings.write_text("<settings/>", encoding="utf-8")
    app = work / "consumer"
    source = app / "src/main/java/example/Orders.java"
    source.parent.mkdir(parents=True)
    source.write_text(SOURCE, encoding="utf-8")
    sql = app / "query.sql"
    sql.write_text("SELECT orders.id FROM orders;", encoding="utf-8")
    pom = app / "pom.xml"
    wrapper = app / WRAPPER.name
    shutil.copy2(WRAPPER, wrapper)
    shutil.copytree(ROOT / ".mvn/wrapper", app / ".mvn/wrapper")
    # Bootstrap the stock Maven distribution before restricting PATH on a fresh runner.
    subprocess.run([wrapper, "-v"], cwd=app, check=True)
    cmd = [wrapper, "-B", "-ntp", "-s", settings, "-gs", settings, f"-Dmaven.repo.local={work / 'client-repo'}"]
    env = consumer_env(work)
    reports = app / "target/spring-api-harness"
    runtimes = reports / "sql-runtime"

    def verify(report, expected, *, offline=False):
        args = [*cmd, *(["-o"] if offline else []), "verify"]
        path = reports / f"{report}.sarif"
        path.unlink(missing_ok=True)
        p = subprocess.run(args, cwd=app, env=env, capture_output=True, text=True, encoding="utf-8", errors="replace")
        statuses = dict(zip(("sqlfluff.CP01", "sqlfluff.AL06"), expected, strict=True))
        success = all(value == "PASS" for value in statuses.values())
        if (p.returncode == 0) != success or not path.is_file():
            raise RuntimeError(p.stdout[-6000:] + p.stderr[-2000:])
        runs = json.loads(path.read_text(encoding="utf-8"))["runs"]
        actual = {r["tool"]["driver"]["rules"][0]["id"]: r["properties"]["status"] for r in runs}
        assert {code: actual.get(code) for code in statuses} == statuses, (actual, statuses, p.stdout[-2000:])
        other_status = "ERROR" if "ERROR" in expected else "PASS"
        assert all(value == other_status for code, value in actual.items() if code not in statuses), actual
        for run in runs:
            if run["properties"]["status"] == "FAIL":
                rule = run["tool"]["driver"]["rules"][0]["id"]
                location = run["results"][0]["locations"][0]["physicalLocation"]
                file = source if report == "java-sql" else sql
                assert location["artifactLocation"]["uri"] == file.relative_to(app).as_posix()
                line = file.read_text(encoding="utf-8").splitlines()[location["region"]["startLine"] - 1]
                assert ("select" if rule == "sqlfluff.CP01" else "AS 客") in line
        assert not list(runtimes.glob("setup-*"))
        print(report, actual, flush=True)

    cache = work / "client-repo" / GROUP.replace(".", "/") / ARTIFACT / version
    pom.write_text(consumer_pom(JAVA_EXECUTION, version), encoding="utf-8")
    java_only = subprocess.run([*cmd, "verify"], cwd=app, env=env, capture_output=True,
                               text=True, encoding="utf-8", errors="replace")
    assert java_only.returncode == 0, java_only.stdout[-3000:] + java_only.stderr[-1000:]
    assert not runtimes.exists()
    print("Java-only build did not prepare Python", flush=True)
    pom.write_text(consumer_pom(SQL_EXECUTIONS, version), encoding="utf-8")
    verify("sql", ["ERROR", "ERROR"], offline=True)
    assert not runtimes.exists()
    verify("java-sql", ["PASS", "PASS"])
    assert len(list(runtimes.glob("*/.ready"))) == 1
    assert not list(cache.glob("*.zip"))
    source.write_text(SOURCE.replace("orders.id", "客.id").replace("SELECT", "select").replace("FROM orders", "FROM orders AS 客"),
                      encoding="utf-8")
    verify("java-sql", ["FAIL", "FAIL"], offline=True)
    source.write_text(SOURCE.replace("SELECT orders.id", "SELECT FROM )"), encoding="utf-8")
    verify("java-sql", ["ERROR", "ERROR"], offline=True)
    source.write_text(SOURCE, encoding="utf-8")
    sql.write_text("select 客.id FROM orders AS 客;", encoding="utf-8")
    verify("sql", ["FAIL", "FAIL"], offline=True)
    sql.write_text("SELECT FROM )", encoding="utf-8")
    verify("sql", ["ERROR", "ERROR"], offline=True)
    sql.write_text("SELECT orders.id FROM orders;", encoding="utf-8")
    verify("sql", ["PASS", "PASS"], offline=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--central", metavar="VERSION", help="fetch this release directly from Maven Central")
    args = parser.parse_args()
    with TemporaryDirectory() as tmp:
        smoke(Path(tmp).resolve(), args.central)
