# spring-api-harness

[English](README.md)

Spring BootアプリのJava規約、SQL、依存関係の変更をビルド時に検査するMavenプラグインです。

## 自分のプロジェクトで使う

アプリの `pom.xml` の `build/plugins` に追加し、JDK 25とMaven Wrapper 3.10.2で `./mvnw verify` を実行します。Windowsでは `.\mvnw.cmd verify` を使います。Java 8・17向けのソースも、MavenをJDK 25で起動して検査できます。

```xml
<plugin>
  <groupId>io.github.netakiryosuke</groupId>
  <artifactId>spring-api-harness-maven-plugin</artifactId>
  <version>0.4.0</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

既定の `check` は、本番・テストのJavaソースで `var` の宣言とstatic importを検査します。 [Maven Centralの公開版](https://central.sonatype.com/artifact/io.github.netakiryosuke/spring-api-harness-maven-plugin/0.4.0)

## 規約を選ぶ・調整する

`ruleSets` で `java`、`java-quality`、`layered`、`ddd`、`spring`、`testing` を選べます。`layered` または `ddd` を使う場合は `basePackage` も指定します。たとえば層の依存を検査し、`application.gateway` をPortとして扱うには、プラグインに次の設定を追加します。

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

対応するパッケージ名や命名パターンは `ruleSettings` で調整できます。無効化を許可している規約は `disabledRules`、SQL・OpenAPIの規約選択は `resourceRules` を使います。 [設定項目の一覧](docs/architecture.md#規約セットの選択)・[varを許可するPOM例](docs/architecture.md#個別のjava規約を外す)・[利用側CIの設定例](docs/ci-governance.md#consumer-workflow-example)

`0.4.0` で追加したimport、四層の存在確認、リクエストボディのBean Validation制約の検査は、リリースノートと設定方法を参照してください。 [0.4.0のリリースノート](CHANGELOG.ja.md#040)・[設定方法](docs/architecture.md#040で追加した検査)

## SQLを検査する

`JdbcClient` などのSpring JDBCやJPAのネイティブクエリを検査するには、同じプラグインの `executions` に追加します。`sqlDialect` は利用するデータベースに合わせます。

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

SQLキーワードの小文字（CP01）、1文字の表別名（AL06）などを検出します。対応OSではPythonとSQLFluffを自動取得します。初回はGitHub ReleasesとPyPIに接続します。独立した `.sql` ファイルやOpenAPI文書には `check-resources` を使います。 [SQL・OpenAPIの設定例と対応環境](docs/resource-checks.md)

## 結果を見る

| Goal | 検査・生成するもの | `target/spring-api-harness/` 以下の出力 |
| --- | --- | --- |
| `check` | POMで選んだJava、Spring、テスト、アーキテクチャの規約 | `results.sarif` |
| `check-build` | 有効なMavenビルド設定の規約 | `maven.sarif` |
| `check-java-sql` | Javaに書いたSQL | `java-sql.sarif` |
| `check-resources` | 指定したSQLファイル・OpenAPI文書 | `sql.sarif` または `openapi.sarif` |
| `check-diff` | Gitの2コミット間のMaven依存・ビルド・CI設定の変更 | `diff.sarif` |
| `catalog` | 規約ID、説明、修正指針、例外申請の可否 | `catalog.md` |

未解決の違反（`FAIL`）や検証エラー（`ERROR`）があるとビルドが失敗します。個別申請が可能な規約では、人間が承認した違反だけを `.harness/exceptions.json` に記録し、以後の検査で `WAIVED` として扱えます。 [例外の登録と利用側CI](docs/ci-governance.md)

## 開発・公開

- [規約表と各規約の詳細](docs/rules.md)
- [パッケージ構成と規約の追加手順](docs/rule-design.md)
- [開発状況とレビュー待ち](docs/mvp.md)
- [リリースノート](CHANGELOG.ja.md)
- [Maven Centralへの公開手順](docs/releasing.md)・[技術調査の記録](docs/research.md)・[依頼の原文](PROMPT.md)
- [MITライセンス](LICENSE)
