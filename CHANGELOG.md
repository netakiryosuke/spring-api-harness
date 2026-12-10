# Changelog

[日本語](CHANGELOG.ja.md)

This changelog starts with 0.3.0. See [GitHub Releases](https://github.com/netakiryosuke/spring-api-harness/releases) for earlier versions.

## 0.5.0

- Extended `disabledRules` to all 62 rules across the Java, SQL, OpenAPI, Maven build, and Git diff checks. Each disabled rule reports `SKIPPED`. Selecting every rule for exclusion skips the goal's checks. [Configuration](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/architecture.md#規約を無効にする)
- Moved the PR diff Action to `.github/actions/check-diff` and added its `disabled-rules` input. When upgrading, update the `uses:` path to include that directory. [PR diff workflow example](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/ci-governance.md#prの差分検査)
- Documented rule selection and finding waivers in the generated catalog. [Rule catalog](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/rules.md)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.5.0/) · [Full diff from 0.4.0](https://github.com/netakiryosuke/spring-api-harness/compare/v0.4.0...v0.5.0)

## 0.4.0

- Added `java.no-static-import` to the default `java` rule set. It checks main and test sources for single-member and wildcard static imports. Ordinary wildcard imports remain allowed. Added `java.unnecessary-qualified-type` to the opt-in `java-quality` set to detect package qualifiers that can be removed safely. [Rule catalog](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/rules.md)
- Added `layered.requireFourLayers` to opt in to checking that each of the four layer packages contains a production type. The `spring` set now checks for Bean Validation constraints on application types used as `@RequestBody` parameters. [Configuration reference](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/architecture.md#040で追加した検査)
- Console diagnostics now show the line and column when the analyzer provides them. The catalog contains 62 rules. [Diagnostics and waivers](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/ci-governance.md#エージェントが開発中に行うこと)

To upgrade from `0.3.0`, set the plugin version to `0.4.0` and run `./mvnw verify`. Projects using the default `java` set may see new findings for static imports, including JUnit assertions. For example, import `Assertions` and call `Assertions.assertEquals(...)`. Projects that already select `java-quality` or `spring` also pick up the new checks in those sets.

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.4.0/) · [Full diff from 0.3.0](https://github.com/netakiryosuke/spring-api-harness/compare/v0.3.0...v0.4.0)

## 0.3.0 (2026-12-07)

- Added opt-in `java-quality`, `ddd`, `spring`, and `testing` rule sets. Expanded `layered` with dependency direction, cycle, and application contract checks. The `catalog` goal lists all 58 rules with descriptions, remediation guidance, and waiver policies. [Rule catalog](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/rules.md)
- Added `check-build` for Maven build conventions. Expanded `check-diff` to review changes to Maven build settings, the Maven Wrapper, and harness or CI configuration alongside direct dependencies. [Build and CI setup](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/ci-governance.md)
- Added SQL rules for explicit `AS`, qualified columns in queries with multiple tables, join types and conditions, comma joins, and `SELECT` wildcards. The same rules apply to SQL files and SQL embedded in Java. When enabled, OpenAPI validation also checks duplicate operation IDs and supports an optional naming pattern. [SQL and OpenAPI setup](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/resource-checks.md)

To upgrade, set the plugin version to `0.3.0` and run `./mvnw verify`. `check` still defaults to the `java` rule set. Projects that already enable `layered`, SQL, or OpenAPI checks may see new findings from the expanded rule coverage. Review the enabled rules and SARIF output when upgrading. [Maven configuration](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/architecture.md#規約セットの選択)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.3.0/) · [Full diff from 0.2.1](https://github.com/netakiryosuke/spring-api-harness/compare/v0.2.1...v0.3.0)
