# リリースノート

[English](CHANGELOG.md)

このリリースノートは0.3.0から記録しています。以前の版は [GitHub Releases](https://github.com/netakiryosuke/spring-api-harness/releases) で確認できます。

## 0.5.0

- Java、SQL、OpenAPI、Mavenビルド、Git差分の全62規約を `disabledRules` で無効化できるようにしました。指定した規約は `SKIPPED` になり、全件を指定したGoalは検査を省略します。 [設定方法](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/architecture.md#規約を無効にする)
- PRの差分検査用Actionを `.github/actions/check-diff` へ移し、`disabled-rules` 入力を追加しました。アップグレード時は利用側の `uses:` にこのディレクトリを含めてください。 [ワークフロー例](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/ci-governance.md#prの差分検査)
- 自動生成する規約表に、規約の選択設定と違反ごとの例外申請の可否を掲載します。 [規約表](https://github.com/netakiryosuke/spring-api-harness/blob/v0.5.0/docs/rules.md)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.5.0/) · [0.4.0からの差分](https://github.com/netakiryosuke/spring-api-harness/compare/v0.4.0...v0.5.0)

## 0.4.0

- 既定の `java` セットに `java.no-static-import` を追加しました。本番・テストソースで個別指定とワイルドカードのstatic importを検出します。通常のワイルドカードimportは引き続き使えます。`java-quality` セットには、安全にパッケージ名を省ける型参照を検出する `java.unnecessary-qualified-type` を追加しました。 [規約一覧](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/rules.md)
- 四層それぞれのパッケージに本番の型があるかを、`layered.requireFourLayers` で選択して検査できるようにしました。`spring` セットでは、`@RequestBody` 引数に使うアプリケーションの型にBean Validation制約があるかを検査します。 [設定方法](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/architecture.md#040で追加した検査)
- コンソールの診断で解析器から取得できる行・列番号を表示します。カタログの規約数は62件になりました。 [診断と例外申請](https://github.com/netakiryosuke/spring-api-harness/blob/v0.4.0/docs/ci-governance.md#エージェントが開発中に行うこと)

`0.3.0` から更新するには、POMのプラグインのバージョンを `0.4.0` に変更し、`./mvnw verify` を実行します。既定の `java` セットでは、JUnitのアサーションなどのstatic importも新たに違反になります。たとえば `Assertions` をimportし、`Assertions.assertEquals(...)` と書けます。`java-quality` や `spring` をすでに選択している場合は、それぞれの追加規約も適用されます。

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.4.0/) · [0.3.0からの差分](https://github.com/netakiryosuke/spring-api-harness/compare/v0.3.0...v0.4.0)

## 0.3.0 (2026-12-07)

- `java-quality`、`ddd`、`spring`、`testing` を選択できるようにしました。`layered` にはレイヤー間の依存方向、循環依存、Application層の契約の検査を追加しました。`catalog` Goalでは、58件の規約の判定内容、修正方法、例外申請の可否を確認できます。 [規約一覧](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/rules.md)
- Mavenのビルド設定を検査する `check-build` を追加しました。`check-diff` では直接依存に加え、Mavenのビルド設定、Maven Wrapper、ハーネスやCI設定の変更も検出します。 [ビルドとCIの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/ci-governance.md)
- SQLに、表別名の `AS`、複数表を参照するクエリの列修飾、JOINの種類と条件、カンマ結合、`SELECT` のワイルドカードの検査を追加しました。SQLファイルとJava内SQLに同じ規約を適用します。OpenAPI検査を有効にすると、`operationId` の重複を検出し、必要に応じて命名形式も指定できます。 [SQLとOpenAPIの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/resource-checks.md)

アップグレードするには、POMのプラグインのバージョンを `0.3.0` に変更し、`./mvnw verify` を実行します。`check` の既定の規約セットは `java` です。`layered`、SQL、OpenAPIをすでに使っている場合は、検査範囲の拡張によって新しい違反が出ることがあります。アップグレード時に有効な規約とSARIFの結果を確認してください。 [Mavenの設定](https://github.com/netakiryosuke/spring-api-harness/blob/v0.3.0/docs/architecture.md#規約セットの選択)

[Maven Central](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.3.0/) · [0.2.1からの差分](https://github.com/netakiryosuke/spring-api-harness/compare/v0.2.1...v0.3.0)
