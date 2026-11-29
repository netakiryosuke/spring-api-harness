# SQLとOpenAPIの追加検査

既存のプラグイン設定の `executions` に、利用したい検査だけを追加する。各モジュール・規約セットにつき一つのexecutionに対象ファイルをまとめる。Javaの検査だけを使う場合は追加ランタイムの準備は不要。

```xml
<execution>
  <id>lint-sql</id>
  <goals><goal>check-resources</goal></goals>
  <configuration>
    <resourceSet>sql</resourceSet>
    <sqlDialect>postgres</sqlDialect>
    <files><file>src/main/resources/sql/orders.sql</file></files>
  </configuration>
</execution>
<execution>
  <id>lint-openapi</id>
  <goals><goal>check-resources</goal></goals>
  <configuration>
    <resourceSet>openapi</resourceSet>
    <files><file>src/main/resources/openapi.yaml</file></files>
  </configuration>
</execution>
```

- SQLは専用のPython環境に `pip install sqlfluff==4.5.0` で導入し、`-Dharness.python=<Python実行ファイルの絶対パス>` を渡す。方言を明示する。SQLFluffのCP01とAL06でキーワードの大文字と表別名の最短長2を調べる。必要ならexecutionの `<resourceRules><resourceRule>sqlfluff.CP01</resourceRule></resourceRules>` のように絞れる。生のSQLファイルを対象にしており、構文解析不能やインライン設定の変更はERRORになる。[SQLFluffの規約](https://docs.sqlfluff.com/en/stable/reference/rules/)
- OpenAPIはNode.jsと `npm install --prefix <ツール用ディレクトリ> --ignore-scripts @stoplight/spectral-cli@6.17.1` で準備する。`-Dharness.spectralPackage=<ツール用ディレクトリ>/node_modules/@stoplight/spectral-cli/package.json` に絶対パスを渡す。OpenAPI 3.0・3.1の単一JSON/YAML文書について、Spectralの標準規約で各操作のoperationIdを確認する。スキーマや参照解決の失敗はERROR。外部ファイル・URL参照は検査対象外としてERRORを返す。実装との一致は将来の契約テストで扱う。[Spectral](https://github.com/stoplightio/spectral)
- 利用側の `./mvnw verify` から起動し、`target/spring-api-harness/sql.sarif` と `openapi.sarif` を生成する。例外はJava・依存差分と同じ台帳でレビューする。初版では同一ファイルの別のSQL・別操作に承認が波及しないよう、対象ファイルの内容も指紋に含めた。改行コード以外の編集では再承認が必要になる。
- 実ツールを使う回帰試験はプラグインをローカルにインストール後、Linuxで `python3 scripts/test-resources.py <Python実行ファイル> <Spectralのpackage.json>` から実行できる。通常のJava試験とは独立したCIジョブでも実行する。利用側で再現環境を固定する場合はPythonとNode.jsの推移依存もロックする。
