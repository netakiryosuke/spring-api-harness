# SQLとOpenAPIの追加検査

## Javaに直接書いたSQLを検査する

アプリのプラグインの `executions` に次を追加し、`./mvnw verify` を実行する。`check-java-sql` はモジュールのコンパイル用クラスパスとJDKのコンパイラAPIで呼び出し先・アノテーションの型を解決する。ファイル一覧の指定は不要。処理対象はmainのJavaソースで、テストとビルドディレクトリ内の生成ソースは除く。[JDKコンパイラAPI](https://docs.oracle.com/en/java/javase/25/docs/api/jdk.compiler/com/sun/source/util/JavacTask.html)

`module-info.java` がある場合は通常のJava型検査と同じソースパスとモジュールパスを使う。対象のSQLがなければSKIPPEDとなる。SQLがある場合は、対応環境でPythonとSQLFluffを自動取得する。[SQLランタイムの自動取得](#sqlランタイムの自動取得)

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

結果は `target/spring-api-harness/java-sql.sarif`。文字列・テキストブロックや定数参照、初期化後に再代入しないローカル変数を扱う。静的に確定する初期値に宣言型への代入変換を適用し、文字列連結に含まれる加算をJavaの数値昇格に従って評価する。エスケープや定数参照でSQLとJavaの行が1対1にならない場合は、Javaの引数・属性の行とSQL内の位置を報告する。対象APIに実行時に組み立てたSQLが渡る場合や、Javaの型解決・SQLの構文解析ができない場合はERROR。対応APIの直接呼び出し・アノテーションがないモジュールはSKIPPED。アノテーションプロセッサーは起動しない。Lombokなどの生成メンバーや特殊なコンパイルオプションを必要とし、ソースの型を再解決できないプロジェクトはERRORを返す。DB接続やアプリの実行は不要。JPQLの検証や実行時SQLの収集は行わない。[統合試験のJavaコード](../scripts/fixtures/java-sql/Queries.java)

`testing.data-jdbc-sql` を選ぶと、`@DataJdbcTest` の `@Sql` の参照先とインラインSQLを確認する。基底型から継承したクラスレベルの `@Sql` についても、実行するテストクラスを基準に相対パスと既定スクリプトを解決する。文区切りとコメントの判定には `@SqlConfig` の設定を使う。テスト型・基底型・インターフェースで指定した設定に対して、個別の `@Sql(config = …)` で指定した属性を優先する。 [SpringのSQL設定](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/test/context/jdbc/SqlConfig.html)

## CP01とAL06をレビューする

どちらもSQLFluffの規約ID。下の設定値は、このハーネスのSQL検査を選んだときに適用する。SQLFluffの標準設定から変更している。[ハーネスが渡す設定](../src/main/resources/io/github/netakiryosuke/harness/sql.py)・[SQLFluffの標準設定](https://docs.sqlfluff.com/en/stable/configuration/defaults)

| 規約と公式説明 | このハーネスでの設定 | 違反例 → 準拠例 |
| --- | --- | --- |
| [CP01 · capitalisation.keywords](https://docs.sqlfluff.com/en/stable/reference/rules/capitalisation#cp01) | `capitalisation_policy = upper`。SQLキーワードを大文字にする | `select id from orders` → `SELECT id FROM orders` |
| [AL06 · aliasing.length](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al06) | `min_alias_length = 2`。表に別名を付ける場合は2文字以上にする | `FROM orders AS o` → `FROM orders`。明示するなら `FROM orders AS orders` |

SQL検査を有効にした場合、CP01とAL06の違反は例外申請不可。以前の台帳にSQLの個別承認があれば、その記録を取り除いて再検証する。申請不可の規約の承認が残る台帳はERRORになる。

表名は省略せず、そのまま参照することを推奨する。たとえば `SELECT orders.id FROM orders` と書ける。自己結合では `employees AS employee` と `employees AS manager` のように役割を区別できる別名を使う。AL06が機械的に調べるのは長さで、`orders AS ord` は通る。SQLFluffのAL07を有効にすると `orders AS orders` まで違反になるため、表名との一致は修正指針に置く。[SQLFluffのAL06](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al06)・[AL07](https://docs.sqlfluff.com/en/stable/reference/rules/aliasing#al07)

SQLファイルとJava内SQLの両方で、別名の `AS`、複数表の列修飾、JOINの種類・条件、カンマ結合とSELECTのワイルドカードも検査する。単一表の `SELECT id FROM orders` と `COUNT(*)` は準拠する。OracleではAL01が適用外となる。両Goalで同じ `resourceRules` を指定でき、選択しなかった規約はSKIPPEDになる。利用している版の規約IDと説明は `catalog` Goalで確認できる。

## OpenAPIを使う場合

OpenAPIは任意。API仕様書をクライアント生成や利用者向けのドキュメントに使うプロジェクトで、仕様書を検査したいときに有効にする。仕様書を管理していないプロジェクトでは `openapi` のexecutionを省略でき、JavaやSQLの検査にNode.jsは不要。

仕様書の構造、各操作の `operationId` の有無と重複を調べる。`operationIdPattern` を指定すると命名形式も検査する。たとえば `<operationIdPattern>^[a-z][a-zA-Z0-9]*$</operationIdPattern>` で先頭を小文字にそろえられる。Controllerの実レスポンスとの一致は利用側の契約テストで確認する。 [OpenAPI 3.1のOperation Object](https://spec.openapis.org/oas/v3.1.1.html#operation-object)

## Mavenで有効にする

既存のプラグイン設定の `executions` に、利用したい検査だけを追加する。方言などが異なる場合は同じ規約セットを複数のexecutionに分けられる。SQLの検査を分けると、実行順に `sql.sarif`、`sql-2.sarif` のように保存する。Javaの検査だけを使う場合は追加ランタイムの準備は不要。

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

- SQLの方言は明示する。必要ならexecutionの `<resourceRules><resourceRule>sqlfluff.CP01</resourceRule></resourceRules>` のように規約を絞れる。生のSQLファイルを対象にしており、構文解析不能やインライン設定の変更はERRORになる。[SQLFluffの規約](https://docs.sqlfluff.com/en/stable/reference/rules/)
- OpenAPIはNode.jsと `npm install --prefix <ツール用ディレクトリ> --ignore-scripts @stoplight/spectral-cli@6.17.1` で準備する。`-Dharness.spectralPackage=<ツール用ディレクトリ>/node_modules/@stoplight/spectral-cli/package.json` に絶対パスを渡す。OpenAPI 3.0・3.1の単一JSON/YAML文書について、Spectralの標準規約で各操作のoperationIdを確認する。スキーマや参照解決の失敗はERROR。外部ファイル・URL参照は検査対象外としてERRORを返す。実装との一致は将来の契約テストで扱う。[Spectral](https://github.com/stoplightio/spectral)
- 利用側の `./mvnw verify` から起動し、`target/spring-api-harness/sql.sarif` と `openapi.sarif` を生成する。OpenAPIの個別承認は依存差分と同じ台帳でレビューする。別の操作に承認が波及しないよう、指紋には対象ファイルの内容も含めている。改行コード以外の編集では再承認が必要になる。
- 実ツールを使う回帰試験はプラグインをローカルにインストール後、Linuxで `python3 scripts/test-resources.py <Python実行ファイル> <Spectralのpackage.json>` から実行できる。通常のJava試験とは独立したCIジョブでも実行する。利用側で再現環境を固定する場合はPythonとNode.jsの推移依存もロックする。

## SQLランタイムの自動取得

SQLを検査する最初のオンライン実行時に、CPython 3.12.16をAstralのGitHub Releasesから、SQLFluff 4.5.0と依存wheelをPyPIから直接取得する。CPythonは展開前にSHA-256を照合する。wheelは固定した版とSHA-256に一致するものをpipで導入する。対応環境はLinux x86-64（glibc）、Windows x86-64、macOS ARM64。展開にはOSの `tar` を使用し、GNU tarでは `gzip` も必要となる。[Astralの固定リリース](https://github.com/astral-sh/python-build-standalone/releases/tag/20261201)・[wheelの固定定義](../src/main/resources/io/github/netakiryosuke/harness/sql-requirements.lock)

通常はモジュールの `target/spring-api-harness/sql-runtime/` へ配置する。初回取得後は同じビルドディレクトリからオフラインでも検査できる。`clean` や新しいCIランナーでは取得が再度必要になる。未取得のオフライン実行や通信・導入の失敗はERRORになる。自動取得に未対応の環境や取得先に接続できない環境でも、既存のSQLFluff 4.5.0を `harness.python` で指定できる。

ハーネス開発者はJDK 25の `JAVA_HOME` と試験用のPython 3.12以降を用意し、次のコマンドで確認する。試験ドライバーはプラグインとPOMを一時リポジトリに置き、空のMavenキャッシュとPythonのないPATHでSpring Bootアプリを検査する。Java規約だけの実行では自動取得が発生しないこと、取得前のオフライン実行はERRORになること、取得後はSQLファイルとJdbcClientでPASS・FAIL・ERRORを判定できることを確認する。[検証スクリプト](../scripts/sql-runtime/smoke.py)

```sh
./mvnw -B -ntp verify
python3 scripts/sql-runtime/smoke.py
```

自動取得に対応した公開版を利用者と同じ条件で検証するには、`python3 scripts/sql-runtime/smoke.py --central <公開版>` を実行する。[公開手順](releasing.md)
