# 開発状況

公開版は `0.2.1`。CIと独立したSpring Bootプロジェクトで、Pythonの事前設定なしにSQLファイルとJava内SQLを検査できることを確認した。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.2.1/)・[公開後の3 OSのCI](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47635317859)

## レビュー待ちと引き継ぎ

- **保守性**。既存規約をセット別に配置するPR #6はmainにマージ済み。一時コピーでレイヤー規約を1件追加し、セット定義からカタログと実行に反映されることを確認した。 [パッケージ構成と追加手順](rule-design.md)
- **規約の実装**。開発版のカタログは58件。Javaの型検査、レイヤー、DDD、Spring、テスト、SQL、OpenAPI、Maven・Git差分に追加した。SQLファイルとJava内SQLには同じ規約選択を適用する。 [規約セットの選択](architecture.md#規約セットの選択)・[実装計画と保留項目](rule-candidates.md)
- **検証結果**。Corretto 25の `./mvnw -B -ntp -P release-artifacts install` で単体45件と利用側ビルド4件が成功し、sources・Javadocも生成した。実ツールのSQL／OpenAPI、Git差分と例外、Python未設定のLinuxでのSQLランタイム取得とオフライン再実行も検証した。今回の変更を含むWindows・macOSのCIは公開前に確認する。 [SQL・OpenAPIの検証方法](resource-checks.md)
- **依存の承認**。SpringのYAML設定の解析に `org.yaml:snakeyaml:2.7` を追加した。Apache-2.0の独立したMaven依存であり、生成した配布JARに含まれないことを確認し、今回の追加の承認を台帳に記録した。 [SnakeYAML 2.7の配布情報](https://central.sonatype.com/artifact/org.yaml/snakeyaml/2.7)・[Apache-2.0の条文](https://www.apache.org/licenses/LICENSE-2.0.txt)
- **差分検査のレビュー待ち**。`src/it/spring-boot/pom.xml` で、テスト対象の規約セットを追加し、`check-build` を実行し、Spring Bootの依存管理を必須にした変更が個別に検出される。どれも新規規約を利用側ビルドで検証するための設定で、承認待ちはこの3件。 [統合テスト用POM](../src/it/spring-boot/pom.xml)・[例外の承認方法](ci-governance.md)
- **判定範囲**。Repositoryの派生検索は基本的な名前・型・単一プロパティを検査し、複合条件の解釈はSpring Dataで確認する。型解析に注釈プロセッサーの再実行が必要な構成はERRORになる。DB更新の結果、HTTP契約、トランザクションの実効性は利用側のテストで扱う。 [現在のMaven設定](architecture.md#mavenとの接続)

依存追加の承認は台帳で確認できる。承認が該当した違反をWAIVEDとし、マージ制限は利用側リポジトリで設定する。 [承認台帳](../.harness/exceptions.json)・[CIと例外申請の手順](ci-governance.md)
