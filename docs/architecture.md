# 要件とアーキテクチャ案

利用者は既存のSpring Bootアプリの開発者、規約を管理する保守者、例外を判断する承認者である。目標は、同じ入力に同じ判定を返し、誰が何を承認したかを後から確かめられること。DDDとレイヤードアーキテクチャは選択可能な規約セットとして扱う。以下は設計レビュー用の提案である。

## 利用者から見た契約

| 利用場面 | 要件 | 確認方法 |
| --- | --- | --- |
| アプリへ導入 | 既存の親POMを維持したままプラグインを追加できる。アプリの実行時classpathに解析エンジンを含めない | 最小のBootサンプルで実行し、依存ツリーと再パッケージ済みJARの両方を点検 |
| ローカルで修正 | Wrapperのverifyで選択した規約を実行。違反ごとに場所、理由、修正指針、例外可否を提示 | 実際の利用側POMの正常・違反fixtureで終了コードとレポートを照合 |
| CIで検証 | ローカルと同じコマンドで診断と終了コードを返し、必要に応じて明示したGit差分を検査 | 例外申請と利用側の設定は [CIと例外承認](ci-governance.md) を参照 |
| 規約の保守 | 定義からカタログを生成し、設定と説明に同じIDを使う。規約の追加は同じセット内で完結 | 新規規約が実行と文書の両方に現れることを確認 |
| 再現性と運用 | 実行環境、対象入力、解析器・規約・設定・承認の版を記録。相対パス、順序、文字コードを固定 | クリーンな2ディレクトリで比較。Windowsでも同じ結果。実行時刻は監査情報に分ける |
| 導入費用・速度 | 初期は単一のMavenプラグイン。ローカルの通常検証にGitHub認証、DB、LLM、コンテナを要求しない | 取得済み依存でのオフライン実行。クラス読込回数と経過時間を記録し、追加エンジンの判断材料にする |

## Mavenとの接続

