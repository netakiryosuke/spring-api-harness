# Maven Centralに公開する

公開したいコミットにバージョンタグを付けてpushし、GitHub Actionsで `Release` 環境へのデプロイを承認する。承認後、Actionsが先頭の `v` を除いたMaven版でテストし、署名、バンドル作成、Centralへのアップロード、公開完了の確認まで行う。[公開ワークフロー](../.github/workflows/release.yml)・[Central Publishing Plugin](https://central.sonatype.org/publish/publish-portal-maven/)

開発用のルートPOMは `0.1.0-SNAPSHOT` を使う。公開時にワークフローがチェックアウト先で `versions:set` を実行し、たとえばタグ `v0.4.0` から配布物のバージョンを `0.4.0` に設定する。

## 初回の設定

1. Central Portalで `io.github.netakiryosuke` の公開権限を確認し、公開用のUser Tokenを発行する。発行時に表示されるユーザー名とパスワードの両方を控える。[名前空間](https://central.sonatype.com/publishing/namespaces)・[トークンの発行手順](https://central.sonatype.org/publish/generate-portal-token/)
2. 署名用PGP鍵を用意し、公開鍵をCentralが参照できる鍵サーバーに登録する。[PGP鍵の作成と公開鍵の登録](https://central.sonatype.org/publish/requirements/gpg/)
3. 初回タグの前に **Settings → Environments** で `Release` を作る。**Required reviewers** は `@netakiryosuke` 一人を指定する。本人がpushしたタグも自分で承認するため **Prevent self-review** はオフ、管理者にも同じ承認を求めるため **Allow administrators to bypass configured protection rules** はオフにして保存する。ワークフローから環境名を参照するだけで自動作成された環境には、承認ルールが付かない。[リポジトリの環境設定](https://github.com/netakiryosuke/spring-api-harness/settings/environments)・[GitHubの環境保護ルール](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments)
4. `Release` の **Deployment branches and tags** で **Selected branches and tags** を選び、種類 **Tag**、パターン `v*` のルールだけを追加する。
5. `Release` の **Environment secrets** に次の4件を登録する。以前 **Repository secrets** に登録した場合は、手元の値を環境に再登録してからリポジトリ側の同名4件を削除する。リポジトリ側にも残すと、環境の承認を経ないジョブからも公開用の認証情報を利用できる。[Repository secretsの設定](https://github.com/netakiryosuke/spring-api-harness/settings/secrets/actions)・[GitHubのEnvironment secrets](https://docs.github.com/en/actions/reference/workflows-and-actions/deployments-and-environments#environment-secrets)

| Release環境のSecret | 登録する値 |
| --- | --- |
| `GPG_PRIVATE_KEY` | 署名用秘密鍵をASCII armor形式でエクスポートした全文。先頭・末尾の `PGP PRIVATE KEY BLOCK` 行と改行を含む |
| `GPG_PASSPHRASE` | その秘密鍵のパスフレーズ |
| `CENTRAL_TOKEN_USERNAME` | Central PortalがUser Tokenの発行時に表示するusername |
| `CENTRAL_TOKEN_PASSWORD` | 同じUser Tokenのpassword |

環境の承認は公開ジョブの実行を制御する。リリースタグを作れる人も限定したい場合は、別途 **Settings → Rules → Rulesets** で `v*` に対するタグ用Rulesetを有効にし、**Restrict creations** と公開担当のバイパス権限を設定する。[タグ作成の制限](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets#restrict-creations)

## 版を公開する

タグを付ける前に、英語版と日本語版のリリースノートの先頭に対象版の項目を追加する。規約やGoalの変更、既定値や適用範囲の変更、アップグレード時の操作を記載する。Central公開と公開版の検証を確認したら、対象版の記述をGitHub Releaseの本文に反映する。PR一覧と比較リンクにはGitHubの自動生成を利用できる。 [英語版](../CHANGELOG.md)・[日本語版](../CHANGELOG.ja.md)・[GitHubの自動生成リリースノート](https://docs.github.com/en/repositories/releasing-projects-on-github/automatically-generated-release-notes)

通常版のタグは `vMAJOR.MINOR.PATCH`、プレリリースは `-alpha.N`、`-beta.N`、`-rc.N` を末尾に付ける。CIが通ったリリース対象のコミットで、公開する版を指定して実行する。

```sh
version=0.4.0
git tag -a "v$version" -m "Release $version"
git push origin "refs/tags/v$version"
```

Actionsの **Publish to Maven Central** で承認待ちの実行を開く。タグと対象コミットのSHAがレビュー済みのリリース対象と一致することを確認し、**Review deployments → Release → Approve and deploy** を選ぶ。公開ジョブはそのコミットのワークフローとMavenビルドを実行する。[Actionsの実行一覧](https://github.com/netakiryosuke/spring-api-harness/actions/workflows/release.yml)・[デプロイの承認方法](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/review-deployments)

Linux x86-64、Windows x86-64、macOS ARM64の各ランナーで、利用側ビルドが提供元からSQLランタイムを取得して使用することを検証する。Centralへの公開対象は本体・sources・JavadocのJARとPOM、および署名・チェックサム。Python、ネイティブライブラリ、wheelを含む実行環境は利用側がAstralとPyPIから取得する。公開ジョブは事前バンドルの構成と本体JARのライセンスを検証し、JAR内の実行ファイルやアーカイブは拡張子やELF・Mach-O・PEヘッダーから検出する。[SQLランタイムの自動取得](resource-checks.md#sqlランタイムの自動取得)・[Maven Centralの公開者規約](https://central.sonatype.org/publish/producer-terms/)

`PUBLISHED` の後、独立した `published-sql` ジョブが空のMavenキャッシュから公開版を取得し、3 OSでSQLの準拠・違反・解析エラーを検証する。公開後の配信待ち等でこの検証だけが失敗した場合は、該当する消費側ジョブだけを再実行できる。[Centralの公開状態](https://central.sonatype.org/publish/publish-portal-maven/#waituntil)

公開前にローカルで確かめるには、リリース版を設定した作業コピーで次を実行する。最後の引数はそのPOMの版に合わせる。Centralプラグインの `skipUpload` によりバンドルは `target/central-publishing/central-bundle.zip` に生成される。

```sh
./mvnw -Prelease-artifacts verify \
  org.sonatype.central:central-publishing-maven-plugin:0.12.0:publish -DskipUpload=true
python3 scripts/sql-runtime/check-release-bundle.py 0.4.0
```

途中で失敗したら、ActionsのログとCentral PortalのDeploymentsを確認する。アップロード前のSecrets設定不備なら、設定を直して同じ実行を再試行できる。アップロード後のタイムアウトなら先にPortalで公開状態を確認する。公開済みの版を修正する場合は、新しいバージョンタグを使う。[Deployments](https://central.sonatype.com/publishing/deployments)・[公開版の不変性](https://central.sonatype.org/publish/requirements/immutability/)

公開後は、利用側アプリのPOMに公開版を指定し、空のローカルリポジトリを使って `./mvnw -Dmaven.repo.local=<空のディレクトリ> verify` が成功することを確認する。英語・日本語READMEの導入例も公開した版にそろえる。

過去のSQL同梱案とライセンス確認は、[技術調査の記録](research.md#sql同梱版の調査記録)を参照する。
