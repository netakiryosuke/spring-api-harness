# spring-api-harness

[English](README.md)

Spring BootアプリのJava規約、SQL、依存関係の変更をビルド時に検査するMavenプラグインです。

## 自分のプロジェクトで使う

アプリの `pom.xml` の `build/plugins` に追加し、JDK 25とMaven Wrapper 3.10.2で `./mvnw verify` を実行します。Windowsでは `.\mvnw.cmd verify` を使います。Java 8・17向けのソースも、MavenをJDK 25で起動して検査できます。

```xml
<plugin>
  <groupId>io.github.netakiryosuke</groupId>
  <artifactId>spring-api-harness-maven-plugin</artifactId>
  <version>0.2.1</version>
  <executions>
    <execution>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

既定の `check` は、メイン・テストのJavaソースで型推論の `var` を検査します。Domain層から他レイヤーへの依存も調べるには、`layered` を有効にして `basePackage` を指定します。 [レイヤー検査のPOM例](docs/architecture.md#mavenとの接続)・[Maven Centralの公開版](https://central.sonatype.com/artifact/io.github.netakiryosuke/spring-api-harness-maven-plugin/0.2.1)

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

SQLキーワードの小文字（CP01）と1文字の表別名（AL06）を検出します。`0.2.1` は対応OSでPythonとSQLFluffを自動取得するため、利用者によるPythonやvenvの準備は不要です。初回はGitHub ReleasesとPyPIに接続します。独立した `.sql` ファイルには `check-resources` を使います。 [SQLファイルの設定例・対応環境](docs/resource-checks.md)

## 結果を見る

| Goal | 検査・生成するもの | `target/spring-api-harness/` 以下の出力 |
| --- | --- | --- |
| `check` | Java規約・Domainの依存方向 | `results.sarif` |
| `check-java-sql` | Javaに書いたSQL | `java-sql.sarif` |
| `check-resources` | 指定したSQLファイル・OpenAPI文書 | `sql.sarif` または `openapi.sarif` |
| `check-diff` | Gitの2コミット間のMaven直接依存の変更 | `diff.sarif` |
| `catalog` | 規約ID、説明、修正指針、例外申請の可否 | `catalog.md` |

未解決の違反（`FAIL`）や検証エラー（`ERROR`）があるとビルドが失敗します。個別申請が可能な規約では、人間が承認した違反だけを `.harness/exceptions.json` に記録し、以後の検査で `WAIVED` として扱えます。 [例外の登録と利用側CI](docs/ci-governance.md)

## 開発・公開

- [規約表と各規約の詳細](docs/rules.md)
- [開発版の規約セットとMaven設定](docs/architecture.md#規約セットの選択)
- [パッケージ構成と規約の追加手順](docs/rule-design.md)
- [開発状況とレビュー待ち](docs/mvp.md)
- [リリースノート](CHANGELOG.ja.md)
- [Maven Centralへの公開手順](docs/releasing.md)・[技術調査の記録](docs/research.md)・[依頼の原文](PROMPT.md)
- [MITライセンス](LICENSE)
