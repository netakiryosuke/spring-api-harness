# Changelog

[日本語](CHANGELOG.ja.md)

This changelog starts with 0.3.0. See [GitHub Releases](https://github.com/netakiryosuke/spring-api-harness/releases) for earlier versions.

## 0.3.0 (2026-12-07)

- Added opt-in `java-quality`, `ddd`, `spring`, and `testing` rule sets. Expanded `layered` with dependency direction, cycle, and application contract checks. The `catalog` goal lists all 58 rules with descriptions, remediation guidance, and waiver policies. [Rule catalog](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/rules.md)
- Added `check-build` for Maven build conventions. Expanded `check-diff` to review changes to Maven build settings, the Maven Wrapper, and harness or CI configuration alongside direct dependencies. [Build and CI setup](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/ci-governance.md)
- Added SQL rules for explicit `AS`, qualified columns in queries with multiple tables, join types and conditions, comma joins, and `SELECT` wildcards. The same rules apply to SQL files and SQL embedded in Java. When enabled, OpenAPI validation also checks duplicate operation IDs and supports an optional naming pattern. [SQL and OpenAPI setup](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/resource-checks.md)

To upgrade, set the plugin version to `0.3.0` and run `./mvnw verify`. `check` still defaults to the `java` rule set. Projects that already enable `layered`, SQL, or OpenAPI checks may see new findings from the expanded rule coverage. Review the enabled rules and SARIF output when upgrading. [Maven configuration](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/architecture.md#規約セットの選択)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.3.0/) · [Full diff from 0.2.1](https://github.com/netakiryosuke/spring-api-harness/compare/v0.2.1...v0.3.0)
