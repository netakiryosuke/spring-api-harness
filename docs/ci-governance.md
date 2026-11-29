# ローカル開発、CI、例外の扱い

## エージェントが開発中に行うこと

1. コードを変更したら、作業ツリーで `./mvnw verify` を実行する。PRを作る前から実行できる。CIを使うプロジェクトでは同じコマンドを使う。
2. FAILなら、エージェントが規約ID、対象、修正指針を読み、実装が原因なら自分で修正して再検証する。ERRORならビルド環境や検査失敗の原因を調べる。検査できなかった結果は準拠扱いにしない。
3. 診断が例外申請可で、外部仕様、互換性、誤検知などにより準拠する修正が適切でない場合に限り、エージェントが人間にチャットで判断を求める。申請は「どの違反を」「なぜ残すか」「ほかに試した案」「リスクと補完テスト」が分かる長さにする。PR上でレビューしてもよい。
4. 人間が判断した対象と理由を残す。ほかの違反は通常どおり検査する。コード・依存変更の内容や規約が変われば、その承認を自動で引き継がない。

たとえば依存AとBの更新が検出され、Aだけに互換性上の理由がある場合、申請にはAの座標、旧版・新版、互換性試験を示す。Aへの同意でBを許可したり、Mavenの検査全体をスキップしたりはできない。

## 承認した一件を再実行でも許可する

Domainの依存方向、SQLのCP01・AL06は申請不可。直接依存変更は個別に申請できる。OpenAPIのoperationId規約は可否のレビューまで暫定的に申請できる。利用側は台帳の `nonWaivableRules` に規約IDを追加して申請不可にできる。個別の承認、誤検知の報告、規約の恒久的な修正はそれぞれ別の判断として扱う。

1. エージェントはSARIFの `results[].properties.waivable` を確かめ、修正が難しい一件を人間に示す。人間が承認した場合、エージェントがその判断をGitルートの `.harness/exceptions.json` に転記できる。チャットまたはPRで誰がどの対象に同意したかをレビューする。台帳の自己申告から本人確認はできない。
2. 下例の `module` は該当runの `properties.approvalModule`、`ruleId` はresultの同名欄、`file` と `target` はresultの `properties`、`fingerprint` は `partialFingerprints["harnessFinding/v1"]` から転記する。`disposition` は意図した例外なら `accepted`、解析器の誤検知なら `false-positive`。レビュー用の理由と承認者も記録する。
3. 静的検査は作業ツリーの台帳をすぐ読み直す。差分検査では台帳も対象のheadにコミットしてから再実行する。ローカル・CIで同じ判定になり、承認対象だけがWAIVED、ほかの違反があればビルドは失敗する。撤回は台帳の該当レコードを取り除く。

```json
{
  "version": 1,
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
      "reason": "外部サービスの対応版に揃えるため。互換性試験を確認した。"
    }
  ]
}
```

静的検査はGitルート相対のモジュール名、差分検査は `.` とリポジトリ相対のPOMで対象を限定する。チェックアウト先の変更では失効しない。OpenAPIでは対象ファイルの内容も照合する。ファイル・依存座標や版の前後・対象POMの親/BOMなどの依存解決条件・規約の意味上の版が変わると旧記録は適用されない。記録を残している間は、同一条件で再発した違反にも効く。台帳が存在しなければ承認は0件。壊れた台帳や重複はERROR、一意に特定できない違反は申請不可になる。CIで共有するのはこのJSONファイルだけで、台帳以外の審査システムや管理者権限は不要。

## Gitの差分を使う場合

