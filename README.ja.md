# spring-api-harness

[English](README.md)

Spring BootのAPIで採用した規約をビルド時に検証するMavenプラグインです。開発者もコーディングエージェントも、ローカルとCIで同じ規約ID、診断、終了コードを確認できます。プラグインと解析ライブラリはアプリの実行時依存に入りません。

## 自分のプロジェクトで使う

1. **開発版をインストールする。** 現在はMaven Centralでの正式公開前です。利用したい検査を含むハーネスのチェックアウトで次のコマンドをJDK 25で実行すると、ローカルのMavenリポジトリに `0.1.0-SNAPSHOT` が入ります。Windowsでは `./mvnw` を `.\mvnw.cmd` に読み替えてください。

   ```sh
   ./mvnw install
   ```

2. **アプリのPOMで検査を選ぶ。** レイヤードアーキテクチャを採用する場合は、次の設定をアプリの `build/plugins` に追加します。`com.example.orders` は、アプリの `domain`、`application`、`infrastructure`、`presentation` が属する親パッケージに置き換えてください。レイヤーの検査にはコンパイル済みのDomainクラスが必要です。既定の `java` セットだけを使う場合は `configuration` 全体を省略できます。

   ```xml
   <plugin>
     <groupId>io.github.netakiryosuke</groupId>
     <artifactId>spring-api-harness-maven-plugin</artifactId>
     <version>0.1.0-SNAPSHOT</version>
     <executions>
       <execution>
         <id>check-layers</id>
         <goals>
           <goal>check</goal>
         </goals>
         <configuration>
           <ruleSets>
             <ruleSet>java</ruleSet>
             <ruleSet>layered</ruleSet>
           </ruleSets>
           <basePackage>com.example.orders</basePackage>
         </configuration>
       </execution>
     </executions>
   </plugin>
   ```

3. **アプリをビルドする。** アプリのルートでMaven Wrapper 3.10.2とJDK 25を使い、`./mvnw verify` を実行します。たとえば `domain.Order` が `infrastructure.OrderDao` を参照するとビルドが失敗し、該当モジュールの `target/spring-api-harness/results.sarif` に規約と診断が残ります。Java 8・17向けのクラスも、MavenをJDK 25で起動して検証しています。

### Javaに書いたSQL・外部SQLファイルを検査する

Spring JDBCに渡すSQLやJPAのネイティブクエリを検査するには、プラグインの `executions` に次を追加します。各モジュールのmain Javaソースを走査します。たとえば `jdbcClient.sql("select a.id FROM accounts AS a")` はSQLの2規約に違反し、`target/spring-api-harness/java-sql.sarif` にJavaファイルと行が出ます。JPQLは対象外です。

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

独立したSQLファイルも検査したい場合は、次のexecutionを使います。どちらか単独でも、両方一緒でも使えます。方言はデータベースに合わせ、SQLファイルはモジュールのPOMからの相対パスで指定してください。

```xml
<execution>
  <id>check-sql</id>
  <goals>
    <goal>check-resources</goal>
  </goals>
  <configuration>
    <resourceSet>sql</resourceSet>
    <sqlDialect>postgres</sqlDialect>
    <files>
      <file>src/main/resources/sql/orders.sql</file>
    </files>
  </configuration>
</execution>
```

Linux・macOSでは、アプリのルートで次のようにSQLFluffを用意して実行します。Windowsでは仮想環境の `Scripts\python.exe` とWindows用Maven Wrapperを使います。

```sh
python3 -m venv .venv
.venv/bin/python -m pip install sqlfluff==4.5.0
./mvnw verify "-Dharness.python=$PWD/.venv/bin/python"
```

たとえば `select a.id FROM accounts AS a;` はCP01（キーワードが小文字）とAL06（表の別名が1文字）で失敗し、`SELECT accounts.id FROM accounts;` は両方通ります。AL06が検証するのは長さなので、`accounts AS acc` も通ります。結果は `target/spring-api-harness/sql.sarif` に出ます。OpenAPIは仕様書を管理していて検査したいときだけ追加します。[SQLとOpenAPIの設定](docs/resource-checks.md)

### Goal・検証結果・例外

