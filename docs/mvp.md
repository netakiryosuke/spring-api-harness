# MVPと実装計画

## 利用者と合意した範囲

開発の基本はエージェントによるローカル実行。エージェントは検査結果を読んで実装を直し、準拠が難しい理由がある場合だけ人間にチャットで例外を申請する。CIでも同じ検査を呼べる。マージを禁止するGitHub設定の運用は利用側が担う。[運用と例外申請の具体例](ci-governance.md)

Maven実行環境はJDK 25を優先する。Java 17・8は検査対象として可能な範囲で扱う。JDK 17・8上でハーネス自体を起動することは必須条件に含めない。

## Java・依存差分の受け入れ条件

| 利用場面 | 規約 | 受け入れ条件 |
| --- | --- | --- |
| ローカルでJavaを変更 | DomainからApplication、Infrastructure、Presentationへの静的依存を禁止 | 禁止方向の依存を報告し、DomainでBean Validationを使う準拠例はPASS |
| 本番・テストのJavaソースで型を宣言 | `java.no-var` は型推論の `var` を原則禁止 | 未承認はFAIL、承認した宣言だけWAIVED。別の宣言や承認箇所の変更を検出する |
| 依存ライブラリを変更 | 直接依存の追加・削除・版変更を検出 | 比較対象と座標・変更前後を報告。空白や要素の並べ替えを違反として報告しない。判定不能はERROR |

## 検証状況と次の段階

1. Maven Wrapper 3.3.4とMaven 3.10.2を固定。JDK 25で利用側プロジェクトをビルドする。Java 8向けの準拠例、Java 17向けの違反例、Boot 4.2.0・Java 25の準拠例でDomainの依存方向とSARIF出力を試験する。Bootの再パッケージ済みJARに解析エンジンが入らないことも検証する。
2. Git差分の検証は静的検査とは個別に実行できる。対象は直接依存と同一POM内の単純な版プロパティ。親やBOMを含む実効依存の比較、未コミットのPOMを基準コミットと比較する機能は拡張候補。
3. 例外申請では、一件の理由と修正案をチャットで判断できることを確かめる。二件の違反がある場合に一件への回答がもう一件に波及しないこと、ERRORを免除できないことを確認する。
4. 複数モジュール・独自ソース配置の試験結果は下記に記録する。SQLやOpenAPIは明示的に選ぶ追加検査として評価する。

## 例外承認の合意事項

- 人間が承認した違反は、以後の検証でも同一の対象・条件ならWAIVEDとして扱う。他の違反やERRORは引き続きビルドを失敗させる。
- Domainの依存方向、SQLキーワードの大文字、表別名の最短長は申請不可。直接依存変更と `var` 宣言は個別申請可。任意のOpenAPI検査では `operationId` の例外を操作ごとに申請できる。申請可能でも個々の違反を許すには人間の判断が必要。
- 人間がチャットやPRで承認した対象を、エージェントがリポジトリの台帳に転記できる。開発中の台帳は一つの形式で管理し、各承認に日時を記録する。初期依存7件は承認理由で確認できた2026年11月29日を日単位で転記した。このリポジトリの台帳に廃止規約の承認は0件。廃止IDが残った台帳は検証エラーになる。[登録手順と失効条件](ci-governance.md)

## 動作確認の記録

- PR差分用のActionと同じコマンドを `python3 scripts/test-pr-dependencies.py` で検証した（事前に `./mvnw -Dinvoker.skip install`）。別クローンでも承認済みAだけなら成功し、B追加・Aの再変更・承認撤回で失敗する。未コミットの台帳、壊れた台帳、浅い履歴も試験する。
- Linux（Corretto 25）とWindowsネイティブ（Temurin 25.0.5.1）で、それぞれ `./mvnw verify` と `mvnw.cmd verify` が成功。4つの利用側ビルドを実行し、独自の `java/main`・クラス出力パスを持つリアクターで親はSKIPPED、両モジュールのワイルドカードimportを許容し、Domainの検査を実行することを確認した。

