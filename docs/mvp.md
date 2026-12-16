# 開発状況

`0.5.0` は全62規約をPOMで個別に無効化できる。Centralに公開し、Linux・Windows・macOSの公開後SQL検査が成功した。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.5.0/)・[リリースノート](../CHANGELOG.ja.md#050)・[公開と3 OSの検証](https://github.com/netakiryosuke/spring-api-harness/actions/runs/48640887518)

2026年12月の残り公開枠を温存するため、`0.6.0` の公開は先送りする。公開時期と収録内容は改めて決める。

`0.5.0` 以降の開発版では、全66規約の詳細に検出例と準拠例を出力する。 [規約一覧](rules.md)

- `testing` セットを選択している場合、追加した `testing.use-assertj` がJUnit Jupiterの値や例外に関するアサーションを検出する。 [対象と修正例](rules.md#testinguse-assertj)
- `testing` に `testing.no-discarded-assert-that`、`spring` に `spring.required-path-variable` と `spring.jdbc-update-count` を追加した。対象セットを選択すると有効になる。いずれも違反単位の例外申請が可能。 [適用条件と除外例](architecture.md#開発版で広げた検査範囲)
- `spring.structured-properties` は外部設定の直接取得と指定したフィールド型を検査する。recordの使用とprefixの形式は検査対象から外した。フィールド名のカンマ区切り指定では前後の空白を取り除く。`Environment.getRequiredProperty` も対象に加えた。 [設定と修正例](rules.md#springstructured-properties)
- 規約版は `spring.structured-properties` が3、`spring.transaction-boundary`、`ddd.clock`、`java.exception-cause`、`java.close-resource` が2。判定範囲を変更したため、これらの規約の旧版に対する個別承認は引き継がれない。
- Java・Java内SQL・レイヤー依存・Spring設定の承認指紋を見直した。台帳の任意項目 `approvalRef` に個別承認の記録を残せる。 [承認を引き継ぐ条件](ci-governance.md#開発版で承認を引き継ぐ条件)

## 規約の充実と保守性を両立するための方針

Spring BootのAPI開発で繰り返し指摘される問題を、再現可能な規約として継続的に取り込む。共通の設計方針を持つ複数のプロジェクトで使えることを当面の目標とする。現在の四層構成を前提にしつつ、将来は異なる構成でも必要な規約を選んで使えるようにする。

- **規約を増やす判断**　[レビューから集めた候補](review-rule-candidates.md)について、見逃した場合の影響、繰り返し指摘される頻度、誤検知しやすい例を確認する。既存セットに規約を追加すると、利用者がバージョンを上げただけでビルドが失敗し得る。新たに検出する例と適用条件をリリースノートで案内する。
- **保守性を確かめる判断**　[規約の追加手順](rule-design.md)に沿って、既存の型解析や外部ツールを再利用する。規約を一つ追加するたびに共通処理や無関係なセットの変更が必要になる場合は、責務の分け方を見直す。独立した判定が複雑になったら、境界例のテストと一緒に切り出す。
- **設定を増やす判断**　まず親POMで共通設定を共有し、利用側の差分を既存の選択・設定機能で表せるか確認する。同じ目的の規約でパッケージ名などの違いが繰り返し現れたら設定化を検討する。判定そのものが異なる場合は、具体例を集めて独自規約の拡張方法を検討する。

### 2026年12月13日の開発版で確認したこと

Corretto 25の `./mvnw -B -ntp verify` で単体98件と利用側ビルド4件が成功した。追加で一時プロジェクトを使い、以下を確認した。

| 確認した事実 | 改善案・未検証事項 |
| --- | --- |
| Domainしかない構成で `layered.requireFourLayers=true` は3層の不足を検出した。末尾の `s` を落とすと `SKIPPED` になり、ビルドが成功した | 12月14日の開発版で修正を確認。未知のキーは名前を示してERRORになり、親POMから継承した既知のキーは利用できる。 [設定の扱い](architecture.md#規約セットの選択) |
| `java.unnecessary-qualified-type` の違反の前に空行を1行加えると承認指紋が変わった | 12月15日の開発版で修正を確認。行移動やLFとCRLFの変換で承認を維持した。同じ文を複製すると両方とも申請不可になり、Commandにフィールドを追加するとその型の承認が失効した |
| 単純なJavaクラス500個のコンパイル済み環境で、各2回の `verify` は未導入で1.05〜1.14秒、`java` で1.71〜1.98秒、`java`・`java-quality`・`layered` で2.65〜3.31秒だった | 実際のSpring Bootプロジェクトでの追加時間、誤検知、再承認の頻度は未測定 |

### 例外承認と段階的な導入の検討案

[個別承認の手順](ci-governance.md#prで例外を一件ずつ確認する)では、人間の判断をGit管理の台帳に記録し、ローカルとCIで照合する。開発版ではPRコメントなどの参照先もSARIFから確認できる。台帳の記載だけでは承認者本人の同意を確認できない。

- PRのレビュー結果をCIで照合する案は未決定。個別の指紋への同意、承認者の権限、対象の変更、承認の撤回を確認する仕組みと、ローカルでの再現性をどう両立するかが残る。
- 既存プロジェクトへの導入時点で残っている違反を、個別に承認した例外と区別して記録する案を検討する。新規違反と解消後の再発を検出できるか、記録の更新で未審査の違反が紛れ込まないかを確認する。

## レビュー待ちと引き継ぎ

- **リリースノート**。日英のリリースノートを公開済みのGitHub Release本文に反映する。`0.5.0` の本文はPR一覧と比較リンクを掲載している。 [英語版](../CHANGELOG.md)・[日本語版](../CHANGELOG.ja.md)・[0.5.0のGitHub Release](https://github.com/netakiryosuke/spring-api-harness/releases/tag/v0.5.0)
- **プロジェクト別の規約設定**。パッケージ名や命名パターンなど、規約ごとに設定できる項目を利用例に応じて増やす。利用側の独自規約を取り込む仕組みは、追加したい判定の例を集めてから検討する。 [カスタマイズの設計案](#カスタマイズの設計案)・[POM例](architecture.md#規約を無効にする)
- **例外申請可否の見直し**。現行の申請可否は規約表に記載している。今後、共通で申請不可にする規約を追加する場合は人間が判断する。利用側は台帳の `nonWaivableRules` で申請不可の規約を追加できる。 [規約表](rules.md)・[例外の扱い](ci-governance.md#承認した一件を再実行でも許可する)
- **不要になった承認の整理**。解消済みの静的検査の違反や、マージ済みPRの変更に対する承認を台帳から外せるようにする。静的検査は対象規約と範囲を検査できた結果から、差分検査は対象PRの状態から削除候補を提示する案。削除はレビューし、承認履歴はGitに残す。 [違反を修正したときの扱い](ci-governance.md#違反を修正したとき)
- **追加検査の候補**。DBの期待更新件数、単一のSpring Dataプロジェクションの扱い、`common` の名称制限、UUID型の自動検査、ユースケースとMermaid図の対応検査。実装する場合は対象や判定条件を決める。 [レビュー上の根拠と検討事項](review-rule-candidates.md)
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
