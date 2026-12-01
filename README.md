# spring-api-harness

[日本語](README.ja.md)

A Maven plugin that checks Spring Boot API conventions during a build. Developers and coding agents get the same rule IDs, findings and build result locally and in CI. The plugin and its analysis libraries stay off the application's runtime classpath.

## Use it in your project

1. **Install the development build.** There is no Maven Central release yet. From a checkout containing the checks you want to use, run Maven on JDK 25. This installs `0.1.0-SNAPSHOT` into your local Maven repository. On Windows, use `.\mvnw.cmd` in place of `./mvnw`.

   ```sh
   ./mvnw install
   ```

2. **Choose a check in the application POM.** For a layered application, add this plugin under `build/plugins`. Replace `com.example.orders` with the parent package of your application's `domain`, `application`, `infrastructure` and `presentation` packages. The layered check requires a compiled domain class. With only the default `java` rule set, you can omit the entire configuration block.

   ```xml
   <plugin>
     <groupId>io.github.netakiryosuke</groupId>
     <artifactId>spring-api-harness-maven-plugin</artifactId>
     <version>0.1.0-SNAPSHOT</version>
     <executions>
       <execution>
         <id>check-layers</id>
         <goals>
           <goal>check</goal>
         </goals>
         <configuration>
           <ruleSets>
             <ruleSet>java</ruleSet>
             <ruleSet>layered</ruleSet>
           </ruleSets>
           <basePackage>com.example.orders</basePackage>
         </configuration>
       </execution>
     </executions>
   </plugin>
   ```

3. **Run the application's build.** From the application root, run `./mvnw verify` using Maven Wrapper 3.10.2 and JDK 25. A reference from `domain.Order` to `infrastructure.OrderDao`, for example, fails the build. Inspect `target/spring-api-harness/results.sarif` in the affected module for the rule and diagnostic. Applications targeting Java 8 and 17 are also tested with Maven running on JDK 25.

### Check SQL in Java or in SQL files

For SQL embedded in Spring JDBC calls or JPA native queries, add the execution below under the plugin’s `executions`. Maven scans the module’s main Java sources. For example, `jdbcClient.sql("select a.id FROM accounts AS a")` fails both SQL rules and points to the Java source in `target/spring-api-harness/java-sql.sarif`. JPQL is outside the SQL check.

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

For standalone SQL files, use the following execution. You can enable either execution or both. Set the dialect for your database and list files relative to the module POM.

```xml
<execution>
  <id>check-sql</id>
  <goals>
    <goal>check-resources</goal>
  </goals>
  <configuration>
    <resourceSet>sql</resourceSet>
    <sqlDialect>postgres</sqlDialect>
    <files>
      <file>src/main/resources/sql/orders.sql</file>
    </files>
  </configuration>
</execution>
```

From the application root on Linux or macOS, install the pinned SQLFluff version and run the check. On Windows, use the virtual environment's `Scripts\python.exe` and the Windows Maven wrapper.

```sh
python3 -m venv .venv
.venv/bin/python -m pip install sqlfluff==4.5.0
./mvnw verify "-Dharness.python=$PWD/.venv/bin/python"
```

For example, `select a.id FROM accounts AS a;` fails both CP01 (lowercase keyword) and AL06 (one-character table alias). `SELECT accounts.id FROM accounts;` passes both. AL06 checks length, so `accounts AS acc` also passes. The report is in `target/spring-api-harness/sql.sarif`. OpenAPI is a separate opt-in check for projects that maintain a specification. [SQL and OpenAPI configuration](docs/resource-checks.md)

### Goals, results and exceptions

| Goal | Checks or generates | Output under `target/spring-api-harness/` |
| --- | --- | --- |
| `check` | Explicit types in main and test Java sources (`java`, the default set) and domain dependencies (`layered`) | `results.sarif` |
| `check-java-sql` | Spring JDBC and JPA native SQL in main Java sources | `java-sql.sarif` |
| `check-resources` | Explicitly selected SQL files or OpenAPI documents | `sql.sarif` or `openapi.sarif` |
| `check-diff` | Direct Maven dependency changes between two full Git commit IDs | `diff.sarif` |
| `catalog` | Rule IDs, descriptions and remediation guidance | `catalog.md` |

To review the checks in source, start with the rule definitions. Each entry documents its scope and points to its implementation. The SQL and OpenAPI settings live alongside the plugin. [Rule.java](src/main/java/io/github/netakiryosuke/harness/Rule.java) · [SQLFluff settings](src/main/resources/io/github/netakiryosuke/harness/sql.py) · [Spectral ruleset](src/main/resources/io/github/netakiryosuke/harness/openapi.cjs)

After installation, run `./mvnw io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:catalog` to generate `target/spring-api-harness/catalog.md`. It lists each available rule’s ID, revision, remediation and waiver policy for your project.

Run `check-diff` once at the application repository root, with both commits available locally.

```sh
./mvnw -N io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:check-diff \
  "-Dharness.base=$BASE_SHA" "-Dharness.head=$HEAD_SHA"
```

An unresolved blocking finding (`FAIL`) or an analysis error (`ERROR`) fails the build. An explicitly skipped check is recorded as `SKIPPED`. A human can approve an eligible finding in chat or PR review. An agent can record that decision in the version-controlled `.harness/exceptions.json`. Only the matching finding becomes `WAIVED`. New violations still fail. The domain dependency rule and both SQL rules prohibit exceptions. The `java.no-var` rule flags explicit uses of `var`, including lambda parameters and record patterns. You can request an exception for a single declaration. Direct dependency changes also allow individual exceptions. The optional OpenAPI operation ID rule allows a waiver request for an individual operation. [Ledger example](docs/ci-governance.md#承認した一件を再実行でも許可する)

## What runs in CI?

| Where | What a green build tells you |
| --- | --- |
| This repository's [verify workflow](.github/workflows/verify.yml) | The plugin builds and passes its tests. Maven Invoker runs four sample consumer projects in [src/it](src/it), including one expected to fail. A separate job runs real SQLFluff and Spectral against valid and invalid inputs and checks the exit codes and SARIF. On PRs, the workflow also applies the dependency check to this repository's own changes. |
| Your application's CI | The goals you configure run against your own project. Run the same application `./mvnw verify` command as locally. Until the first Central release, install the plugin on each fresh runner first. Provision SQLFluff when SQL is enabled. The optional dependency-diff action takes the PR base and head SHAs. [Consumer workflow example](docs/ci-governance.md#consumer-workflow-example) |
| This repository's release workflow | Pushing `v0.1.0` requests approval to publish Maven version `0.1.0`. Once the required reviewer approves the deployment to the `Release` environment, the job tests, signs and publishes that version. Success means Maven Central confirmed publication. [Release setup](docs/releasing.md) |

`src/it` contains integration-test inputs for plugin maintainers. The [resource test script](scripts/test-resources.py) creates its SQL and OpenAPI inputs in a temporary consumer project. Applications only need their own POM configuration, files and selected tools.

## Project documentation

- [Maven Central release guide (Japanese)](docs/releasing.md)
- [MVP status and decisions pending review](docs/mvp.md#レビュー待ちと引き継ぎ)
- [Architecture and requirements](docs/architecture.md) · [Rule design](docs/rule-design.md) · [Research](docs/research.md)
- [Original project brief](PROMPT.md) · [MIT license](LICENSE)
