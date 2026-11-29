# ローカル開発、CI、例外の扱い

## エージェントが開発中に行うこと

1. コードを変更したら、作業ツリーで `./mvnw verify` を実行する。PRを作る前から実行できる。CIを使うプロジェクトでは同じコマンドを使う。
2. FAILなら、エージェントが規約ID、対象、修正指針を読み、実装が原因なら自分で修正して再検証する。ERRORならビルド環境や検査失敗の原因を調べる。検査できなかった結果は準拠扱いにしない。
3. 診断が例外申請可で、外部仕様、互換性、誤検知などにより準拠する修正が適切でない場合に限り、エージェントが人間にチャットで判断を求める。申請は「どの違反を」「なぜ残すか」「ほかに試した案」「リスクと補完テスト」が分かる長さにする。PR上でレビューしてもよい。
4. 人間が判断した対象と理由を残す。ほかの違反は通常どおり検査する。コード・依存変更の内容や規約が変われば、その承認を自動で引き継がない。

たとえば依存AとBの更新が検出され、Aだけに互換性上の理由がある場合、申請にはAの座標、旧版・新版、互換性試験を示す。Aへの同意でBを許可したり、Mavenの検査全体をスキップしたりはできない。

## 承認した一件を再実行でも許可する

Domainの依存方向は例外申請不可。エージェントはその場で設計・実装を直す。ワイルドカードimportと直接依存の変更は個別に申請できる。例外可否は規約定義から規約カタログ、ログ、SARIFに反映される。検査エラーと一意に特定できない違反は承認できない。

1. エージェントがSARIFの該当する違反と理由を人間に示す。診断の `properties.waivable` がfalseなら申請しない。
2. 人間は対象と理由を確認し、許可する一件の記録を作業ツリー外の承認台帳に加える。チャットから台帳への自動連携は未実装のため、現在は人間が登録する。記録は次の形式で、台帳全体はJSON配列とする。プロジェクト名欄にはrunの `properties.approvalProject`、指紋欄にはそのresultの `partialFingerprints["harnessFinding/v1"]` を転記する。
3. エージェントが同じ検査を再実行する。レポートに元の診断と `WAIVED`、承認者、理由を残す。すべての違反が承認済みなら成功し、ほかに未承認の違反があれば失敗する。人間が台帳から該当記録を取り消すと次の検査から再びFAILになる。

```json
[
  {
    "project": "/work/orders",
    "ruleId": "maven.direct-dependency-change",
    "fingerprint": "<レポートに表示された64桁の指紋>",
    "approvedBy": "担当レビュー者",
    "reason": "外部サービスの対応版に揃えるため。互換性試験を確認した。"
  }
]
```

**保存場所と権限。** Unixでは `/etc/spring-api-harness/approvals.json`、Windowsでは `C:\Program Files\spring-api-harness\approvals.json` を読む。台帳は例外を使う環境だけに用意する。人間の管理下に置き、エージェントとMavenには読み取りのみ許可する。台帳と親ディレクトリを実行者が書ける場合や、リンクによる差し替えを検出した場合はERROR。台帳と親ディレクトリはエージェントの実行アカウント以外が所有し、承認担当者だけに更新権を与える。たとえば端末の管理者が台帳用のディレクトリを準備し、担当者が別のOSアカウントから更新できる。Windowsも管理者がACLで保護する。承認者欄は監査用で、登録の権限はOSのアクセス制御で担保する。エージェントにその管理権限を渡さない。更新時は完全なJSONファイルを置き換える。記録の重複や壊れたJSONはERRORになる。

**再利用の範囲。** 台帳の `project` は静的検査では対象モジュール、差分検査ではGit作業ツリーの実パスを示す。プロジェクトごとに専用の作業パスを使い、別のリポジトリに同じパスを再割り当てする際は旧記録を取り消す。指紋には規約ID・意味上の版・相対ファイル名を含める。importでは通常／staticの区別とimport対象、依存変更では座標、版の前後値、scope等の付帯情報を照合する。無関係なコミットや行移動による再申請は不要。同じ違反が消えたあと同一条件で再発しても、記録が有効なら再利用する。台帳を共有しない環境で同じ承認を適用するには、その環境に対応する実パスの記録を人間が配布する。

## Gitの差分を使う場合

静的検査は未コミットのJavaソースも含む。直接依存の検査は `check-diff` を使い、現実装は比較元と先の完全なコミットIDを受け取る。baseとheadから一意のmerge baseを求め、merge baseからheadまでのPOMを比較する。CIではイベントのbase/headを渡し、GitHubが作るマージ候補コミットとは区別する。浅い履歴、比較不能、未対応のPOM構造変更はERROR。利用プロジェクトでのマージ可否はGitHub側の設定による。[Git merge-base](https://git-scm.com/docs/git-merge-base)・[GitHubイベント](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)

| 手法 | 得られる範囲 | 採用判断 |
| --- | --- | --- |
| 行の差分 | 各種ファイルの変更 | 保護対象パスの変更通知。POMの書式差も拾う |
| 名前空間を考慮したXML比較 | 直接依存の追加・削除・版変更、同じPOMの単純なプロパティ | 初期実装。座標と変更前後の値を報告 |
| Effective POM | 親、BOM、プロファイルを反映 | 解決環境の固定と複数ビルドの費用が発生 |
| 解決済みグラフ | 推移依存や競合解決後の変化も含む | 解決元・キャッシュ・動的バージョンの統制が必要 |

## 利用プロジェクトの運用

ハーネスが提供するのは診断、レポート、終了コードである。組織・リポジトリでチェックを必須にするか、誰にマージを許すかは利用プロジェクトが決める。Required Status Checks、Rulesets、CODEOWNERSはそのための選択肢で、ハーネス導入の前提やMVPの受け入れ条件には含めない。CIを採用する場合はサンプルworkflowで始められ、複数リポジトリで共有する場合はReusable Workflowが候補になる。[GitHub Rulesets](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets)・[Workflowの再利用](https://docs.github.com/en/actions/concepts/workflows-and-actions/reusing-workflow-configurations)
