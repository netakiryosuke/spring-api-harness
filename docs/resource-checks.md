# SQLとOpenAPIの追加検査

## Javaに直接書いたSQLを検査する

アプリのプラグインの `executions` に次を追加し、SQLFluff 4.5.0のPythonを指定して `./mvnw verify` を実行する。`check-java-sql` はモジュールのコンパイル用クラスパスとJDKのコンパイラAPIで呼び出し先・アノテーションの型を解決する。ファイル一覧の指定は不要。処理対象はmainのJavaソースで、テストとビルドディレクトリ内の生成ソースは除く。[JDKコンパイラAPI](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.compiler/com/sun/source/util/JavacTask.html)

公開版 `0.2.0` はOS別ZIPを取得するが、CentralにはそのZIPが含まれていない。SQLFluff 4.5.0を既に導入している場合は `-Dharness.python=<Pythonの絶対パス>` を明示する。[同梱版の検証手順](#sqlfluff同梱版の動作確認)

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

| JavaでSQLを書く場所 | 対象になる例 |
| --- | --- |
| Spring JDBC | `JdbcClient.sql(...)`、`JdbcTemplate` / `JdbcOperations` または `NamedParameterJdbcTemplate` / `NamedParameterJdbcOperations` のSQL文字列を取るAPI。複数のSQLを直接渡す `batchUpdate` にも対応。[JdbcClient](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/jdbc/core/simple/JdbcClient.html)・[JdbcOperations](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/jdbc/core/JdbcOperations.html) |
| JPA | `EntityManager.createNativeQuery(...)`、`@NamedNativeQuery(query = ...)`（Jakartaと従来のjavax）。 |
| Spring Data JPA | `@Query(nativeQuery = true, value = ..., countQuery = ...)`、`@NativeQuery(...)`。通常のJPQLや独自クラスの同名メソッドは対象外。[Spring Data JPAのクエリ定義](https://docs.spring.io/spring-data/jpa/reference/jpa/query-methods.html) |

たとえば下のテキストブロックなら、CP01は `select` の行、AL06は `AS o` の行を指す。`:id`、`?`、`?1` などのバインドパラメーターはSQLFluffの方言とplaceholderテンプレーターを使って検査する。[SQLFluffのplaceholder](https://docs.sqlfluff.com/en/stable/configuration/templating/placeholder.html)

```java
jdbcClient.sql("""
        select o.id
        FROM orders AS o
        WHERE o.id = :id
        """).param("id", id);
```

結果は `target/spring-api-harness/java-sql.sarif`。文字列・テキストブロックや定数参照、初期化後に再代入しないローカル変数を扱う。エスケープや定数参照でSQLとJavaの行が1対1にならない場合は、Javaの引数・属性の行とSQL内の位置を報告する。対象APIに実行時に組み立てたSQLが渡る場合や、Javaの型解決・SQLの構文解析ができない場合はERROR。対応APIの直接呼び出し・アノテーションがないモジュールはSKIPPED。アノテーションプロセッサーは起動しない。Lombokなどの生成メンバーや特殊なコンパイルオプションを必要とし、ソースの型を再解決できないプロジェクトはERRORを返す。DB接続やアプリの実行は不要。JPQLの検証や実行時SQLの収集は行わない。[統合試験のJavaコード](../scripts/fixtures/java-sql/Queries.java)

## CP01とAL06をレビューする

どちらもSQLFluffの規約ID。下の設定値は、このハーネスのSQL検査を選んだときに適用する。SQLFluffの標準設定から変更している。[ハーネスが渡す設定](../src/main/resources/io/github/netakiryosuke/harness/sql.py)・[SQLFluffの標準設定](https://docs.sqlfluff.com/en/stable/configuration/defaults)

| 規約と公式説明 | このハーネスでの設定 | 違反例 → 準拠例 |
| --- | --- | --- |
| [CP01 · capitalisation.keywords](https://docs.sqlfluff.com/en/stable/reference/rules/capitalisation#cp01) | `capitalisation_policy = upper`。SQLキーワードを大文字にする | `select id from orders` → `SELECT id FROM orders` |
| [AL06 · aliasing.length](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al06) | `min_alias_length = 2`。表に別名を付ける場合は2文字以上にする | `FROM orders AS o` → `FROM orders`。明示するなら `FROM orders AS orders` |

SQL検査を有効にした場合、CP01とAL06の違反は例外申請不可。以前の台帳にSQLの個別承認があれば、その記録を取り除いて再検証する。申請不可の規約の承認が残る台帳はERRORになる。

表名は省略せず、そのまま参照することを推奨する。たとえば `SELECT orders.id FROM orders` と書ける。自己結合では `employees AS employee` と `employees AS manager` のように役割を区別できる別名を使う。AL06が機械的に調べるのは長さで、`orders AS ord` は通る。SQLFluffのAL07を有効にすると `orders AS orders` まで違反になるため、表名との一致は修正指針に置く。[SQLFluffのAL06](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al06)・[AL07](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al07)

## OpenAPIを使う場合

OpenAPIは任意。API仕様書をクライアント生成や利用者向けのドキュメントに使うプロジェクトで、仕様書を検査したいときに有効にする。仕様書を管理していないプロジェクトでは `openapi` のexecutionを省略でき、JavaやSQLの検査にNode.jsは不要。

現行の検査は仕様書の構造と各操作の `operationId` の有無を調べる。OpenAPI仕様では `operationId` は任意で、指定時にはAPI内で一意であることを求める。すべての操作にIDを付けることはこの検査で採用した方針。Controllerの実レスポンスとの一致は別途契約テストで確認する。[OpenAPI 3.1のOperation Object](https://spec.openapis.org/oas/v3.1.1.html#operation-object)

## Mavenで有効にする

既存のプラグイン設定の `executions` に、利用したい検査だけを追加する。各モジュール・規約セットにつき一つのexecutionに対象ファイルをまとめる。Javaの検査だけを使う場合は追加ランタイムの準備は不要。

```xml
<execution>
  <id>lint-sql</id>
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
<execution>
  <id>lint-openapi</id>
  <goals>
    <goal>check-resources</goal>
  </goals>
  <configuration>
    <resourceSet>openapi</resourceSet>
    <files>
      <file>src/main/resources/openapi.yaml</file>
    </files>
  </configuration>
</execution>
```

- SQLは専用のPython環境に `pip install sqlfluff==4.5.0` で導入し、`-Dharness.python=<Python実行ファイルの絶対パス>` を渡す。方言を明示する。必要ならexecutionの `<resourceRules><resourceRule>sqlfluff.CP01</resourceRule></resourceRules>` のように絞れる。生のSQLファイルを対象にしており、構文解析不能やインライン設定の変更はERRORになる。[SQLFluffの規約](https://docs.sqlfluff.com/en/stable/reference/rules/)
- OpenAPIはNode.jsと `npm install --prefix <ツール用ディレクトリ> --ignore-scripts @stoplight/spectral-cli@6.17.1` で準備する。`-Dharness.spectralPackage=<ツール用ディレクトリ>/node_modules/@stoplight/spectral-cli/package.json` に絶対パスを渡す。OpenAPI 3.0・3.1の単一JSON/YAML文書について、Spectralの標準規約で各操作のoperationIdを確認する。スキーマや参照解決の失敗はERROR。外部ファイル・URL参照は検査対象外としてERRORを返す。実装との一致は将来の契約テストで扱う。[Spectral](https://github.com/stoplightio/spectral)
- 利用側の `./mvnw verify` から起動し、`target/spring-api-harness/sql.sarif` と `openapi.sarif` を生成する。OpenAPIの個別承認は依存差分と同じ台帳でレビューする。別の操作に承認が波及しないよう、指紋には対象ファイルの内容も含めている。改行コード以外の編集では再承認が必要になる。
- 実ツールを使う回帰試験はプラグインをローカルにインストール後、Linuxで `python3 scripts/test-resources.py <Python実行ファイル> <Spectralのpackage.json>` から実行できる。通常のJava試験とは独立したCIジョブでも実行する。利用側で再現環境を固定する場合はPythonとNode.jsの推移依存もロックする。

## SQLFluff同梱版の動作確認

開発版の `check-java-sql` とSQL用の `check-resources` は、OS・CPUに合わせてプラグインと同じ座標・版のZIP（例 `sqlfluff-linux-x86_64` classifier）をMavenのプラグインリポジトリから解決する。ZIPは通常のMavenローカルリポジトリにキャッシュされる。実行ごとにモジュールのビルドディレクトリ内に展開し、終了時に片付ける。既存の `harness.python` を明示すれば、指定したPythonでSQLFluff 4.5.0を実行する。

Linux x86-64で公開版 `0.2.0` を使い、同じ版のソースからビルド・検証済みのZIPを手元に持っている場合は、ハーネスのルートで次を一度実行する方法もある。利用アプリと同じMavenローカルリポジトリに不足分をインストールした後、アプリでは通常どおり `./mvnw verify` を実行する。この方法を空の専用キャッシュで試し、公開JARのSQLファイルとJava内SQLの両方で違反を検出した。ほかの開発者やCIはそれぞれのキャッシュを使う。

```sh
./mvnw org.apache.maven.plugins:maven-install-plugin:3.1.4:install-file \
  -Dfile=target/sql-runtimes/sqlfluff-linux-x86_64.zip \
  -DgroupId=io.github.netakiryosuke -DartifactId=spring-api-harness-maven-plugin \
  -Dversion=0.2.0 -Dpackaging=zip -Dclassifier=sqlfluff-linux-x86_64 -DgeneratePom=false
```

以下は**ハーネス開発者向け**の再現手順。LinuxではJDK 25の `JAVA_HOME` とPython 3.12を用意し、ハーネスのルートで実行する。

```sh
python3 -m venv target/sql-builder
target/sql-builder/bin/python -m pip install -r scripts/sql-runtime/requirements.txt
target/sql-builder/bin/python scripts/sql-runtime/build.py
./mvnw -B -ntp verify
python3 scripts/sql-runtime/smoke.py target/sql-runtimes/sqlfluff-linux-x86_64.zip
```

試験はプラグインとZIPを一時的なファイルリポジトリに配置する。別のSpring Bootアプリに空のMavenキャッシュを割り当て、利用側のPATHからPythonを外してMaven Wrapperを起動する。Java規約だけのビルドではZIPを取得せず、初回取得前のオフラインSQL検査はERRORになる。取得後はオフラインでSQLファイル・`JdbcClient` のテキストブロックのPASS、FAIL、構文エラーとSARIFを検証する。[検証スクリプト](../scripts/sql-runtime/smoke.py)

`0.2.0` ではプラグインのJARが公開され、3種類のZIPは欠落した。修正版の公開手順は各ランナーでテストを通したZIPを署名対象に含める。公開済みの版を利用者と同じ条件で再検証するには、ハーネスのルートで `python3 scripts/sql-runtime/smoke.py --central <公開版>` を実行する。ビルド済みのローカルJARやZIPは不要。[公開手順](releasing.md)
