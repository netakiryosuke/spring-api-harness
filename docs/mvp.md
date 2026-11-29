# MVPと実装計画

## 利用者と合意した範囲

開発の基本はエージェントによるローカル実行。エージェントは検査結果を読んで実装を直し、準拠が難しい理由がある場合だけ人間にチャットで例外を申請する。CIでも同じ検査を呼べる。マージを禁止するGitHub設定の運用は利用側が担う。[運用と例外申請の具体例](ci-governance.md)

Maven実行環境はJDK 25を優先する。Java 17・8は検査対象として可能な範囲で扱う。JDK 17・8上でハーネス自体を起動することは必須条件に含めない。

## 最初の3規約と受け入れ条件

| 利用場面 | 規約 | 受け入れ条件 |
| --- | --- | --- |
| ローカルでJavaを変更 | DomainからApplication、Infrastructure、Presentationへの静的依存を禁止 | 禁止方向の依存を報告し、DomainでBean Validationを使う準拠例はPASS |
| ローカルでJavaを変更 | ワイルドカードimportを禁止 | 通常・staticのワイルドカードを検出し、明示importに直すとPASS |
| 依存ライブラリを変更 | 直接依存の追加・削除・版変更を検出 | 比較対象と座標・変更前後を報告。空白や要素の並べ替えを違反として報告しない。判定不能はERROR |

## 検証状況と次の段階

1. Maven Wrapper 3.3.4とMaven 3.9.16を固定。JDK 25で利用側プロジェクトをビルドする。Java 8向けの準拠例、Java 17向けの違反例、Boot 4.2.0・Java 25の準拠例で静的な2規約とSARIF出力を試験する。Bootの再パッケージ済みJARに解析エンジンが入らないことも検証する。
2. Git差分の検証は静的検査とは個別に実行できる。対象は直接依存と同一POM内の単純な版プロパティ。親やBOMを含む実効依存の比較、未コミットのPOMを基準コミットと比較する機能は拡張候補。
3. 例外申請では、一件の理由と修正案をチャットで判断できることを確かめる。二件の違反がある場合に一件への回答がもう一件に波及しないこと、ERRORを免除できないことを確認する。
4. 複数モジュール・独自ソース配置の試験結果は下記に記録する。SQLやOpenAPIは明示的に選ぶ追加検査として評価する。

## 例外承認の合意事項

- 人間が承認した違反は、以後の検証でも同一の対象・条件ならWAIVEDとして扱う。他の違反やERRORは引き続きビルドを失敗させる。
- Domainの依存方向は申請不可。ほかの規約はレビューまで暫定的に個別申請できる。申請可能でも個々の違反を許すには人間の判断が必要。
- 人間がチャットやPRで承認した対象を、エージェントがリポジトリの台帳に転記できる。[登録手順と失効条件](ci-governance.md)

## 動作確認の記録

