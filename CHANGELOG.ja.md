# リリースノート

[English](CHANGELOG.md)

このリリースノートは0.3.0から記録しています。以前の版は [GitHub Releases](https://github.com/netakiryosuke/spring-api-harness/releases) で確認できます。

## 0.3.0 (2026-12-07)

- `java-quality`、`ddd`、`spring`、`testing` を選択できるようにしました。`layered` にはレイヤー間の依存方向、循環依存、Application層の契約の検査を追加しました。`catalog` Goalでは、58件の規約の判定内容、修正方法、例外申請の可否を確認できます。 [規約一覧](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/rules.md)
- Mavenのビルド設定を検査する `check-build` を追加しました。`check-diff` では直接依存に加え、Mavenのビルド設定、Maven Wrapper、ハーネスやCI設定の変更も検出します。 [ビルドとCIの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/ci-governance.md)
- SQLに、表別名の `AS`、複数表を参照するクエリの列修飾、JOINの種類と条件、カンマ結合、`SELECT` のワイルドカードの検査を追加しました。SQLファイルとJava内SQLに同じ規約を適用します。OpenAPI検査を有効にすると、`operationId` の重複を検出し、必要に応じて命名形式も指定できます。 [SQLとOpenAPIの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/resource-checks.md)

アップグレードするには、POMのプラグインのバージョンを `0.3.0` に変更し、`./mvnw verify` を実行します。`check` の既定の規約セットは `java` です。`layered`、SQL、OpenAPIをすでに使っている場合は、検査範囲の拡張によって新しい違反が出ることがあります。アップグレード時に有効な規約とSARIFの結果を確認してください。 [Mavenの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/architecture.md#規約セットの選択)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.3.0/) · [0.2.1からの差分](https://github.com/netakiryosuke/spring-api-harness/compare/v0.2.1...v0.3.0)
