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

`java` に加えて `java-quality`、`layered`、`ddd`、`spring`、`testing` を選べる。`check` に `ruleSets` を指定しなければ `java` を使う。`check-build` を `verify` に登録すると、有効なMavenモデルの規約も検査できる。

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

`ruleSettings` に未知のキーがある場合は、キー名を列挙してERRORにする。親POMからの設定の継承やセット間の共有に対応するため、未選択のセットの既知のキーも受け付ける。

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

型解析では利用側のソースレベルとコンパイル用クラスパスを使用し、注釈プロセッサーは再実行しない。Lombokなどによるソース書き換えを再現できず型を解決できない場合はERRORとなる。テストセットはMavenのテストソースを検査する。 [規約を追加する手順](rule-design.md)

本番とテストのソースレベルを別々に判定する。`release`・`source` の指定がない場合は、利用側のMaven Compiler Pluginの各Goalから既定値を取得する。`java.text-block` はJava 15以上と確認できるソースだけを検査する。

`layered.application-contract` は、Application直下とその配下で、DTO用に設定したパッケージ、または `Dto`・`DTO`・`Command` で終わる型名を検査する。既定の専用パッケージは `application.dto` と `application.command`。宣言されたPortとその契約型は許容する。規約への違反は個別に申請できる。 [規約表](rules.md#layeredapplication-contract)

DTO・入力検査とRESTパスの検査は、Controllerの実装に対応するインターフェースのMappingも参照する。JPA Enumの検査では、`@MappedSuperclass` のアクセス方式をソース上のマッピング注釈から判定できる場合にその永続化属性も確認する。

プロキシ検査は、静的に確認できる `application` の設定と型に付いた `@Proxyable` を読み、Spring Bootの既定はクラスベースとして扱う。外部設定やBeanファクトリーで方式を指定するプロジェクトは、必要に応じて `spring.proxyTargetClass` にその実効値を設定する。プレースホルダーなどで方式を確定できない場合も、自己呼び出しと、どちらの方式でもAdviceを適用できない宣言は検査する。 [Spring Bootのプロキシ方式](https://docs.spring.io/spring-boot/reference/features/aop.html)・[Springのプロキシ機構](https://docs.spring.io/spring-framework/reference/core/aop/proxying.html)

`final` なコンポーネントが `@Transactional` や `@Async` の付いたメソッドを継承している場合も、プロキシが必要なBeanの型で判定する。継承先で実装したインターフェース経由で呼び出せる場合はJDKプロキシを利用できる。

## 規約を無効にする

プロジェクトで `var` を使う方針なら、`check` の `disabledRules` に `java.no-var` を追加して `SKIPPED` にできる。この例では `java-quality` の検査も選択しているため、ほかの違反は引き続き報告される。

```xml
<configuration>
  <ruleSets>
    <ruleSet>java</ruleSet>
    <ruleSet>java-quality</ruleSet>
  </ruleSets>
  <disabledRules>
    <disabledRule>java.no-var</disabledRule>
  </disabledRules>
</configuration>
```

`disabledRules` は `check`、`check-build`、`check-java-sql`、`check-resources`、`check-diff` に共通する。POMのプラグイン設定または実行設定で、対象の規約IDを列挙する。コマンドラインでは `-Dharness.disabledRules=規約ID,規約ID` を使える。指定した規約は `SKIPPED` となり、全件を指定したGoalではルールの検査を省略する。人間による違反ごとの例外承認は `WAIVED` として記録する。 [個別の例外申請とGit差分検査](ci-governance.md)

SQL・OpenAPIで `resourceRules` を併用する場合は、選択した規約のうち `disabledRules` に指定したものを外す。 [規約表](rules.md)

## JavaとSpringの検査

### 開発版で広げた検査範囲

- [AssertJの検証](rules.md#testingno-discarded-assert-that) は、テストソースで `org.assertj.core.api` の `assertThat` を単独の文として呼んだ場合に報告する。戻り値を使うチェーン、代入、引数、returnは対象外。検証オブジェクトを渡した先の処理は追跡しない。
- [必須のパス変数](rules.md#springrequired-path-variable) は、クラスとメソッドのパスを組み合わせた結果が一つに確定する場合に、`@PathVariable` の `name`、`value`、省略時はソース上の引数名を照合する。`required=false`、`Optional`、名前のない `Map`、複数のパス、外部設定や正規表現を含むパスは対象外。[Spring MVCの省略可能な引数](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-methods/typeconversion.html) に合わせ、実行時に参照できる引数の宣言注釈 `@Nullable` と、参照型の最上位に付いたJSpecifyの `@Nullable` も除く。`spring.pathPattern` の設定は不要。
- [JDBCの更新件数](rules.md#springjdbc-update-count) は `JdbcClient.sql(...).update()`、`JdbcOperations` と `NamedParameterJdbcOperations` の `update` が返す件数を単独の文で捨てる場合に報告する。SQLのリテラルまたは定数が `INSERT`、`UPDATE`、`DELETE`、`MERGE` で始まる場合が対象。DDL、バッチ、生成キー取得、動的SQL、先頭がコメントやCTEのSQLは対象外。期待件数は利用側の契約に従って検証する。
- [型付き設定](rules.md#springstructured-properties) は業務コードで `Environment` の `getProperty` または `getRequiredProperty` に文字列リテラルを渡す場合に報告する。設定クラス、`config` 層、`@Bean` メソッドはこの直接参照の検査から除く。
- [トランザクション境界](rules.md#springtransaction-boundary) は、既知のDB書き込みに加えて、`Iterable.forEach` と `Map.forEach` に直接渡した同期処理も確認する。`Stream.forEach` と `forEachOrdered` は、`Collection.stream()`、`Stream.of(...)` などの生成処理や明示的な `sequential()` から逐次実行を確認できる場合に限り、直接渡したラムダ式・メソッド参照をたどる。並列実行、実行方式が不明なStream、遅延実行される中間操作のコールバックは対象外。
- [現在時刻](rules.md#dddclock) はApplicationとDomainで `Instant::now` などの参照先も確認する。`Clock` を受け取るオーバーロードは許容する。
- [例外の原因](rules.md#javaexception-cause) は、catchした例外を別の例外のコンストラクタ経由で渡す形も認識する。`Throwable` またはそのサブタイプを取る仮引数をたどる。[例外をデータとして受け取るコンストラクタ](https://docs.oracle.com/en/java/javase/24/docs/api/java.management/javax/management/BadAttributeValueExpException.html) の `Object` 引数やメッセージだけに渡す場合は報告する。独自コンストラクタの実装までは解析しない。
- [リソース解放](rules.md#javaclose-resource) は、同じブロックで取得後に `if` や `synchronized` から解放を飛び越えてreturnする場合も報告する。try-with-resourcesや `finally` で解放する場合と、リソース自体を返す場合を区別する。`finally` で別の値を返して所有権の移譲を取り消すと、解放漏れになり得る。ループ、switch、暗黙の例外を含む全経路の解放保証は行わない。

### import・レイヤー・入力制約

Javaのimportに関する両方の規約を使うには、`check` の `ruleSets` に `java` と `java-quality` を指定する。`java` は既定のセットで、static importの検査を含む。`java-quality` は型解決を使い、既存の参照先を保ったままパッケージ名を省ける場合を検出する。入れ子の型は `java.util.Map.Entry` から `Map.Entry` にできるかを判定する。同名の型や変数で名前解決が曖昧になる箇所は許容する。両方とも本番・テストソースを検査し、診断単位の例外申請が可能。 [static importの規約](rules.md#javano-static-import)・[完全修飾型名の規約](rules.md#javaunnecessary-qualified-type)

四層を同じモジュールで構成する場合は、`layered` を選んだ上で `ruleSettings` に `<layered.requireFourLayers>true</layered.requireFourLayers>` を指定する。`basePackage` 直下の `presentation`、`application`、`domain`、`infrastructure` とその配下に、本番ソースからコンパイルされた型が一件以上ずつ必要。指定しない場合はSKIPPED。不足する層ごとに診断を出す。 [四層の存在を確認する規約](rules.md#layeredfour-layers)

`spring` は、Controllerの `@RequestBody` が使うアプリケーションのクラス・recordを検査する。型、フィールド、getter、コンテナ要素、または `@Valid` でたどれるプロパティにBean Validationの制約が必要。制約が不要なボディは診断単位で例外申請できる。制約を実行するための引数の `@Valid`・`@Validated` は `spring.rest-input` が検査する。制約のグループや実行時のValidator設定はアプリ側のテストで確認する。 [ボディ型の制約規約](rules.md#springrequest-body-constraints)・[Spring MVCの検証](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html)
