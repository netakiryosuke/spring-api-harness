# アーキテクチャとMaven設定

ハーネスは単一のMavenプラグインとして配布する。検査したい対象に応じて、利用側のPOMでGoalを指定する。ローカルとCIで同じGoalを呼び、SARIFと終了コードを利用する。

| 場所 | 責務 |
| --- | --- |
| `harness` | MavenのGoal、ビルド設定からの入力解決、外部解析器の起動、例外照合とSARIF出力 |
| `harness.rules` | 規約定義と検査結果、組み込みセットの登録、規約IDの索引、静的検査と結果の照合 |
| `harness.rules.java`・`harness.rules.layered` | Javaの構文・型解析とレイヤーの依存規約 |
| `harness.rules.ddd`・`harness.rules.spring`・`harness.rules.testing` | Domainの型やRepository、Springの構成とHTTP境界、テストソースの規約。型解析を同じモジュール内で共有する |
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

## 規約セットの選択

現行ソースからビルドしたプラグインでは、`java` に加えて `java-quality`、`layered`、`ddd`、`spring`、`testing` を選べる。`check` に `ruleSets` を指定しなければ `java` を使う。`check-build` を `verify` に登録すると、有効なMavenモデルの規約も検査できる。

```xml
<configuration>
  <ruleSets>
    <ruleSet>java</ruleSet>
    <ruleSet>java-quality</ruleSet>
    <ruleSet>layered</ruleSet>
    <ruleSet>ddd</ruleSet>
    <ruleSet>spring</ruleSet>
    <ruleSet>testing</ruleSet>
  </ruleSets>
  <basePackage>com.example.orders</basePackage>
  <ruleSettings>
    <ddd.ports>com.example.orders.application.gateway</ddd.ports>
    <ddd.portContracts>com.example.orders.application.gateway.contract</ddd.portContracts>
    <spring.pathPattern>/(?:v[0-9]+/)?[a-z][a-z0-9/-]*</spring.pathPattern>
  </ruleSettings>
</configuration>
```

| 設定 | 用途 |
| --- | --- |
| `ddd.entities`、`ddd.valueObjects`、`ddd.aggregates`、`ddd.services`、`ddd.repositories` | Domainの役割を識別するパッケージ。カンマ区切りで指定できる。既定は `basePackage.domain` 以下の `entity`、`valueobject`、`aggregate`、`service`、`repository` |
| `ddd.ports`、`ddd.portContracts` | ApplicationPortのインターフェースと契約型のパッケージ。既定は `basePackage.application.port` とその `contract` 配下 |
| `ddd.externalSdkPackages`、`ddd.enumStorage` | 追加でInfrastructureに制限するSDKパッケージと、Enumの保存形式。保存形式は `string`、`ordinal`、`converter` から選ぶ。省略時は保存形式を検査しない |
| `layered.applicationDtoPackages`、`layered.foreignInternalPackages`、`layered.slicePattern` | Applicationの独自DTO、依存を禁じる他モジュールの内部パッケージ、ArchUnitで循環を調べるスライス。内部パッケージの指定がなければモジュール境界規約はSKIPPED |
| `spring.restDtoPackages`、`spring.pathPattern`、`spring.pathVariablePattern` | 追加で専用DTOとみなすパッケージ、型とメソッドを結合したAPIパス、パス変数名の正規表現。命名の正規表現は未指定時に強制しない |
| `spring.durationProperties`、`spring.sizeProperties`、`spring.adviceMode`、`spring.proxyTargetClass` | `Duration`／`DataSize` を使う設定フィールド名のカンマ区切り指定、`aspectj` 使用時のプロキシ検査の除外、明示的なプロキシ方式の指定（`true` はクラスベース、`false` はJDK） |
| `spring.configurationDirectory`、`testing.resourceRoots` | Springの設定ファイルを探すディレクトリと、`@Sql` が参照するリソースのディレクトリ。`testing.resourceRoots` はOSのパス区切り文字で指定する |
| `requireSpringBootManagement`、`versionPropertyCoordinates` | `check-build` がSpring Bootの依存管理を必須とするかと、明示版をプロパティ化する `groupId:artifactId` のリスト。`ruleSettings` の外側で設定する |

型解析では利用側のソースレベルとコンパイル用クラスパスを使用し、注釈プロセッサーは再実行しない。Lombokなどによるソース書き換えを再現できず型を解決できない場合はERRORとなる。テキストブロックは利用側のJava 15以上で判定する。テストセットはMavenのテストソースを検査する。 [規約を追加する手順](rule-design.md)

`layered.application-contract` は、Application直下とその配下で、DTO用に設定したパッケージ、または `Dto`・`DTO`・`Command` で終わる型名を検査する。既定の専用パッケージは `application.dto` と `application.command`。宣言されたPortとその契約型は許容する。規約への違反は個別に申請できる。四層の存在確認は保留中。 [規約表](rules.md#layeredapplication-contract)・[保留項目](mvp.md#レビュー待ちと引き継ぎ)

トランザクション境界の検査は、既知のDB書き込みに加えて、`Iterable.forEach` と `Map.forEach` に直接渡した同期処理も確認する。DTO・入力検査とRESTパスの検査は、Controllerの実装に対応するインターフェースのMappingも参照する。JPA Enumの検査では、`@MappedSuperclass` のアクセス方式をソース上のマッピング注釈から判定できる場合にその永続化属性も確認する。

プロキシ検査は、静的に確認できる `application` の設定と型に付いた `@Proxyable` を読み、Spring Bootの既定はクラスベースとして扱う。外部設定やBeanファクトリーで方式を指定するプロジェクトは、必要に応じて `spring.proxyTargetClass` にその実効値を設定する。プレースホルダーなどで方式を確定できない場合も、自己呼び出しと、どちらの方式でもAdviceを適用できない宣言は検査する。 [Spring Bootのプロキシ方式](https://docs.spring.io/spring-boot/reference/features/aop.html)・[Springのプロキシ機構](https://docs.spring.io/spring-framework/reference/core/aop/proxying.html)