- PR差分用のActionと同じコマンドを `python3 scripts/test-pr-dependencies.py` で検証した（事前に `./mvnw -Dinvoker.skip install`）。別クローンでも承認済みAだけなら成功し、B追加・Aの再変更・承認撤回で失敗する。未コミットの台帳、壊れた台帳、浅い履歴も試験する。
- Linux（Corretto 25）とWindowsネイティブ（Temurin 25.0.5.1）で、それぞれ `./mvnw verify` と `mvnw.cmd verify` が成功。4つの利用側ビルドを実行し、独自の `java/main`・クラス出力パスを持つリアクターで親はSKIPPED、同名ファイルの同じimportでもordersの承認はbillingに波及しないことを確認した。
- [Spring Petclinicの検証対象コミット](https://github.com/spring-projects/spring-petclinic/tree/6b2ad3e46f086bcafdb102314a605e837f582e1e) で、アプリのPOMを変更せず `./mvnw -B -ntp io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:check` を実行。mainのJava 30ファイル、検出0件、Linux・JDK 25でWrapper込み6.24秒（1回の観測）。この結果だけでは誤検知率や他プロジェクトの所要時間は推定できない。

- 任意のSQL・OpenAPI検査は実ツールで確認。SQL二規約のうち一件を承認しても別の規約違反はFAILとなる。SQLの構文エラーとOpenAPIの外部参照はERRORになる。[設定と再現手順](resource-checks.md)

## レビュー待ちと引き継ぎ

### このブランチの初期依存8件

`main`（`d3d22fc`）からのPR差分をローカルで検証すると、次の新規宣言が未承認でFAILになる。本番用の [例外台帳](../.harness/exceptions.json) は空。いずれも `maven.direct-dependency-change` の個別判断で、規約全体の無効化は不要。承認する場合は対象のライブラリを指定すれば、エージェントが一致するSARIFの指紋と理由を転記する。

| POM | レビュー対象 | 用途・適用範囲 |
| --- | --- | --- |
| 本体 | `jackson-databind 2.23.0` | SARIFと承認記録の入出力 |
| 本体 | `checkstyle 14.4.0`、`archunit 1.5.1` | 標準のimport検査とクラス依存解析。検査エンジンの独自再実装を避ける |
| 本体 | `maven-plugin-api 3.9.16`、`maven-core 3.9.16`、`maven-plugin-annotations 3.16.0` | Mojo・プロジェクト情報・プラグイン記述子に使用。3件ともprovided |
| 本体 | `junit-jupiter 6.1.3` | ハーネスの回帰試験専用（test） |
| Boot検証用POM | `spring-boot-starter-validation`（Boot親POM 4.2.0で管理） | DomainでのBean Validationが通ることを確認する利用側fixture専用 |

本体の検査エンジンはプラグインの依存になる。Bootの統合試験でアプリの配布JARにエンジンが混入しないことを確認した。Mavenの固定バージョンや解析対象JDKとの互換性は更新時に再検証する。対象の宣言と構成は [本体のPOM](../pom.xml) と [検証用のPOM](../src/it/spring-boot/pom.xml) を参照。

### 継続して追跡する項目

| 担当 | 残っている判断・作業 | 完了の目安 |
| --- | --- | --- |
| 利用者 | 暫定的に申請可能な5規約（`checkstyle.AvoidStarImport`、`maven.direct-dependency-change`、`sqlfluff.CP01`、`sqlfluff.AL06`、`spectral.operation-operationId`）のうち、申請不可にするものがあるか | 禁止にする規約IDを特定し、組織固有なら `nonWaivableRules`、共通方針なら規約定義に反映 |
| 利用者 | 実際の例外申請があった場合、その違反・理由を確認 | 同意を記録するか、実装修正を指示。規約自体に不備があれば規約変更として扱う |
| 開発・利用者 | SQL/OpenAPIの対象拡大と追加のDDD規約 | 任意検査を既定にするか、外部参照・埋め込みSQLの範囲、Entity/VO/Repositoryを識別するマーカーを決める |
| 開発 | GitHubホストのCIで初回実行結果を確認 | pushまたはPR後にLinux・Windowsと依存差分ジョブを確認 |
| 公開担当 | Maven Centralで使用する名前空間、正式版番号、署名・公開 | 本体・sources・JavadocのJARはローカル生成済み。名前空間の権限を確認し、正式版の署名・公開を判断 |

マージ制限の有無と承認者の権限は利用側プロジェクトが決める。人間のレビュー待ちでも、合意済みの部分の開発・検証は続行できる。

## 公開準備の確認方法

`./mvnw -Prelease-artifacts verify` で本体、sources、Javadocの3つのJARを `target/` に生成する。本体にMITライセンスを収録し、POMにライセンス、開発者、SCMを記録した。開発版の座標は `io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT`。署名・アップロードは公開担当の判断後の工程。[Maven Central公開要件](https://central.sonatype.org/publish/requirements/)
