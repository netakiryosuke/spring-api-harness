# 開発状況

公開版は `0.2.1`。CIと独立したSpring Bootプロジェクトで、Pythonの事前設定なしにSQLファイルとJava内SQLを検査できることを確認した。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.2.1/)・[公開後の3 OSのCI](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47635317859)

## レビュー待ちと引き継ぎ

- **保守性**。既存規約をセット別に配置するPR #6はmainにマージ済み。一時コピーでレイヤー規約を1件追加し、セット定義からカタログと実行に反映されることを確認した。 [パッケージ構成と追加手順](rule-design.md)
- **規約の実装**。開発版のカタログは58件。Javaの型検査、レイヤー、DDD、Spring、テスト、SQL、OpenAPI、Maven・Git差分に追加した。SQLファイルとJava内SQLには同じ規約選択を適用する。 [規約表と各規約の詳細](rules.md)・[規約セットの選択](architecture.md#規約セットの選択)
- **検証結果**。Corretto 25の `./mvnw -B -ntp -P release-artifacts install` で単体45件と利用側ビルド4件が成功し、sources・Javadocも生成した。PR #7の規約追加では、LinuxとWindowsのビルド、およびLinux・Windows・macOSのSQLランタイム検証が成功した。 [PR #7のCI](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47674116427)・[SQL・OpenAPIの検証方法](resource-checks.md)
- **依存の承認**。SpringのYAML設定の解析に `org.yaml:snakeyaml:2.7` を追加した。Apache-2.0の独立したMaven依存であり、生成した配布JARに含まれないことを確認し、今回の追加の承認を台帳に記録した。 [SnakeYAML 2.7の配布情報](https://central.sonatype.com/artifact/org.yaml/snakeyaml/2.7)・[Apache-2.0の条文](https://www.apache.org/licenses/LICENSE-2.0.txt)
- **統合テスト用POMの承認**。規約セットの追加、`check-build` の実行、Spring Bootの依存管理の必須化について、PR #7で検出された3件の承認を台帳に記録した。 [統合テスト用POM](../src/it/spring-boot/pom.xml)・[承認台帳](../.harness/exceptions.json)
- **判定範囲**。Repositoryの派生検索は基本的な名前・型・単一プロパティを検査し、複合条件の解釈はSpring Dataで確認する。型解析に注釈プロセッサーの再実行が必要な構成はERRORになる。DB更新の結果、HTTP契約、トランザクションの実効性は利用側のテストで扱う。 [現在のMaven設定](architecture.md#mavenとの接続)
- **PR #7の再レビュー**。Mavenの差分検査とプラグイン版の由来、Springのプロキシ・継承呼び出し、DDDのモデルとEnum永続化、Bootの複数文書propertiesを補強した。REST MappingとData JDBCの `@Sql` は実行時保持のメタアノテーションをたどり、`@AliasFor` の指定値と既定値を反映する。 [Maven差分の範囲](ci-governance.md#gitの差分を使う場合)・[プロキシ設定](architecture.md#規約セットの選択)
- **独立レビュー**。別プラグイン間の実行順とMavenの取得先、直接消費したファイルストリーム、同期のDB書き込み、Controllerのインターフェース、JPAの基底クラス、SQL区切りとJavaの加算を回帰テストに追加した。Application直下を含め、型名の接尾辞から独自DTO・Commandを識別する。 [規約セットの選択](architecture.md#規約セットの選択)
- **追加レビュー**。JDBC型の契約への漏出、派生削除のEntityコレクション、継承したprivateプロパティ、`BufferedReader.lines()`、Java内SQLの代入変換、クラスレベルの `@Sql` の継承を回帰テストに追加した。単一プロジェクションの扱い、Clockのメソッド参照、二段でラップした例外は保留した。 [SQLの検査範囲](resource-checks.md)
- **保留項目**。4層の存在確認、`common` の名称制限、UUID型の自動検査、ユースケースとMermaid図の対応検査は、判定条件や必要性が固まってから再検討する。

依存追加の承認は台帳で確認できる。承認が該当した違反をWAIVEDとし、マージ制限は利用側リポジトリで設定する。 [承認台帳](../.harness/exceptions.json)・[CIと例外申請の手順](ci-governance.md)
