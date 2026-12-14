# spring-api-harness

[日本語](README.ja.md)

A Maven plugin that checks Java conventions, SQL, and dependency changes in Spring Boot applications.

## Getting started

Add the plugin under `build/plugins` in your application's `pom.xml`. Run `./mvnw verify` with JDK 25 and Maven Wrapper 3.10.2. On Windows, use `.\mvnw.cmd verify`. Maven can run with JDK 25 while checking sources that target Java 8 or 17.

```xml
<plugin>
  <groupId>io.github.netakiryosuke</groupId>
  <artifactId>spring-api-harness-maven-plugin</artifactId>
  <version>0.5.0</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

By default, `check` flags `var` declarations and static imports in main and test sources. [Release on Maven Central](https://central.sonatype.com/artifact/io.github.netakiryosuke/spring-api-harness-maven-plugin/0.5.0)

## Selecting and configuring checks

Use `ruleSets` to select `java`, `java-quality`, `layered`, `ddd`, `spring`, or `testing`. Specify `basePackage` for `layered` or `ddd`. Add this configuration to the plugin to check layer dependencies and recognize ports in `application.gateway`.

```xml
<configuration>
  <ruleSets>
    <ruleSet>java</ruleSet>
    <ruleSet>layered</ruleSet>
    <ruleSet>ddd</ruleSet>
  </ruleSets>
  <basePackage>com.example.orders</basePackage>
  <ruleSettings>
    <ddd.ports>com.example.orders.application.gateway</ddd.ports>
    <ddd.portContracts>com.example.orders.application.gateway.contract</ddd.portContracts>
  </ruleSettings>
</configuration>
```

Use `ruleSettings` to adjust supported package names and naming patterns. [Configuration reference](docs/architecture.md#規約セットの選択) · [Consumer CI setup](docs/ci-governance.md#consumer-workflow-example)

Configure checks for imports, the presence of all four layers, and Bean Validation constraints on request body types. [Java and Spring configuration](docs/architecture.md#javaとspringの検査)

### Disabling rules

Add `disabledRules` to the plugin configuration in your POM to disable rules project-wide. For example, this configuration allows static imports.

```xml
<configuration>
  <disabledRules>
    <disabledRule>java.no-static-import</disabledRule>
  </disabledRules>
</configuration>
```

`disabledRules` works for every Java, test, architecture, SQL, OpenAPI, Maven, and Git-diff rule. Add one `<disabledRule>` per ID. Disabled rules report `SKIPPED`, including when you disable every rule. Put the configuration inside an `<execution>` to apply it to that execution only. [Rule IDs](docs/rules.md) · [Configuration](docs/architecture.md#規約を無効にする)

For a human-approved exception to a specific finding, use `.harness/exceptions.json`. To select the SQL or OpenAPI rules to run, use `resourceRules`. [Finding waivers](docs/ci-governance.md#承認した一件を再実行でも許可する) · [SQL and OpenAPI configuration](docs/resource-checks.md#mavenで有効にする)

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

The check flags lowercase SQL keywords (CP01), one-character aliases (AL06), and other SQL violations. The plugin provisions Python and SQLFluff automatically on supported platforms. The first run needs access to GitHub Releases and PyPI. Use `check-resources` for standalone SQL files or an OpenAPI document. [SQL and OpenAPI configuration](docs/resource-checks.md)

## Finding reports

| Goal | What it checks or generates | Output under `target/spring-api-harness/` |
| --- | --- | --- |
| `check` | Java, Spring, testing, and architecture rules selected in the POM | `results.sarif` |
| `check-build` | Effective Maven build conventions | `maven.sarif` |
| `check-java-sql` | SQL embedded in Java | `java-sql.sarif` |
| `check-resources` | Selected SQL files or OpenAPI documents | `sql.sarif` or `openapi.sarif` |
| `check-diff` | Maven dependency, build, and CI configuration changes between two Git commits | `diff.sarif` |
| `catalog` | Rule IDs, descriptions, remediation, selection settings, and waiver policy | `catalog.md` |

If a module runs `check` more than once in a build, it writes `results.sarif`, `results-2.sarif`, and so on in execution order. The same numbering applies per output name for `check-build`, `check-java-sql`, and `check-resources`. Each run records its Maven execution ID in `runs[].properties.executionId`.

To check pull request diffs, call the `.github/actions/check-diff` Action from your workflow. It runs `check-diff` with the PR's base and head commits. [PR diff workflow example](docs/ci-governance.md#prの差分検査)

Unresolved violations (`FAIL`) and analysis errors (`ERROR`) fail the build. For rules that allow exceptions, record a human-approved finding in `.harness/exceptions.json`. Matching findings appear as `WAIVED` in later runs. [Consumer CI and waivers](docs/ci-governance.md)

## Development and release

- [Rule catalog](docs/rules.md)
- [Package layout and adding a rule](docs/rule-design.md)
- [Development status and review items](docs/mvp.md)
- [Release notes](CHANGELOG.md)
- [Maven Central release guide](docs/releasing.md) · [Research notes](docs/research.md) · [Original project brief](PROMPT.md)
- [MIT license](LICENSE)