パッケージングは `maven-plugin`、artifactId案は `spring-api-harness-maven-plugin`。座標の名前空間は公開権限の確認後に決める。配布にはソース・Javadoc・署名・ライセンス・SCM等のメタデータが必要になるため、公開はMVPのローカル導入試験と別に扱う。[Mavenのプラグイン開発](https://maven.apache.org/guides/plugin/guide-java-plugin-development.html)・[Central公開要件](https://central.sonatype.org/publish/requirements/)

利用側は固定バージョンを `build/plugins` に記載し、たとえば次のように有効化する。ローカルにインストールした開発版で使える設定例。親の `pluginManagement` に置くだけでは実行対象にならない。

```xml
<plugin>
  <groupId>io.github.netakiryosuke</groupId>
  <artifactId>spring-api-harness-maven-plugin</artifactId>
  <version>0.1.0-SNAPSHOT</version>
  <configuration>
    <ruleSets>
      <ruleSet>java</ruleSet>
      <ruleSet>layered</ruleSet>
    </ruleSets>
    <basePackage>com.example.orders</basePackage>
  </configuration>
  <executions>
    <execution>
      <id>verify-project-rules</id>
      <phase>verify</phase>
      <goals>
        <goal>check</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

1. `check` Mojoは各対象モジュールで `MavenProject` から基底ディレクトリ、compile source roots、main resources、コンパイル出力、解決済みcompile classpathを取得する。Maven API・アノテーションはprovided、解析エンジンはプラグイン依存。利用アプリのクラスをプラグインJVMにロードして実行しない。[MavenProject API](https://maven.apache.org/ref/3.10.2/maven-core/apidocs/org/apache/maven/project/MavenProject.html)・[Mavenのクラスローダー](https://maven.apache.org/guides/mini/guide-maven-classloading.html)
2. 設定から期待する検査と入力の一覧を作る。MVPはmainの通常Javaソースとクラスを対象とし、Bootの実行可能JARから逆算せず、再パッケージ前のコンパイル出力を使う。依存JARは型の解決のみに使用する。外部型を解決できず規約の意味が変わる場合はERROR。Java内のSQLは独立したGoalでmainのJavaソースを型解決し、検出箇所を元のファイルに対応付ける。[SQLの検査範囲](resource-checks.md)
3. ArchUnitのクラス集合はモジュールごとに一度作る。結果をメモリで集め、規約ID・対象別に並べる。エンジンが失敗しても、独立した他の検査結果を可能な限り返す。
4. 予定した検査との照合後、モジュールのビルドディレクトリ下の `spring-api-harness/results.sarif` に今回の結果を出す。途中失敗で以前の成功結果を再利用しないよう一時出力から置き換え、書き込み失敗もERRORにする。各Mojoの状態は実行単位に閉じ、並列ビルドで出力先を共有しない。
5. 承認照合と集約はMaven APIに依存しない処理にまとめる。違反なら `MojoFailureException`、設定・解析・出力が不成立なら `MojoExecutionException` を返す。差分検証は別Goal案 `check-diff` とし、リポジトリ単位で明示した2コミットに一度だけ実行する。GitHub APIはMojoに組み込まない。

POMだけの親モジュールのクラス検査はSKIPPEDと記録し、親自身のPOM差分は対象に残す。既存の複数モジュールでは選択したjarごとに静的検査を行う案とし、リアクター全体の循環やモジュールをまたぐ完全な解析は追加段階に置く。親POM継承の二重実行と、選択漏れはfixtureで確認する。CIでの運用は [ローカル開発、CI、例外の扱い](ci-governance.md) を参照。

例の `layered` セットは、指定したベースパッケージの下の `domain`、`application`、`infrastructure`、`presentation` を既定の層とする案。たとえば `com.example.orders.domain.Order` が `com.example.orders.infrastructure.OrderDao` を型参照するとFAILになる。層名が異なるアプリには明示マッピングを許す。`layered` を選ばない場合（従来の `java` 単独指定・既定設定を含む）、依存方向の検査はSKIPPEDになる。

## 規約選択と設定の解決

提案する優先順は「規約の既定値 → 明示選択したセット → プロジェクトの個別上書き」。セットは集合として統合する。同じIDに異なる値が出た場合は個別指定で解消し、順序による上書きは行わない。未知のID、異なる定義のID衝突、必須設定欠落、依存規約の無効化はERROR。意図的な無効化と適用外には理由を付ける。CIで設定を保護する方法は利用側の運用に委ねる。

## 結果と合否

規約定義にはID・意味上の版・適用対象・重大度・例外可否、検査実行には対象モジュール・エンジン版・実行の成否、個別の検出には場所・対象・修正指針・識別情報を持たせる。結果0件は実行成功を確認したときだけ準拠を表す。

| 状態 | 粒度と条件 | ビルドへの影響 |
| --- | --- | --- |
| PASS | 対象のある検査が正常に完了し、違反が0件 | 成功 |
| FAIL | 例外が有効でない個別違反 | blockingなら失敗、助言レベルなら表示して継続 |
| WAIVED | 特定の検出に有効な人間の承認が一致 | その検出だけを許容。承認参照と元の診断を残す |
| ERROR | 必要入力の欠落、対象解決失敗、解析器・出力・承認照会の障害など | 必ず失敗。例外承認の対象外 |
| SKIPPED | 承認された設定で無効、または宣言済みの適用範囲外 | 理由を表示。必須の検査が未実行ならERROR |

全体は「ERRORあり → 異常終了、未承認blockingあり → 規約違反で終了、それ以外 → 成功」。WAIVEDやSKIPPED件数をPASSに加算しない。有効規約が一つもない必須プロファイル、対象パッケージの指定ミスによる0クラスはERRORとする。ローカルではGitルートの台帳を読み、ネットワークなしで個別の承認を再評価する。入力がない場合は未承認とする。[承認登録と再実行](ci-governance.md)

SARIF 2.1.0を機械可読の公開形式にする。エンジンごとのrunに `tool.driver.rules`、`results[].ruleId`、相対URI、実際に得られたregion、安定した `partialFingerprints` を載せる。例外は `suppressions`（external、accepted）と承認参照を添える。ツール異常は `invocations[].executionSuccessful` と通知に記録する。規約ごとの実行状態と件数はrunの `properties` に置き、位置のない違反に架空の行番号を付けない。SARIF閲覧サービスへの送信は合否判定に不要。[SARIF 2.1.0](https://docs.oasis-open.org/sarif/sarif/v2.1.0/os/sarif-v2.1.0-os.html)