- Javaに埋め込んだSQLは `check-java-sql` で検査する。Spring JDBC・JPAネイティブクエリの固定SQLを対象に、JPQLとの区別、Javaの違反行、動的なSQLのERROR、該当呼び出しのないモジュールのSKIPPEDを試験する。[対応APIと限界](resource-checks.md#javaに直接書いたsqlを検査する)
- 任意のSQL・OpenAPI検査は実ツールで確認。SQLの両規約は申請不可として違反を報告し、OpenAPIの承認は対象の操作を変更すると失効する。SQLの構文エラーとOpenAPIの外部参照はERRORになる。[設定と再現手順](resource-checks.md)
- PR #1のhead `2df7bbb` でGitHub ActionsのPR用5ジョブがすべて成功した。Ubuntu・Windowsで各12件の単体試験と4件の利用側ビルドが成功し、PRの依存差分は承認済みの7件がWAIVEDとなった。[GitHub Actionsの実行結果](https://github.com/netakiryosuke/spring-api-harness/actions/runs/46251060833)
- 2026年11月30日、同じheadのプラグインを空のMavenローカルリポジトリにインストールし、独立したSpring Boot 4.2.0のREST APIに[POM設定例](architecture.md#mavenとの接続)を適用した。利用側の `./mvnw verify` で準拠時はPASS、DomainからInfrastructureの型を参照するとFAIL、その参照を取り除くと再びPASS。Bootの配布JARにもハーネスとArchUnitが含まれないことを確認した。

## レビュー待ちと引き継ぎ

### 承認済みの初期依存7件

2026年11月29日、利用者は必要な初期依存を最新安定版で検証してから承認する方針を確認した。ワイルドカードimport規約の撤回に伴いCheckstyleの依存を外し、Maven 3.10.2とJackson 3.3.0に更新。下記7件をGit差分から個別に特定し、承認者・対象・理由を記録した。以降の依存追加や版変更は別の申請として扱う。[承認台帳](../.harness/exceptions.json)・[バージョン確認と出典](research.md#mvpで固定する候補)

| POM | レビュー対象 | 用途・適用範囲 |
| --- | --- | --- |
| 本体 | `jackson-databind 3.3.0` | SARIFと承認記録の入出力 |
| 本体 | `archunit 1.5.1` | クラス依存解析。検査エンジンの独自再実装を避ける |
| 本体 | `maven-plugin-api 3.10.2`、`maven-core 3.10.2`、`maven-plugin-annotations 3.16.0` | Mojo・プロジェクト情報・プラグイン記述子に使用。3件ともprovided |
| 本体 | `junit-jupiter 6.1.3` | ハーネスの回帰試験専用（test） |
| Boot検証用POM | `spring-boot-starter-validation`（Boot親POM 4.2.0で管理） | DomainでのBean Validationが通ることを確認する利用側fixture専用 |

本体の検査エンジンはプラグインの依存になる。Bootの統合試験でアプリの配布JARにエンジンが混入しないことを確認した。Mavenの固定バージョンや解析対象JDKとの互換性は更新時に再検証する。対象の宣言と構成は [本体のPOM](../pom.xml) と [検証用のPOM](../src/it/spring-boot/pom.xml) を参照。

### ブランチの状況

現在のMVPについて、利用者の判断を待っている個別の例外申請は0件。初期依存7件はすべて承認済み。Centralの最新公開版は `0.2.0`。[利用側のPOM設定](../README.ja.md#自分のプロジェクトで使う)・[Centralの配布ファイル](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.2.0/)

GitHubの既存PR #1〜#4はすべてマージ済み。SQLランタイム試作 `trial-bundled-sql-runtime` と、その前段の調査 `compare-sql-lint-distribution` の内容は `main` に入っている。手元でレビューするブランチは次の2件。[PR #4](https://github.com/netakiryosuke/spring-api-harness/pull/4)

| ブランチ | 現在地 | レビューする差分 |
| --- | --- | --- |
| `fix-sql-release-artifacts` | ローカル。公開版 `v0.2.0` が起点 | SQL解析器の配布修正。先にこのブランチをレビューする |
| `assess-rule-scaling` | ローカル。SQL配布修正を取り込み済み | 規約のパッケージ設計、保守性の調査、計測コード。設計側だけを確認するには `git diff fix-sql-release-artifacts...assess-rule-scaling` を使う |

### 残作業

| 順番と担当 | 作業 | 完了の目安 |
| --- | --- | --- |
| 1. 開発・公開担当 | SQLの配布修正をレビューして `0.2.1` を公開する | Linuxは署名済みの模擬バンドルから利用側で検証済み。修正版の3 OSのCIと同梱物の再配布条件を確認し、`Release` 環境で承認する。公開後は空のMavenキャッシュからZIPを取得し、SQLファイルとJava内SQLのPASS・FAIL・ERRORを検証する。[公開手順](releasing.md) |
| 2. 開発・利用者 | 既存6規約の定義と実行をセット単位に移す | 単純な規約を足す差分が、そのセットと検証例で完結することをレビューする。登録漏れ・結果の重複を検出し、既存の規約ID・診断・承認指紋・POM設定の互換性を確認する。[パッケージと移行手順](rule-design.md#パッケージとクラスの分け方)・[受け入れ条件](rule-design.md#規約追加を再開する条件) |
| 3. 開発・利用者 | 保守性の確認後にプロジェクト別の設定を検討する | 親POMや利用側POMで選ぶ範囲、全件無効時の扱い、SQLファイルとJava内SQLでの選択の統一を検討する。[現行の設定で確認した範囲](rule-design.md#プロジェクトごとの採用方針) |
| 4. 開発・利用者 | 保守性の確認後に追加する規約を選ぶ | DDDではEntity・Value Object・Repositoryの識別方法をレビューする。OpenAPIの外部参照は、仕様書を管理するプロジェクト向けの拡張候補 |

SQL検査は、現行と同じSQLFluffとCPythonを同梱する方式で試作した。事前の解析器比較では44件すべて現行と一致した。利用側のMavenから同梱版を実行しても、引用符なしの日本語1文字の表別名はAL06違反として報告された。公開版 `0.2.0` で判明したOS別ZIPの欠落は、新しいパッチ版での修正対象とする。[SQL検査の配布と互換性](research.md#sql検査の配布と互換性)

マージ制限の有無と承認者の権限は利用側プロジェクトが決める。人間のレビュー待ちでも、合意済みの部分の開発・検証は続行できる。

## 公開準備の確認方法

`./mvnw -Prelease-artifacts verify` で本体、sources、Javadocの3つのJARを `target/` に生成する。本体にMITライセンスを収録し、POMにライセンス、開発者、SCMを記録した。開発版の座標は `io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT`。リリース時はタグ名の先頭の `v` を除いた版で署名・公開する。[公開ワークフロー](../.github/workflows/release.yml)・[Maven Central公開要件](https://central.sonatype.org/publish/requirements/)

初回公開前に試験版 `0.8.3-rc.1` で単体試験21件と利用側ビルド4件が成功した。公開用ZIP内のPOM・プラグイン記述子の版、4件のPGP署名、16件のチェックサムを検証した。ローカルの模擬Portalに同じ公開コマンドで送信し、`PUBLISHED` で終了コード0、`FAILED` で1になることを確認した。

公開後、独立したSpring Boot 4.2.0のRESTアプリで、空のMavenローカルリポジトリを指定してCentralから `0.1.0` を取得した。Corretto 25とMaven Wrapper 3.10.2で `verify` を実行し、既定のJava検査は準拠時に成功、`var` 宣言を加えると失敗した。`layered` を選ぶとDomainからInfrastructureへの参照でも失敗し、修正後は両規約がPASSになった。取得したプラグインのPOMとJARはCentralのSHA-256と一致し、アプリの実行可能JARにハーネスとArchUnitは含まれなかった。[Centralの配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.1.0/)
