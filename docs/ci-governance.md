# ローカル開発、CI、例外の扱い

## エージェントが開発中に行うこと

1. コードを変更したら、作業ツリーで `./mvnw verify` を実行する。PRを作る前から実行できる。CIを使うプロジェクトでは同じコマンドを使う。
2. FAILなら、エージェントが規約ID、対象、修正指針を読み、実装が原因なら自分で修正して再検証する。ERRORならビルド環境や検査失敗の原因を調べる。検査できなかった結果は準拠扱いにしない。
3. 診断が例外申請可で、外部仕様、互換性、誤検知などにより準拠する修正が適切でない場合に限り、エージェントが人間にチャットで判断を求める。申請は「どの違反を」「なぜ残すか」「ほかに試した案」「リスクと補完テスト」が分かる長さにする。PR上でレビューしてもよい。
4. 人間が判断した対象と理由を残す。ほかの違反は通常どおり検査する。コード・依存変更の内容や規約が変われば、その承認を自動で引き継がない。

コンソールでは、位置情報のある診断を `ファイル:行:列` で表示する。列が不明なら `ファイル:行`、行も不明ならファイル名を表示する。

たとえば依存AとBの更新が検出され、Aだけに互換性上の理由がある場合、申請にはAの座標、旧版・新版、互換性試験を示す。Aへの同意でBを許可したり、Mavenの検査全体をスキップしたりはできない。

## 承認した一件を再実行でも許可する

Domainの依存方向、SQLのCP01・AL06は申請不可。直接依存変更と `java.no-var` は個別に申請できる。`var` では所属クラス・メソッドと宣言を含む文を照合する。別の文を加えても承認は維持され、当該文を変えると再承認が必要になる。任意のOpenAPI検査では `operationId` の例外を操作ごとに申請できる。利用側は台帳の `nonWaivableRules` に規約IDを追加して申請不可にできる。個別の承認、誤検知の報告、規約の恒久的な修正はそれぞれ別の判断として扱う。

1. エージェントはSARIFの `results[].properties.waivable` を確かめ、修正が難しい一件を人間に示す。人間が承認した場合、エージェントがその判断をGitルートの `.harness/exceptions.json` に転記できる。チャットまたはPRで誰がどの対象に同意したかをレビューする。台帳の自己申告から本人確認はできない。
2. 下例の `module` は該当runの `properties.approvalModule`、`ruleId` はresultの同名欄、`file` と `target` はresultの `properties`、`fingerprint` は `partialFingerprints["harnessFinding/v1"]` から転記する。`disposition` は意図した例外なら `accepted`、解析器の誤検知なら `false-positive`。理由、承認者、その人が承認した日時（`approvedAt`）を記録する。日時にはオフセットを付ける。日付だけが分かるときは `2026-11-29` のように日付だけを記録する。
3. 静的検査は作業ツリーの台帳をすぐ読み直す。差分検査では台帳も対象のheadにコミットしてから再実行する。ローカル・CIで同じ判定になり、承認対象だけがWAIVED、ほかの違反があればビルドは失敗する。撤回は台帳の該当レコードを取り除く。

```json
{
  "nonWaivableRules": [],
  "exceptions": [
    {
      "module": ".",
      "ruleId": "maven.direct-dependency-change",
      "file": "orders/pom.xml",
      "target": "example:client:jar: 1 → 2",
      "fingerprint": "<SARIFに出た64桁の指紋>",
      "disposition": "accepted",
      "approvedBy": "<実際に承認した人>",
      "approvedAt": "2026-11-29T18:30+09:00",
      "reason": "外部サービスの対応版に揃えるため。互換性試験を確認した。"
    }
  ]
}
```

承認日時は監査用で、WAIVEDになった違反のSARIFにも転記する。日時の精度は承認の適用範囲や有効期限に影響しない。

規約を廃止したときは、そのIDの承認と `nonWaivableRules` の指定を取り除く。廃止済み・未知の規約IDが台帳に残っている場合や、承認日時が欠けている場合はERRORになる。

### PRで例外を一件ずつ確認する

1. 申請者は違反のあるコミットと、対象モジュール・規約ID・ファイル・対象・指紋をPRに示す。残す理由、準拠案、リスク、確認したテストを添える。
2. 承認者は許可する一件を特定してコメントに残す。たとえば「提示された指紋の依存Aの更新を承認します。依存Bは要修正です」と記す。PR全体の承認だけでは、台帳に例外を追加しない。
3. 申請者は承認された一件を台帳に転記する。開発版では任意の `approvalRef` に、個別承認のコメントへのリンクや記録の識別子を残せる。例は `"approvalRef": "https://example.org/orders/pull/42#discussion_r123"`。空白だけの文字列や制御文字は使えない。`0.5.0` を含む未対応版と台帳を共有する間は、この項目を省略する。
4. レビュアーは台帳の差分を見て、承認者と判断の内容を元の記録で確認する。再検査後、許可した一件だけがWAIVEDになり、指紋が一致することを確認する。対象が変わったら改めて判断する。