| Goal | 検査・生成するもの | 出力先（`target/spring-api-harness/` 以下） |
| --- | --- | --- |
| `check` | 本番・テストのJavaソースの型の明示（既定の `java`）とDomainから他層への依存（`layered`） | `results.sarif` |
| `check-java-sql` | main Javaソースに書かれたSpring JDBC・JPAネイティブSQL | `java-sql.sarif` |
| `check-resources` | 指定したSQLファイルまたはOpenAPI文書 | `sql.sarif` または `openapi.sarif` |
| `check-diff` | Gitの2コミット間でのMavenの直接依存の変更 | `diff.sarif` |
| `catalog` | 規約ID、説明、修正指針 | `catalog.md` |

実装済み規約は `Rule.java` で確認できます。各項目のJavadocに検査範囲と実装先を記載しています。SQLとOpenAPIの具体的な設定もソースから確認できます。[規約定義](src/main/java/io/github/netakiryosuke/harness/Rule.java)・[SQLFluffの設定](src/main/resources/io/github/netakiryosuke/harness/sql.py)・[Spectralの規約セット](src/main/resources/io/github/netakiryosuke/harness/openapi.cjs)

インストール後に `./mvnw io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:catalog` を実行すると、`target/spring-api-harness/catalog.md` に各規約のID、規約版、修正指針、そのプロジェクトでの例外申請可否を出力します。

差分検査は比較元・比較先の完全なコミットIDを用意して、アプリのリポジトリルートで1回実行します。

```sh
./mvnw -N io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:check-diff \
  "-Dharness.base=$BASE_SHA" "-Dharness.head=$HEAD_SHA"
```

未承認のBlocking違反（`FAIL`）や検証エラー（`ERROR`）はビルドを失敗させます。対象外の検査は `SKIPPED` として記録します。申請可能な違反を人間がチャットやPRで承認したら、エージェントがGit管理の `.harness/exceptions.json` に転記できます。一致した違反だけが `WAIVED` になり、新しい違反は検出されます。Domainの依存方向とSQLの2規約は申請不可、直接依存変更と `java.no-var` の個々の違反は申請できます。この規約はラムダ引数やレコードパターンを含めて、型推論に書いた `var` を検出します。任意のOpenAPI検査では、`operationId` の例外を操作ごとに申請できます。[例外台帳の登録例](docs/ci-governance.md#承認した一件を再実行でも許可する)

## CIは何を確かめるのか

| 実行する場所 | CIの成功が示すこと |
| --- | --- |
| このリポジトリの [verify.yml](.github/workflows/verify.yml) | プラグインがビルドでき、試験が通ったこと。Maven Invokerが [src/it](src/it) の利用側サンプル4件をビルドし、違反サンプルでは想定した失敗を確認します。別ジョブで実際のSQLFluff・Spectralに正常・違反入力を渡し、終了コードとSARIFを照合します。PRでは、このリポジトリ自身の依存変更にもハーネスを適用します。 |
| 利用するアプリのCI | アプリのコードや指定ファイルに、有効な検査で未承認のBlocking違反や検証エラーが出なかったこと。ローカルと同じ `./mvnw verify` を実行します。Central公開前は新しいランナーにもプラグインを先にインストールします。SQLを使う場合はSQLFluffを用意します。PRの依存差分を検査するActionにはbase・headのSHAを渡します。[利用側ワークフロー例](docs/ci-governance.md#consumer-workflow-example) |
| このリポジトリの公開ワークフロー | 例えば `v0.1.0` タグをpushすると、Maven版 `0.1.0` でテストし、成果物に署名してMaven Centralへ公開します。成功はCentralでその版の公開が完了したことを示します。[公開ワークフロー](.github/workflows/release.yml) |

`src/it` はプラグインを開発するための統合テスト用です。SQLとOpenAPIの試験入力は [検証スクリプト](scripts/test-resources.py) が一時プロジェクトに作ります。利用側で用意するのは、自分のPOM設定、検査対象ファイル、選択した検査のツールです。

## プロジェクト文書

- [Maven Centralへの公開手順](docs/releasing.md)
- [MVPの残作業とレビュー待ち](docs/mvp.md#レビュー待ちと引き継ぎ)
- [要件とアーキテクチャ](docs/architecture.md)・[規約候補の検証方法と限界](docs/rule-design.md)・[調査と技術選定](docs/research.md)
- [依頼の原文](PROMPT.md)・[MITライセンス](LICENSE)
