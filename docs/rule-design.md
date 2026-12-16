# 規約の保守と追加

## 規約が増えるとき

規約は、変更を一緒に読むセットのパッケージに置く。ハーネス全体で登録する単位はセット。カタログと実行は同じセット定義から規約IDを取得する。静的検査では、予定した規約に結果がちょうど1件返ることを確認する。欠落、重複、予定外の結果はERRORになる。 [組み込みセットの登録](../src/main/java/io/github/netakiryosuke/harness/rules/RuleCatalog.java)・[静的検査の結果照合](../src/main/java/io/github/netakiryosuke/harness/rules/StaticRuleSet.java)

| 追加する規約 | 編集する場所 |
| --- | --- |
| Javaの宣言や構文 | `rules/java` に定義と判定を置く。型が必要な規約は `JavaAnalysis` で同一モジュールの本番・テストソースを共有する |
| レイヤー間の依存 | `rules/layered/LayeredRules.java` に定義と対応する `ArchRule` を置く。モジュールごとに一度読み込んだクラス集合を共有する |
| SQLFluff・Spectralの標準規約 | `rules/sql/SqlRules.java` または `rules/openapi/OpenApiRules.java` に既存ツールのIDを登録する。標準値を変える場合はアダプターの設定を変更する |
| DDD、Spring、テスト | `rules/ddd`、`rules/spring`、`rules/testing` にそれぞれの型・構成を判定する実装を置く |
| POM・CIなどの変更 | `rules/dependencies` に定義と差分判定を置く。`DiffMojo` はGitの変更対象と確定コミットの入力を取り扱う |

規約には、判定する条件と理由をJavadocに書く。同じ入力と目的の単純な規約は同じファイルにまとめ、独自の走査が大きくなったときに実装を分ける。たとえば `var` の検出は、Java規約セット内の `ExplicitTypeCheck` が担当する。 [Java規約](../src/main/java/io/github/netakiryosuke/harness/rules/java/JavaRules.java)・[レイヤー依存規約](../src/main/java/io/github/netakiryosuke/harness/rules/layered/LayeredRules.java)

`check` の `ruleSettings` に設定を追加する場合は、名前と値の変換方法を `RuleSettings.Key<T>` にまとめ、定義元の `StaticRuleSet.settingKeys` に一度だけ登録する。複数のセットで設定を共有する場合は、[Domainの設定](../src/main/java/io/github/netakiryosuke/harness/rules/ddd/DomainSettings.java) のように既定値の決め方も共有する。値は規約が最初に参照したときに変換し、そのモジュールの検査中だけ再利用する。

検査結果は `CheckResult.completed`、`skipped`、`error` で生成する。未承認の違反が一件でもあればFAIL、全件が承認された場合だけWAIVEDになる。SKIPPEDとERRORには理由を付ける。途中で解析に失敗した場合はERRORに検出済みの違反を添えられるが、その実行では承認を適用しない。

## 例外承認の対象を決める

規約ごとに、どの変更で再承認が必要かを決める。診断の行・列と台帳の `target`・`fingerprint` は別々に検証する。Javaの型解析では `JavaAnalysis.Unit.finding` が [JavaStatement](../src/main/java/io/github/netakiryosuke/harness/rules/java/JavaStatement.java) を使い、文や宣言を基準に位置を求める。ソース本文は指紋の計算に使い、台帳の対象名には含めない。

同じ違反の行移動、対象の変更、同じ違反の複製をテストする。重複した指紋は `Approvals.apply` が照合対象から外す。対象が定まらないときは指紋を付けずに報告する。 [検査別の照合範囲](ci-governance.md#開発版で承認を引き継ぐ条件)

ApplicationのDTO・Commandのうち、recordはコンポーネントの宣言順がコンストラクタの引数に対応する。ArchUnitのフィールド集合からは順序を取得できないため、[ContractSignature](../src/main/java/io/github/netakiryosuke/harness/rules/layered/ContractSignature.java) で対象のクラスファイルの `Record` 属性を読む。ArchUnitに同梱されたASMを使っているため、ArchUnitの更新時は同じ型のコンポーネントを入れ替えるテストで動作を確認する。

## Spring規約の追加先

[SpringRules](../src/main/java/io/github/netakiryosuke/harness/rules/spring/SpringRules.java) に規約を登録する。プロキシを経由できるかは `ProxyBoundaryCheck`、DBへの書き込みにトランザクション境界があるかは `TransactionBoundaryCheck` が判定する。両者が使うオーバーライドと自己呼び出しの判定は `AdviceBoundaryCheck` に置く。

HTTP Mappingを使う規約は `HTTP_RULES` にも追加し、`HttpHandlerCheck` で判定する。[ControllerMappings](../src/main/java/io/github/netakiryosuke/harness/rules/spring/ControllerMappings.java) はメソッドの宣言と型を具体的なControllerごとに解決する。解決結果は同じモジュールの検査中だけ共有し、診断とエラーは規約ごとに記録する。

テストは [規約セットごとのテスト](../src/test/java/io/github/netakiryosuke/harness/rules/spring/) に追加する。`RuleSetTestSupport` を使うと、一時ディレクトリでサンプルのソースと検査入力を用意できる。

## 追加時の確認

1. 安定した規約IDと版を決める。既存ツールにIDがあれば、`sqlfluff.CP01` のようにツール名を付ける。廃止済みのIDは再利用しない。
2. セット内に規約と実装を登録し、準拠例・違反例をテストする。規約定義では例の言語名と検出例・準拠例の本文を `RuleExample` にまとめ、特定の方言や設定が前提ならコメントで示す。`catalog` が各例をコードブロックに整形する。SQLファイルとJava内SQLは同じSQL規約を使う。SQLFluffで実行された規約の選択が登録と一致することも確かめる。
3. `./mvnw verify` を実行し、カタログの規約ID、SARIFの診断位置、承認指紋、終了コードを確認する。意味を維持した移動では、既存の規約IDと版を維持する。

実装済みの規約一覧は、アプリから `./mvnw io.github.netakiryosuke:spring-api-harness-maven-plugin:0.5.0:catalog` を実行すると確認できる。出力先は `target/spring-api-harness/catalog.md`。 [例外の単位と承認台帳](ci-governance.md)・[規約原案](../PROMPT.md#8-実現したい規約の例)

リポジトリで公開する規約表も、同じ規約定義から生成する。規約を変更したときは、リポジトリのルートで開発版をローカルにインストールし、次のコマンドで表と詳細を更新する。 [公開用規約一覧](rules.md)

```sh
./mvnw -B -ntp -DskipTests -Dinvoker.skip install
./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:catalog -Dharness.catalogOutput=docs/rules.md
```