参照先はWAIVEDのSARIFの `results[].suppressions[].properties.approvalRef` にも出力される。台帳とレポートの共有範囲を考慮し、認証情報を含むURLや非公開の会話本文を記録しない。ハーネスは参照先へのアクセスや承認者の権限確認を行わない。記録の照合はローカルでも完結する。レビューの必須化や承認の撤回をマージ条件に反映する方法は利用プロジェクトが決める。

### 開発版で承認を引き継ぐ条件

台帳と診断のモジュール、規約ID、ファイル、対象、指紋がすべて一致した一件に承認を適用する。指紋には規約版を含める。検査結果の中で同じ指紋が重複した場合は、どちらも申請不可になる。SARIFの位置は検査した時点のソースを指す。

| 検査 | 承認の範囲 |
| --- | --- |
| Javaの型解析を使う検査 | 所属する型・メソッド、構文の種類、対象の文や宣言、その中の相対位置、対象箇所と診断文を照合する。メソッドの戻り型に同じ型が複数回現れる場合は、戻り型全体の中の位置で区別する。先頭に空行を追加しても承認は維持される。対象の文や宣言の中を編集すると、空白やコメントだけでも指紋が変わり得る |
| Java内SQL | 呼び出し側のJavaの文や宣言、式の相対位置、解決したSQL、SQL内の診断対象、方言を照合する。SQLを定数で参照する場合も値の変更を検出する。注釈に指定したSQLはその注釈全体を照合する。同じSQLを使う複数の `@NamedNativeQuery` は、各注釈の名前や結果型の記述で区別する |
| static import | ファイルとインポートしたメンバーを照合する。同じ宣言を複製した場合、出現順で承認を割り当てない |
| Springの循環参照設定 | ファイル全体と設定ドキュメント番号を照合する。Javaソースと同様、LFとCRLFの違いは無視する |
| レイヤー間の依存 | ArchUnitの依存関係の説明から末尾のソース位置を外して照合する。同じメソッドから同じAPIを複数回呼ぶなど、診断を一意に区別できないときは申請できない |
| ApplicationのDTO・Command | 完全修飾型名、修飾子、型パラメーター、継承・実装先、宣言したフィールドとコンストラクタ・メソッドのシグネチャを照合する。recordのコンポーネントは名前と型を宣言順に照合する。同じ型の引数同士でも順序を入れ替えると再承認が必要になる。通常のメンバーの宣言順、注釈、メソッド本体、参照先の型の内部構造は照合しない |

旧版と指紋や対象の表記が変わった承認は引き継がれない。アップグレード時は該当箇所を再検査し、例外を残す必要がある一件だけを人間が改めて確認する。台帳の指紋は自動更新しない。

### 違反を修正したとき

現役規約の特定の違反が消えても、その検査が一部のモジュールや二つのコミットしか見ていない場合があるため、台帳は自動で書き換えない。同一条件での再発にも再承認を求めたい場合は、修正と一緒に該当する承認を取り除く。撤回前の記録はGit履歴から確認できる。

静的検査はGitルート相対のモジュール名、差分検査は `.` とリポジトリ相対のPOMで対象を限定する。チェックアウト先の変更では失効しない。OpenAPIでは対象ファイルの内容も照合する。ファイル・依存座標や版の前後・対象POMの親/BOMなどの依存解決条件・規約の意味上の版が変わると旧記録は適用されない。記録を残している間は、同一条件で再発した違反にも効く。台帳が存在しなければ承認は0件。壊れた台帳や重複はERROR、一意に特定できない違反は申請不可になる。CIで共有するのはこのJSONファイルだけで、台帳以外の審査システムや管理者権限は不要。

## Gitの差分を使う場合

直接依存の版をプロパティで指定し、同じPOMのプロファイルがその値を上書きする場合、既定値が同じでも参照先の変更を報告する。実行時に有効になるプロファイルを限定せず、版が変わり得る変更をレビュー対象にする。

