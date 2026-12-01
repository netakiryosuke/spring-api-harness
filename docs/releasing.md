# Maven Centralに公開する

公開したいコミットに `v0.1.0` などのタグを付け、そのタグをGitHubへpushする。GitHub Actionsが先頭の `v` を除いたMaven版でテストし、署名、バンドル作成、Centralへのアップロード、公開完了の確認まで行う。ZIPの手作業やGitHub Releasesでの追加操作は不要。[公開ワークフロー](../.github/workflows/release.yml)・[Central Publishing Plugin](https://central.sonatype.org/publish/publish-portal-maven/)

## 初回の設定

1. Central Portalで `io.github.netakiryosuke` の公開権限を確認し、公開用のUser Tokenを発行する。発行時に表示されるユーザー名とパスワードの両方を控える。[名前空間](https://central.sonatype.com/publishing/namespaces)・[トークンの発行手順](https://central.sonatype.org/publish/generate-portal-token/)
2. 署名用PGP鍵を用意し、公開鍵をCentralが参照できる鍵サーバーに登録する。[PGP鍵の作成と公開鍵の登録](https://central.sonatype.org/publish/requirements/gpg/)
3. このリポジトリの **Settings → Secrets and variables → Actions → Repository secrets → New repository secret** で次の4件を登録する。[リポジトリのActions Secrets設定](https://github.com/netakiryosuke/spring-api-harness/settings/secrets/actions)

| Repository secret | 登録する値 |
| --- | --- |
| `GPG_PRIVATE_KEY` | 署名用秘密鍵をASCII armor形式でエクスポートした全文。先頭・末尾の `PGP PRIVATE KEY BLOCK` 行と改行を含む |
| `GPG_PASSPHRASE` | その秘密鍵のパスフレーズ |
| `CENTRAL_TOKEN_USERNAME` | Central PortalがUser Tokenの発行時に表示するusername |
| `CENTRAL_TOKEN_PASSWORD` | 同じUser Tokenのpassword |

公開ジョブはタグが指すコミットのワークフローとビルド定義を実行する。リリースタグの作成者を限定する場合は、GitHubのタグ用Rulesetで `v*` に「Restrict creations」を適用し、公開担当に作成を許可する。Repository secretsを使う運用では、リポジトリに書き込める人も信頼する前提になる。[タグ作成の制限](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-rulesets/available-rules-for-rulesets#restrict-creations)・[ActionsのSecretsと権限](https://docs.github.com/en/actions/reference/security/secure-use#use-secrets-for-sensitive-information)

## 版を公開する

通常版のタグは `vMAJOR.MINOR.PATCH`、プレリリースは `v0.1.0-alpha.1`、`v0.1.0-beta.1`、`v0.1.0-rc.1` の形式を使う。例えばMaven版 `0.1.0` を公開する場合、CIが通ったリリース対象のコミットで次を実行する。

```sh
git tag -a v0.1.0 -m "Release 0.1.0"
git push origin refs/tags/v0.1.0
```

Actionsの **Publish to Maven Central** で進行を確認する。ワークフローはタグ名全体を検証してからランナー上のPOMに公開版を設定し、その版で `./mvnw -Prelease-artifacts verify` を実行する。成功すると本体・sources・JavadocのJARとPOMに署名し、Centralの状態が `PUBLISHED` になるまで待つ。開発ブランチのPOMやスクリプトの版をリリースごとに書き換える作業はない。[Actionsの実行一覧](https://github.com/netakiryosuke/spring-api-harness/actions/workflows/release.yml)・[Centralの公開状態](https://central.sonatype.org/publish/publish-portal-maven/#waituntil)

途中で失敗したら、ActionsのログとCentral PortalのDeploymentsを確認する。アップロード前のSecrets設定不備なら、設定を直して同じ実行を再試行できる。アップロード後のタイムアウトなら先にPortalで公開状態を確認する。公開済みの版を修正する場合は、新しいバージョンタグを使う。[Deployments](https://central.sonatype.com/publishing/deployments)・[公開版の不変性](https://central.sonatype.org/publish/requirements/immutability/)

初回公開後は、利用側アプリのPOMに公開版を指定し、空のローカルリポジトリを使って `./mvnw -Dmaven.repo.local=<空のディレクトリ> verify` が成功することを確認する。確認後、英語・日本語READMEの導入例をその版に更新する。
