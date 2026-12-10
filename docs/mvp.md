# 開発状況

`0.5.0` は全62規約をPOMで個別に無効化できる。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.5.0/)・[リリースノート](../CHANGELOG.ja.md#050)

## レビュー待ちと引き継ぎ

- **`0.4.0` の公開確認**。Linuxでは空のMavenキャッシュからCentralの公開版を取得し、READMEの導入例とPythonの事前設定なしのSQL検査を確認した。Windows・macOSでの公開版の取得とSQL検査は残作業。 [公開手順](releasing.md#版を公開する)
- **リリースノート**。`0.3.0` から日英で記録し、今後はタグを付ける前に版ごとの内容を追記する。公開済みのGitHub Releaseへの転記は残作業。 [英語版](../CHANGELOG.md)・[日本語版](../CHANGELOG.ja.md)・[公開手順](releasing.md#版を公開する)
- **プロジェクト別の規約設定**。POMの `ruleSets`、`disabledRules`、`ruleSettings`、SQL・OpenAPIの `resourceRules` を使う。共通設定は親POMで継承できる。`java.no-var` を無効にしても `java.optional-usage` は検査される。追加する設定はパッケージ、命名パターンなど規約ごとに意味を限定し、設定値を検証する案。 [カスタマイズの設計案](#カスタマイズの設計案)・[POM例](architecture.md#規約を無効にする)
- **規約の個別選択**。利用側のPOMで全62規約を指定し、各Goalで `SKIPPED` になることを確認した。差分検査用Actionの入力追加・移動と `verify.yml` の呼び出し先の変更はチャットで承認済み。 [無効化の設定](architecture.md#規約を無効にする)・[差分検査のワークフロー例](ci-governance.md#prの差分検査)・[承認台帳](../.harness/exceptions.json)
- **例外申請可否の見直し**。現行の申請可否は規約表に記載している。今後、共通で申請不可にする規約を追加する場合は人間が判断する。利用側は台帳の `nonWaivableRules` で申請不可の規約を追加できる。 [規約表](rules.md)・[例外の扱い](ci-governance.md#承認した一件を再実行でも許可する)
- **不要になった承認の整理**。解消済みの静的検査の違反や、マージ済みPRの変更に対する承認を台帳から外せるようにする。静的検査は対象規約と範囲を検査できた結果から、差分検査は対象PRの状態から削除候補を提示する案。削除はレビューし、承認履歴はGitに残す。 [違反を修正したときの扱い](ci-governance.md#違反を修正したとき)
- **リリース前の規約レビュー**。コードレビューの観点と現行規約を照合した。更新件数の破棄、検証につながらないAssertJの呼び出し、必須のパス変数とMappingの不一致、型付きSpring設定の検査拡張を優先候補とした。対象範囲、例外申請の可否、次版に含める候補は未決定。 [規約候補・レビュー上の根拠・判定条件](review-rule-candidates.md)
- **追加検査の候補**。単一のSpring Dataプロジェクションの扱い、Clockのメソッド参照、二重にラップした例外、`common` の名称制限、UUID型の自動検査、ユースケースとMermaid図の対応検査。実装する場合は対象や判定条件を決める。
- **Git差分検査の拡張候補**。別のPOMから継承した任意のプロパティや実行時の値を含む変更の比較。Effective POMを使う場合の再現性と実行コストを検討する。 [現行の差分検査と比較方式](ci-governance.md#gitの差分を使う場合)

### カスタマイズの設計案

| やりたいこと | 初回の対応案 |
| --- | --- |
| プロジェクトで不要な規約を外す | `disabledRules` に外す規約IDを列挙する。`check` のセットは `ruleSets`、SQL・OpenAPIで実行する規約は `resourceRules` でも選べる |
| 判定基準をプロジェクトに合わせる | `ruleSettings` のパッケージ名や命名パターンなどを使う。追加する設定は利用例ごとに決め、使える値と既定値を規約表から確認できるようにする |
| チーム内で設定を共有する | Mavenの親POMまたはプラグイン設定を共有する。専用設定ファイルは複数のビルドツールで共有する用途などが生じた時点で検討する |
| 独自の判定を追加する | 利用側で追加したい判定の例を集める。外部規約の読み込みを実装する場合は、規約IDの衝突、プラグインとの互換性、実行環境の扱いを設計する |

規約の選択設定と違反ごとの例外申請可否は、規約表で確認できる。`check-diff` の `maven.check-scope-change` はPOMの `disabledRules`、`resourceRules`、`ruleSets`、`ruleSettings` の変更を検出する。 [規約セットと設定](architecture.md#規約セットの選択)・[CIと例外承認](ci-governance.md)

### 四層の検査の残課題

既存の依存方向と同じ四層をモジュールごとに扱う。層を複数のMavenモジュールに分ける構成、層名や起点の変更は今後の検討対象。

### 入力検証の残課題

`@RequestParam` の下限チェックなど、標準制約に移せる手書きの検査の検出は追加候補。Domainへの適用を広げる場合は、コンストラクタやファクトリを直接呼んだ場合にも不変条件が保証されるよう、制約をいつ実行するかを決める。 [Jakarta Bean Validationの実行方法](https://jakarta.ee/specifications/bean-validation/3.0/jakarta-bean-validation-spec-3.0.html#validationapi)

## PR #8で完了した内容

- **導入手順**。日英のREADMEと利用側のPOM・CI・SQLの例を `0.3.0` に更新した。READMEに規約セット、パッケージ設定、無効化の案内を追加した。 [利用方法](../README.ja.md#規約を選ぶ調整する)・[利用側CIの例](ci-governance.md#consumer-workflow-example)
- **追加規約と診断表示**。四層の存在確認は `layered.requireFourLayers` で選択する。`spring` では、`@RequestBody` のクラス・recordのBean Validation制約を確認する。Spring MVCで制約を実行し、制約が不要な一件だけを台帳で承認できることを確認した。コンソールの診断に取得できる行・列番号を表示する。 [設定](architecture.md#javaとspringの検査)・[診断表示](ci-governance.md#エージェントが開発中に行うこと)
- **再レビュー**。型引数が異なる多段の `@Valid` をたどり、再帰で型引数が増え続ける経路は打ち切る。制約の宣言とコンテナの実行時保持を確認し、Hibernate Validatorで有効な制約と無効な注釈を照合した。 [PR #8](https://github.com/netakiryosuke/spring-api-harness/pull/8)

## 0.3.0までに確認した内容

- **公開後の検証**。`0.3.0` は、CentralからLinux・Windows・macOSで取得し、Pythonの事前設定なしでSQL検査できることを確認した。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.3.0/)・[公開と3 OSの検証](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47803971944)
- **保守性**。既存規約をセット別に配置するPR #6はmainにマージ済み。一時コピーでレイヤー規約を1件追加し、セット定義からカタログと実行に反映されることを確認した。 [パッケージ構成と追加手順](rule-design.md)
- **規約の実装**。Javaの型検査、レイヤー、DDD、Spring、テスト、SQL、OpenAPI、Maven・Git差分の規約を収録した。SQLファイルとJava内SQLには同じ規約選択を適用する。 [規約表と各規約の詳細](rules.md)
- **検証結果**。Corretto 25の `./mvnw -B -ntp -P release-artifacts install` で単体82件と利用側ビルド4件が成功し、sources・Javadocも生成した。mainのLinux・Windowsビルドと、Linux・Windows・macOSのSQLランタイム検証が成功した。 [mainのCI](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47803851855)
- **依存の承認**。SpringのYAML設定の解析に `org.yaml:snakeyaml:2.7` を追加した。Apache-2.0の独立したMaven依存であり、生成した配布JARに含まれないことを確認し、今回の追加の承認を台帳に記録した。 [SnakeYAML 2.7の配布情報](https://central.sonatype.com/artifact/org.yaml/snakeyaml/2.7)・[Apache-2.0の条文](https://www.apache.org/licenses/LICENSE-2.0.txt)
- **統合テスト用POMの承認**。規約セットの追加、`check-build` の実行、Spring Bootの依存管理の必須化について、PR #7で検出された3件の承認を台帳に記録した。 [統合テスト用POM](../src/it/spring-boot/pom.xml)・[承認台帳](../.harness/exceptions.json)
- **判定範囲**。Repositoryの派生検索は基本的な名前・型・単一プロパティを検査し、複合条件の解釈はSpring Dataで確認する。型解析に注釈プロセッサーの再実行が必要な構成はERRORになる。DB更新の結果、HTTP契約、トランザクションの実効性は利用側のテストで扱う。 [現在のMaven設定](architecture.md#mavenとの接続)
- **PR #7の再レビュー**。Mavenの差分検査とプラグイン版の由来、Springのプロキシ・継承呼び出し、DDDのモデルとEnum永続化、Bootの複数文書propertiesを補強した。REST MappingとData JDBCの `@Sql` は実行時保持のメタアノテーションをたどり、`@AliasFor` の指定値と既定値を反映する。 [Maven差分の範囲](ci-governance.md#gitの差分を使う場合)・[プロキシ設定](architecture.md#規約セットの選択)
- **独立レビュー**。別プラグイン間の実行順とMavenの取得先、直接消費したファイルストリーム、同期のDB書き込み、Controllerのインターフェース、JPAの基底クラス、SQL区切りとJavaの加算を回帰テストに追加した。Application直下を含め、型名の接尾辞から独自DTO・Commandを識別する。 [規約セットの選択](architecture.md#規約セットの選択)
- **追加レビュー**。JDBC型の契約への漏出、派生削除のEntityコレクション、継承したprivateプロパティ、`BufferedReader.lines()`、Java内SQLの代入変換、クラスレベルの `@Sql` の継承を回帰テストに追加した。 [SQLの検査範囲](resource-checks.md)

依存追加の承認は台帳で確認できる。承認が該当した違反をWAIVEDとし、マージ制限は利用側リポジトリで設定する。 [承認台帳](../.harness/exceptions.json)・[CIと例外申請の手順](ci-governance.md)