静的検査は未コミットのJavaソースも含む。直接依存の検査は `check-diff` を使い、現実装は比較元と先の完全なコミットIDを受け取る。baseとheadから一意のmerge baseを求め、merge baseからheadまでのPOMを比較する。CIではイベントのbase/headを渡し、GitHubが作るマージ候補コミットとは区別する。直接依存のscope・optional・exclusionsの並べ替えは同じ設定として扱う。依存管理やBOMが参照する `${project.version}` などの座標も比較に含める。プロファイル内に直接依存を持つPOMの追加・削除、依存解決に必要な値をPOMから確定できない場合、浅い履歴はERRORとなる。利用プロジェクトでのマージ可否はGitHub側の設定による。[Git merge-base](https://git-scm.com/docs/git-merge-base)・[GitHubイベント](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)

ビルド差分では、ソースとリソースのルート、`packaging`、モジュール構成、プラグイン設定のマージ属性、`repositories` と `pluginRepositories` を比較する。プラグイン座標や保護された設定が参照するプロパティは、同じPOMの定義とプロファイルをたどって承認指紋に含める。POMで宣言した実行について、同じフェーズで動く可能性がある場合は同一プラグイン内とプラグイン間の相対順序を比較する。親POMなど別ファイルから継承した任意のプロパティや、実行時に渡す値の解決はEffective POMを使う検証の課題として残る。

POMの `harness.disabledRules` プロパティは、プラグイン設定の `disabledRules` と同様に検査範囲の変更として扱う。ビルド変更規約を無効にしていても、親POMやBOMなどの変更により有効な直接依存規約の判定に必要な情報を確定できなければ `ERROR` になる。

| 手法 | 得られる範囲 | 採用判断 |
| --- | --- | --- |
| 行の差分 | 各種ファイルの変更 | POMの書式差も拾うため、対象パスの列挙までに使う |
| 名前空間を考慮したXML比較 | 直接依存の追加・削除・版変更、同じPOMの単純なプロパティ | 初期実装。座標と変更前後の値を報告 |
| Effective POM | 親、BOM、プロファイルを反映 | 解決環境の固定と複数ビルドの費用が発生 |
| 解決済みグラフ | 推移依存や競合解決後の変化も含む | 解決元・キャッシュ・動的バージョンの統制が必要 |

## 利用プロジェクトの運用

ハーネスが提供するのは診断、レポート、終了コードである。組織・リポジトリでチェックを必須にするか、誰にマージを許すかは利用プロジェクトが決める。Required Status Checks、Rulesets、CODEOWNERSはそのための選択肢で、ハーネス導入の前提やMVPの受け入れ条件には含めない。CIを採用する場合はサンプルworkflowで始められ、複数リポジトリで共有する場合はReusable Workflowが候補になる。[GitHub Rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets)・[Workflowの再利用](https://docs.github.com/en/actions/concepts/workflows-and-actions/reusing-workflow-configurations)


## PRの差分検査

利用側リポジトリの `.github/workflows/check-diff.yml` に以下を置く。`HARNESS_COMMIT_SHA` は利用するハーネスの完全なコミットSHAで置き換える。LinuxランナーでGit履歴を取得し、JDK 25をセットアップして、PRのbaseとheadを渡す。差分検査に必要な設定はこのワークフローで完結し、利用側のPOMにプラグインを追加する必要はない。 [Actionの定義](../.github/actions/check-diff/action.yml)・[外部Actionの呼び出し方](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax#example-using-a-public-action-in-a-subdirectory)

```yaml
name: Check Maven pull request diffs
on: pull_request
permissions:
  contents: read
jobs:
  check-diff:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
        with:
          ref: ${{ github.event.pull_request.head.sha }}
          fetch-depth: 0
          persist-credentials: false
      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880
        with:
          distribution: corretto
          java-version: '25'
      - uses: netakiryosuke/spring-api-harness/.github/actions/check-diff@HARNESS_COMMIT_SHA
        with:
          base: ${{ github.event.pull_request.base.sha }}
          head: ${{ github.event.pull_request.head.sha }}
```

Actionは自身の固定版のWrapperとPOMでハーネスをビルドし、対象プロジェクトのGitオブジェクトとheadの台帳を読む。対象のMavenビルドは起動しない。`check-diff` は、直接依存に加えて、POMの依存解決条件、ビルド設定、Wrapper、ハーネス設定、GitHub Actionsのワークフローと検証対象の変更を別の規約で報告する。結果は対象リポジトリの `target/spring-api-harness/diff.sarif` に保存する。直接依存をPOMから確定できない場合はERRORとなる。静的検査は通常の `verify` で実行する。

Actionの呼び出し側で `with.disabled-rules` にカンマ区切りの規約IDを指定すると、その差分規約が `SKIPPED` になる。Mavenから直接実行するときは、プラグイン設定の `disabledRules` または `-Dharness.disabledRules=規約ID,規約ID` を使う。 [規約IDの一覧](rules.md)

## Consumer workflow example

次は**利用するアプリのリポジトリ**に置くGitHub Actionsの例。PRと `main` へのpushでCorretto 25を使う。アプリのPOMでプラグインの `0.5.0` と検査を指定し、Maven Wrapper 3.10.2をコミットしておく。ランナーはビルド中にプラグインをCentralから取得する。SQL検査を選んだ場合は、対応環境でSQLランタイムも自動取得する。

```yaml
name: Verify application
on:
  pull_request:
  push:
    branches: [main]
permissions:
  contents: read
jobs:
  verify:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1
        with:
          persist-credentials: false
      - uses: actions/setup-java@d1374f8ac74474200d16ef8ecee22c7ae7a51880
        with:
          distribution: corretto
          java-version: '25'
      - name: Verify the application
        run: ./mvnw -B -ntp verify
```

PRの依存関係や設定の変更も検査する場合は、[PRの差分検査](#prの差分検査)を追加する。