静的検査は未コミットのJavaソースも含む。直接依存の検査は `check-diff` を使い、現実装は比較元と先の完全なコミットIDを受け取る。baseとheadから一意のmerge baseを求め、merge baseからheadまでのPOMを比較する。CIではイベントのbase/headを渡し、GitHubが作るマージ候補コミットとは区別する。浅い履歴、比較不能、未対応のPOM構造変更はERROR。利用プロジェクトでのマージ可否はGitHub側の設定による。[Git merge-base](https://git-scm.com/docs/git-merge-base)・[GitHubイベント](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)

| 手法 | 得られる範囲 | 採用判断 |
| --- | --- | --- |
| 行の差分 | 各種ファイルの変更 | POMの書式差も拾うため、対象パスの列挙までに使う |
| 名前空間を考慮したXML比較 | 直接依存の追加・削除・版変更、同じPOMの単純なプロパティ | 初期実装。座標と変更前後の値を報告 |
| Effective POM | 親、BOM、プロファイルを反映 | 解決環境の固定と複数ビルドの費用が発生 |
| 解決済みグラフ | 推移依存や競合解決後の変化も含む | 解決元・キャッシュ・動的バージョンの統制が必要 |

## 利用プロジェクトの運用

ハーネスが提供するのは診断、レポート、終了コードである。組織・リポジトリでチェックを必須にするか、誰にマージを許すかは利用プロジェクトが決める。Required Status Checks、Rulesets、CODEOWNERSはそのための選択肢で、ハーネス導入の前提やMVPの受け入れ条件には含めない。CIを採用する場合はサンプルworkflowで始められ、複数リポジトリで共有する場合はReusable Workflowが候補になる。[GitHub Rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets)・[Workflowの再利用](https://docs.github.com/en/actions/concepts/workflows-and-actions/reusing-workflow-configurations)


## PRの依存差分ワークフロー

[このリポジトリの実行例](../.github/workflows/verify.yml) の `dependency-diff` ジョブを利用できる。Git履歴全体を取得し、JDK 25を用意してから、利用側では `uses: ./` を `uses: netakiryosuke/spring-api-harness@<公開済みの完全なコミットSHA>` に置き換える。Actionに渡す入力は `base: ${{ github.event.pull_request.base.sha }}` と `head: ${{ github.event.pull_request.head.sha }}`。このActionはLinuxのBashで試験する。読み取り権限だけで動作する。[GitHub Actionsのコンテキスト](https://docs.github.com/en/actions/reference/workflows-and-actions/contexts)

Actionは自身の固定版のWrapperとPOMでハーネスをビルドし、対象プロジェクトのGitオブジェクトからPOMとheadの台帳を読む。対象のMavenビルドは起動しない。結果は対象リポジトリの `target/spring-api-harness/diff.sarif` に保存する。親・BOM・プロファイル等によって直接依存の差を確定できない場合はERRORとなる。依存に関係しないPOMの説明、workflowやWrapperの編集自体はこの規約の対象外。静的検査は通常の `verify` に残せる。

## Consumer workflow example

次は**利用するアプリのリポジトリ**に置くGitHub Actionsの例。アプリのPOMでSQL検査を有効にしてあり、Maven Wrapper 3.10.2をコミットしている場合を想定する。最初のcheckoutはアプリ、2回目は開発版プラグインの取得用で、PR #1で検証したコミットに固定している。この固定版は外部SQLファイルの検査用。Java内のSQLを検査するアプリでは、下記の2回目のcheckoutの `ref` を、`check-java-sql` を含むコミット（初出 `01d59aa470fe7ff86861c8a2b2c60bcdea9d170c`）がGitHubから取得可能になった時点でそのSHAに変更する。アプリ側のPOMでGoalを有効にすれば、最後の `verify` とSQLFluffの準備は共通で使える。正式版がCentralで取得できるようになったら、アプリのPOMをその版に更新し、2回目のcheckoutとインストール手順を外せる。

```yaml
name: Verify application
on: [push, pull_request]
permissions:
  contents: read
jobs:
  verify:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@08eba0b27e820071cde6df949e0beb9ba4906955
        with:
          persist-credentials: false
      - uses: actions/setup-java@c5195efecf7bdfc987ee8bae7a71cb8b11521c00
        with:
          distribution: temurin
          java-version: '25'
      - uses: actions/checkout@08eba0b27e820071cde6df949e0beb9ba4906955
        with:
          repository: netakiryosuke/spring-api-harness
          ref: 2df7bbb0bddbbd055586c4d702294f90517f9e99
          path: .ci/spring-api-harness
          persist-credentials: false
      - name: Install the development plugin
        working-directory: .ci/spring-api-harness
        run: ./mvnw -B -ntp -DskipTests -Dinvoker.skip install
      - name: Verify the application and its SQL files
        run: |
          python3 -m venv "$RUNNER_TEMP/sql"
          "$RUNNER_TEMP/sql/bin/python" -m pip install sqlfluff==4.5.0
          ./mvnw -B -ntp verify "-Dharness.python=$RUNNER_TEMP/sql/bin/python"
```

Javaの検査だけなら最後のstepは `run: ./mvnw -B -ntp verify` でよい。PRの依存差分も検査する場合は、上の「PRの依存差分ワークフロー」にある専用ジョブを追加する。
