# 開発状況

公開版は `0.2.1`。CIと独立したSpring Bootプロジェクトで、Pythonの事前設定なしにSQLファイルとJava内SQLを検査できることを確認した。 [配布物](https://repo.maven.apache.org/maven2/io/github/netakiryosuke/spring-api-harness-maven-plugin/0.2.1/)・[公開後の3 OSのCI](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47635317859)

## レビュー待ちと引き継ぎ

- **保守性**。既存規約をセット別に配置した。一時コピーでレイヤー規約を1件追加し、セット定義からカタログと実行に反映されることを確認した。次はこの構成をレビューし、原案から最初に追加する規約を選ぶ。 [パッケージ構成と追加手順](rule-design.md)
- **利用側の設定**。規約の選択や無効化の範囲、SQLファイルとJava内SQLの設定の揃え方は今後の検討項目。 [現在のMaven設定](architecture.md#mavenとの接続)
- **規約の内容**。次に追加する規約、対象の識別方法、個別の例外を認めるかは、利用者が持つ原案をもとに整理する。個別の例外申請で利用者の判断を待っているものは0件。

初期依存7件の承認は台帳にある。人間が承認した一件だけをWAIVEDとし、マージ制限は利用側リポジトリで設定する。 [承認台帳](../.harness/exceptions.json)・[CIと例外申請の手順](ci-governance.md)
