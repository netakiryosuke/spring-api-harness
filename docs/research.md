# 調査と技術選定

調査日は2026年11月29日（日本時間）。開始時点のコミット `313078a` の追跡ファイルは LICENSE（MIT）、表題のみのREADME、PROMPT.mdの3件だった。POM、Wrapper、ソース、CI、既存の設計決定はなかった。以下のバージョンは公式文書・配布メタデータで確認した候補で、この組み合わせでの動作は実装前の技術検証事項である。

## 開発プロセスから取り入れるもの

- OpenAIの事例では、エージェントが参照する知識をリポジトリに置き、構造上の制約を検査して修正指針を返す。ここでは短いAGENTS.mdと規約定義からの説明生成に活かす。[Harness engineering](https://openai.com/index/harness-engineering/)
- Cookbookの反復開発例では、各段階の完了条件と人間の判断を記録する。本プロジェクトでは技術検証の合格条件と例外承認の対象を明文化する。[Iterating Development Workflows with Codex](https://developers.openai.com/cookbook/examples/codex/iterating-development-workflows-with-codex)
- Anthropicの長時間タスクの事例は、小さな機能単位と外から再現できる検証が引き継ぎを助けることを示す。後続記事は作成と評価を分け、評価基準を具体化している。これを少数の規約による一巡テストと、評価する側の権限分離に応用する。[長時間エージェント](https://www.anthropic.com/research/effective-harnesses-for-long-running-agents)・[アプリ開発での評価設計](https://www.anthropic.com/research/harness-design-long-running-apps)

## 類似OSSで利用できる範囲

| プロジェクト | 確認した実装・配布形態 | ライセンス・保守の観測 | 本プロジェクトに引き寄せた判断 |
| --- | --- | --- | --- |
| [bycode/spring-boot-agent-harness](https://github.com/bycode/spring-boot-agent-harness) | Java 25、Boot 4、Modulithを使うスターター。サンプル、ArchUnit、検証スクリプト、エージェント指示を同梱 | LICENSEはMIT。既定ブランチ先頭は4月12日、`72d6e00d404f` | 失敗時に短い診断を返す点を参考にする。既存アプリへ検査だけを導入する用途にはテンプレート移植が必要 |
| [ryanhaqueIT/harness-engineering-template](https://github.com/ryanhaqueIT/harness-engineering-template) | 複数言語向けテンプレート。リポジトリの検査をスクリプトから起動 | 既定ブランチ先頭は6月8日、`bb70e453a567`。READMEはMIT表記、ルートのLICENSEとAPIのライセンス識別は確認できず | 単一コマンドと失敗時の報告を参考にする。Javaクラス構造と個別例外の検証は別途必要 |
| [Société Générale ArchUnit Maven plugin](https://central.sonatype.com/artifact/com.societegenerale.commons/arch-unit-maven-plugin/5.0.0) | 規約JARをプラグイン依存にできる。組み込み規約と共有規約をPOMで選択できる | Centralの5.0.0 POMはApache 2、共通core 5.0.1を参照。Centralメタデータの最終更新は2025年12月。指定GitHub URL/APIは調査時404、公開済みREADMEの検索結果と配布POMは確認できた | ArchUnit規約のコピーを不要にする目的は既に達成。個別の構造化違反、解析不成立、部分的な例外を取り出せるかを先に評価する |
| [AWS AI-DLC workflows](https://github.com/awslabs/aidlc-workflows) | 複数エージェント向けに段階的な開発手順を配布 | MIT-0。既定ブランチ先頭は11月28日、`c903d599fa49` | フェーズと承認点の参考。導入側が使うエージェントや開発手順は自由とする |

活動日は既定ブランチのコミットで、将来の保守保証を表さない。Société Générale版の現行保守窓口は未確認。[指定リポジトリ](https://github.com/societe-generale/arch-unit-maven-plugin)・[配布メタデータ](https://repo.maven.apache.org/maven2/com/societegenerale/commons/arch-unit-maven-plugin/maven-metadata.xml)

## MVPで固定する候補

| 用途 | 提案 | 選定理由と検証事項 |
| --- | --- | --- |
| Java / Spring Boot | ハーネスの必須試験はJDK 25。検証アプリはBoot 4.2.0、Java 25 | Boot 4.2.0の下限はJava 17。ハーネスのコンパイルターゲットは21、動作確認環境は25とする。Bootはサンプルのみに必要。Java 17でMavenを起動する既存利用者への対応は別の選択となる。[Boot](https://docs.spring.io/spring-boot/system-requirements.html) |
| Maven / Wrapper | Maven 3.10.2、Wrapper 3.3.4、only-script。UnixとWindowsの両方を配布 | 安定版3.10.2に実行環境とプラグインAPIを揃える。配布URLと配布ZIPのSHA-256を固定し、初回取得時の不一致をテストする。[Maven配布](https://maven.apache.org/download.cgi)・[Wrapper](https://maven.apache.org/tools/wrapper/) |
| Maven Plugin Tools / Invoker | 3.16.0 / 3.10.1 | Maven 3系向けの記述子をアノテーションから生成し、利用側POMを使う別ビルドで検査。実行JVM、親子POMの継承を組み合わせて確認する。[Plugin Tools](https://maven.apache.org/plugin-tools/maven-plugin-plugin/)・[Invoker](https://maven.apache.org/plugins/maven-invoker-plugin/) |
| ArchUnit | コア1.5.1 | コンパイル結果を一度読み、同じモデルに複数の標準ArchRuleを適用できる。JUnit実行は利用側に不要。POMはApache-2.0と同梱ASMのBSDを記載。[ガイド](https://www.archunit.org/userguide/html/000_Index.html)・[配布POM](https://repo.maven.apache.org/maven2/com/tngtech/archunit/archunit/1.5.1/archunit-1.5.1.pom) |
| Git差分 / 出力 | Git CLIとJDKの名前空間対応XMLパーサー、SARIF 2.1.0 | Gitが必要なのは差分検証時。バージョンをCIの実行環境で記録する。既存の静的解析ビューアーに渡す形式を選び、合否はプラグインでも返す。[Git](https://git-scm.com/docs/git-merge-base)・[SARIF標準](https://docs.oasis-open.org/sarif/sarif/v2.1.0/os/sarif-v2.1.0-os.html) |

2026年11月29日に初期直接依存の公開版を確認した。Maven 4 RC、Plugin Tools 4 beta、JUnit 6.2 M1などのプレビュー版は安定版に含めていない。Maven Core・Plugin APIは3.10.2、Plugin Annotationsは3.16.0。[Mavenリリース履歴](https://maven.apache.org/docs/history.html)・[Plugin Toolsの安定版](https://maven.apache.org/plugin-tools/download.cgi)

ArchUnitは1.5.1、JUnit Jupiterは6.1.3、利用側fixtureのSpring Boot Starter Validationは4.2.0。`dependency:list` でBoot親POMから解決された版も確認した。Jackson Databindは2系の最新版2.23.0から、現行メジャーの安定版3.3.0（`tools.jackson.core`）へ移行した。[ArchUnit配布履歴](https://repo.maven.apache.org/maven2/com/tngtech/archunit/archunit/maven-metadata.xml)・[JUnit配布履歴](https://repo.maven.apache.org/maven2/org/junit/jupiter/junit-jupiter/maven-metadata.xml)・[Boot Starter Validation配布履歴](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-starter-validation/maven-metadata.xml)・[Jacksonのリリース](https://github.com/FasterXML/jackson/wiki/Jackson-Releases)

## 次段階の候補

コストは入力の量、別プロセス・外部サービスの有無に基づく設計上の見積もり。実行時間と偽陽性率は未計測。ライセンスは主要リポジトリまたはコアの表示で、レシピ、プラグイン、同梱物の条件は導入する版ごとに照合する。

| 候補 | 取得できる結果と実行上の負担 | 採用条件 |
| --- | --- | --- |
| [PMD](https://pmd.github.io/) | Java上でASTを検査、XML/SARIFを取得可能。7.30.0のリリースを確認。BSD系 | Checkstyleで表せない型・AST規約が生じた段階で、型解決に必要なclasspathと解析時間を比較 |
| [Spotless](https://github.com/diffplug/spotless) / [OpenRewrite](https://docs.openrewrite.org/) | フォーマット差分／型情報を使うレシピ。Maven統合あり、コアはいずれもApache-2.0。解析と書き換えに別の実行費用 | 整形はSpotless、構造変更はOpenRewrite。明示的な修正操作とし、検証時にファイルを書き換えない |
| [SQLFluff](https://docs.sqlfluff.com/) / [Spectral](https://github.com/stoplightio/spectral) | 方言を指定したSQLの位置付き結果／OpenAPI文書の診断。Python（MIT）／Node系（Apache-2.0）の配布が加わる | SQLファイルと仕様ファイルを対象に、固定版の任意CIジョブでJSON結果を取得。未導入と解析失敗を区別 |
| [JUnit](https://github.com/junit-team/junit-framework) / [Spring Test・MockMvc](https://docs.spring.io/spring-framework/reference/testing/mockmvc.html) / [Testcontainers](https://github.com/testcontainers/testcontainers-java) | JUnit（EPL-2.0）とMockMvc（Apache-2.0）は契約の実行結果を返す。実DB試験にはコンテナ環境と起動時間が加わる（Testcontainers JavaはMIT） | ハーネスの単体試験と、利用アプリ固有の契約・DB試験を区別。前者はMVPから、後者は必要なfixtureに限定 |
| [Error Prone](https://github.com/google/error-prone) / [SpotBugs](https://github.com/spotbugs/spotbugs) | javac診断／バイトコード解析レポート。Apache-2.0／LGPL系。前者はコンパイラの版、後者は解析可能なclass版に依存 | コンパイル時のAPI誤用やバグパターンが追加要件になった段階で個別評価 |
| [jMolecules](https://github.com/xmolecules/jmolecules) / [Spring Modulith](https://github.com/spring-projects/spring-modulith) | DDDの明示的な型・注釈／モジュール境界の検査。ともにApache-2.0。導入アプリのモデルと構成に影響 | 既に採用するプロジェクト向けの規約セットとして評価 |
| [Gitleaks](https://github.com/gitleaks/gitleaks) / [Trivy](https://github.com/aquasecurity/trivy) | 別バイナリによる秘密情報／脆弱性等のレポート。MIT／Apache-2.0。後者はDBの更新でも結果が変わる | 独立したCI検査。導入時は結果の秘匿、DBの版、SARIF連携を評価 |
| [JGit](https://github.com/eclipse-jgit/jgit) / [Git CLI](https://github.com/git/git) | JGitはJVM内で履歴を読める（EDL-1.0）。Git CLIはCIで使うGitと同じ履歴解釈、配布はGPLv2を基本とする | MVPは既設CLIの機能を利用。プロセス起動費やWindowsでの導入が問題になればJGitを比較 |

## 実行方式の比較

| 方式 | 利用側が維持するもの | 規約追加・障害対応のコスト |
| --- | --- | --- |
| 各Mavenプラグインを直接設定 | 各execution・レポート・抑制設定。共通親POMに集約できるが既存親との統合が必要 | 標準規約の追加は安価。解析失敗と未承認違反を区別し、個別に再判定する仕組みは別途必要 |
| 既存ArchUnitプラグイン＋他の標準プラグイン | 共有規約JARとPOM。Java構造検査だけなら有力 | 既存の実行・設定を再利用できる。途中失敗で他の診断を収集できるか、構造化された対象情報を取得できるか未検証 |
| 一つのMojoから既存エンジンを使う（提案） | 利用側は一つのexecutionと規約選択 | エンジンごとに入力と結果の変換を維持する費用が生じる。規約本体は各ツールの標準形式に残り、合否・例外照合を一度実装すれば済む |

既存プラグインが構造化結果と異常を欠落なく提供することを実証できればその部分を再利用する。標準出力の文言解析や、Maven内から別のMavenライフサイクルを再帰起動する統合は避ける。比較の実験と採否条件は [MVPと実装計画](mvp.md) に示す。

5.0.0の配布ソースを追加調査した。ArchUnitMojoはRuleInvokerServiceから一つの文字列を受け取り、例外も規約違反もMojoFailureExceptionで返す経路がある。ローカル実装ではArchUnitコアのEvaluationResultから依存辺を取得し、検査異常と違反を区別する。[配布ソース](https://repo.maven.apache.org/maven2/com/societegenerale/commons/arch-unit-maven-plugin/5.0.0/arch-unit-maven-plugin-5.0.0-sources.jar)
