# spring-api-harness

[日本語](README.ja.md)

A Maven plugin that checks Java conventions, SQL, and dependency changes in Spring Boot applications.

## Getting started

Add the plugin under `build/plugins` in your application's `pom.xml`. Run `./mvnw verify` with JDK 25 and Maven Wrapper 3.10.2. On Windows, use `.\mvnw.cmd verify`. Maven can run with JDK 25 while checking sources that target Java 8 or 17.

```xml
<plugin>
  <groupId>io.github.netakiryosuke</groupId>
  <artifactId>spring-api-harness-maven-plugin</artifactId>
  <version>0.2.1</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

By default, `check` flags type inference with `var` in main and test sources. To check dependencies from the domain layer, enable `layered` and set `basePackage`. [Layered POM example](docs/architecture.md#mavenとの接続) · [Release on Maven Central](https://central.sonatype.com/artifact/io.github.netakiryosuke/spring-api-harness-maven-plugin/0.2.1)

## Checking SQL

Add the following execution to the same plugin to check Spring JDBC and JPA native queries. Set `sqlDialect` to match your database.

```xml
<execution>
  <id>check-java-sql</id>
  <goals>
    <goal>check-java-sql</goal>
  </goals>
  <configuration>
    <sqlDialect>postgres</sqlDialect>
  </configuration>
</execution>
```

The check flags lowercase SQL keywords (CP01) and one-character table aliases (AL06). Version `0.2.1` provisions Python and SQLFluff automatically on supported platforms. The first run needs access to GitHub Releases and PyPI. Use `check-resources` for standalone SQL files. [SQL file configuration and supported platforms](docs/resource-checks.md)

## Finding reports

| Goal | What it checks or generates | Output under `target/spring-api-harness/` |
| --- | --- | --- |
| `check` | Java conventions and domain dependencies | `results.sarif` |
| `check-java-sql` | SQL embedded in Java | `java-sql.sarif` |
| `check-resources` | Selected SQL files or OpenAPI documents | `sql.sarif` or `openapi.sarif` |
| `check-diff` | Direct Maven dependency changes between two Git commits | `diff.sarif` |
| `catalog` | Rule IDs, descriptions, remediation, and waiver policy | `catalog.md` |

Unresolved violations (`FAIL`) and analysis errors (`ERROR`) fail the build. For rules that allow exceptions, record a human-approved finding in `.harness/exceptions.json`. Matching findings appear as `WAIVED` in later runs. [Consumer CI and waivers](docs/ci-governance.md)

## Development and release

- [Rule catalog](docs/rules.md)
- [Development build rule sets and Maven settings](docs/architecture.md)
- [Package layout and adding a rule](docs/rule-design.md)
- [Development status and review items](docs/mvp.md)
- [Release notes](CHANGELOG.md)
- [Maven Central release guide](docs/releasing.md) · [Research notes](docs/research.md) · [Original project brief](PROMPT.md)
- [MIT license](LICENSE)
