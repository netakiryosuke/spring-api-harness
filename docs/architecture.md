# アーキテクチャとMaven設定

ハーネスは単一のMavenプラグインとして配布する。検査したい対象に応じて、利用側のPOMでGoalを指定する。ローカルとCIで同じGoalを呼び、SARIFと終了コードを利用する。

| 場所 | 責務 |
| --- | --- |
| `harness` | MavenのGoal、ビルド設定からの入力解決、外部解析器の起動、例外照合とSARIF出力 |
| `harness.rules` | 規約定義と検査結果、組み込みセットの登録、規約IDの索引、静的検査と結果の照合 |
| `harness.rules.java`・`harness.rules.layered` | Javaの構文とレイヤー依存の規約。解析入力をセット内で共有する |
| `harness.rules.sql`・`harness.rules.openapi`・`harness.rules.dependencies` | 外部解析器の規約ID、Java内SQLの抽出、POMの依存差分 |

MavenのGoalが入力と検査設定を解決し、規約セットを呼ぶ。規約の実装はMavenのプロジェクト設定を参照せず、解析に必要なファイルや設定を引数に取る。検査後、例外台帳を照合して結果を出力する。 [規約を追加する手順](rule-design.md)・[CIと例外承認](ci-governance.md)

## Mavenとの接続

Java規約とレイヤー依存を検査する場合は、[READMEのプラグイン設定](../README.ja.md#自分のプロジェクトで使う)へ次を追加する。`basePackage` はレイヤーの親パッケージに合わせる。

```xml
<configuration>
  <ruleSets>
    <ruleSet>java</ruleSet>
    <ruleSet>layered</ruleSet>
  </ruleSets>
  <basePackage>com.example.orders</basePackage>
</configuration>
```

この例では `com.example.orders.domain` から同じベースパッケージの `application`・`infrastructure`・`presentation` への静的依存を検査する。各モジュールで実行し、レイヤー依存には再パッケージ前のクラスを使う。 `pom` パッケージの親モジュールはSKIPPEDとし、Git差分検査では親POMも対象に含める。

`check-diff` は、Gitの比較元と比較先を指定する独立したGoal。SQL、OpenAPIは目的に応じて別のGoalを選ぶ。 [差分検査とCIの設定例](ci-governance.md#consumer-workflow-example)・[SQLとOpenAPIの設定例](resource-checks.md)
