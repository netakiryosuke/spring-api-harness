# Maven Centralに公開する

公開したいコミットに `0.1.0` などのタグを付け、そのタグをGitHubへpushする。GitHub Actionsがタグと同じ版でテストし、署名、バンドル作成、Centralへのアップロード、公開完了の確認まで行う。ZIPの手作業やGitHub Releasesでの追加操作は不要。[公開ワークフロー](../.github/workflows/release.yml)・[Central Publishing Plugin](https://central.sonatype.org/publish/publish-portal-maven/)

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

## 版を公開する

通常版のタグは `MAJOR.MINOR.PATCH`、プレリリースは `0.1.0-alpha.1`、`0.1.0-beta.1`、`0.1.0-rc.1` の形式を使う。先頭の `v` は付けない。例えば `0.1.0` を公開する場合、リリース対象の、CIが通ったコミットで次を実行する。

```sh
git tag -a 0.1.0 -m "Release 0.1.0"
git push origin refs/tags/0.1.0
```

Actionsの **Publish to Maven Central** で進行を確認する。ワークフローはランナー上のPOMの版をタグ名に合わせ、その版で `./mvnw -Prelease-artifacts verify` を実行する。成功すると本体・sources・JavadocのJARとPOMに署名し、Centralの状態が `PUBLISHED` になるまで待つ。開発ブランチのPOMやスクリプトの版をリリースごとに書き換える作業はない。[Actionsの実行一覧](https://github.com/netakiryosuke/spring-api-harness/actions/workflows/release.yml)・[Centralの公開状態](https://central.sonatype.org/publish/publish-portal-maven/#waituntil)

途中で失敗したら、ActionsのログとCentral PortalのDeploymentsを確認する。アップロード前のSecrets設定不備なら、設定を直して同じ実行を再試行できる。アップロード後のタイムアウトなら先にPortalで公開状態を確認する。公開済みの版を修正する場合は、新しいバージョンタグを使う。[Deployments](https://central.sonatype.com/publishing/deployments)・[公開版の不変性](https://central.sonatype.org/publish/requirements/immutability/)

初回公開後は、利用側アプリのPOMに公開版を指定し、空のローカルリポジトリを使って `./mvnw -Dmaven.repo.local=<空のディレクトリ> verify` が成功することを確認する。確認後、英語・日本語READMEの導入例をその版に更新する。
