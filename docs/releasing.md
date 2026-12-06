# Maven Centralに公開する

公開したいコミットに `v0.1.0` などのタグを付けてpushし、GitHub Actionsで `Release` 環境へのデプロイを承認する。承認後、Actionsが先頭の `v` を除いたMaven版でテストし、署名、バンドル作成、Centralへのアップロード、公開完了の確認まで行う。[公開ワークフロー](../.github/workflows/release.yml)・[Central Publishing Plugin](https://central.sonatype.org/publish/publish-portal-maven/)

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

通常版のタグは `vMAJOR.MINOR.PATCH`、プレリリースは `v0.1.0-alpha.1`、`v0.1.0-beta.1`、`v0.1.0-rc.1` の形式を使う。例えばMaven版 `0.1.0` を公開する場合、CIが通ったリリース対象のコミットで次を実行する。

```sh
git tag -a v0.1.0 -m "Release 0.1.0"
git push origin refs/tags/v0.1.0
```

Actionsの **Publish to Maven Central** で承認待ちの実行を開く。タグと対象コミットのSHAがレビュー済みのリリース対象と一致することを確認し、**Review deployments → Release → Approve and deploy** を選ぶ。公開ジョブはそのコミットのワークフローとMavenビルドを実行する。[Actionsの実行一覧](https://github.com/netakiryosuke/spring-api-harness/actions/workflows/release.yml)・[デプロイの承認方法](https://docs.github.com/en/actions/how-tos/deploy/configure-and-manage-deployments/review-deployments)

Linux x86-64、Windows x86-64、macOS ARM64の各ランナーで、利用側ビルドが提供元からSQLランタイムを取得して使用することを検証する。Centralへの公開対象は本体・sources・JavadocのJARとPOM、および署名・チェックサム。Python、ネイティブライブラリ、wheelを含む実行環境は利用側がAstralとPyPIから取得する。公開ジョブは事前バンドルの構成と本体JARのライセンスを検証し、JAR内の実行ファイルやアーカイブは拡張子やELF・Mach-O・PEヘッダーから検出する。[SQLランタイムの自動取得](resource-checks.md#sqlランタイムの自動取得)・[Maven Centralの公開者規約](https://central.sonatype.org/publish/producer-terms/)

`PUBLISHED` の後、独立した `published-sql` ジョブが空のMavenキャッシュから公開版を取得し、3 OSでSQLの準拠・違反・解析エラーを検証する。公開後の配信待ち等でこの検証だけが失敗した場合は、該当する消費側ジョブだけを再実行できる。[Centralの公開状態](https://central.sonatype.org/publish/publish-portal-maven/#waituntil)

公開前にローカルで確かめるには、リリース版を設定した作業コピーで次を実行する。最後の引数はそのPOMの版に合わせる。Centralプラグインの `skipUpload` によりバンドルは `target/central-publishing/central-bundle.zip` に生成される。

```sh
./mvnw -Prelease-artifacts verify \
  org.sonatype.central:central-publishing-maven-plugin:0.12.0:publish -DskipUpload=true
python3 scripts/sql-runtime/check-release-bundle.py 0.2.1
```

途中で失敗したら、ActionsのログとCentral PortalのDeploymentsを確認する。アップロード前のSecrets設定不備なら、設定を直して同じ実行を再試行できる。アップロード後のタイムアウトなら先にPortalで公開状態を確認する。公開済みの版を修正する場合は、新しいバージョンタグを使う。[Deployments](https://central.sonatype.com/publishing/deployments)・[公開版の不変性](https://central.sonatype.org/publish/requirements/immutability/)

初回公開後は、利用側アプリのPOMに公開版を指定し、空のローカルリポジトリを使って `./mvnw -Dmaven.repo.local=<空のディレクトリ> verify` が成功することを確認する。確認後、英語・日本語READMEの導入例をその版に更新する。

## SQL同梱版の公開前確認

以下は同梱案を検証した時点の記録。公開候補には提供元からの直接取得を採用した。

GitHubの `Release` 環境で必須承認者として登録されているのは `@netakiryosuke`。公開担当者は、同梱物の調査結果と対応環境を確認したうえでタグ版のデプロイを承認する。開発側でZIPの内容、条件の充足、対応環境での実行結果を確認する。Centralの公開者規約では、適用される著作権表示とライセンス条件を配布物に含める責任を公開者が負う。[GitHubの環境設定](https://github.com/netakiryosuke/spring-api-harness/settings/environments)・[Maven Centralの公開者規約](https://central.sonatype.org/publish/producer-terms/#4-submissions-to-the-central-repository)

PR #5の `ca10075` でCIが生成した3種類のZIPを確認した。SQLFluff本体とPythonパッケージのライセンス文書は `.dist-info` に収録されていた。CPythonのライセンス・著作権表示とOpenSSLなどネイティブライブラリの文書は見つからなかった。Linux版はGNU Readline、Windows版はVisual C++ランタイムとUniversal CRTを含んでいた。この実行のZIPは3件とも削除し、GitHub APIで残り0件を確認した。[CI実行記録](https://github.com/netakiryosuke/spring-api-harness/actions/runs/47556979368)

同梱案では、ビルド時に使用したCPythonのライセンス、本体のMITライセンス、`tqdm` の該当版のソース取得先をZIPの `licenses/` に収録する。Linuxでは非対話のSQL検査に不要な `readline`、`curses`、`termios` を同梱対象から外した。OpenSSLなどの同梱ライブラリには配布元と版に応じたライセンス文書を収録し、WindowsのDLLは配布元と再配布条件を確認する。Windows CPythonのCRTに関する追加条件も確認対象とする。[CPythonのライセンス](https://docs.python.org/3.12/license.html)・[PyInstallerの例外](https://pyinstaller.org/en/stable/license.html)・[OpenSSLのライセンス](https://www.openssl-library.org/source/license/)・[GNU Readlineのライセンス](https://tiswww.case.edu/php/chet/readline/rltop.html#Introduction)・[CPython 3.12.10のWindows CRT追加条件](https://github.com/python/cpython/blob/v3.12.10/PC/crtlicense.txt)・[Microsoftの再配布条件](https://learn.microsoft.com/en-us/cpp/windows/redistributing-visual-cpp-files)・[MPL 2.0第3節](https://www.mozilla.org/en-US/MPL/2.0/#distribution-of-a-covered-software)

PR #5のWindows版を公式CPython 3.12.10のx64埋め込み版とSHA-256で比較した。CPython・VC Runtime・OpenSSL・libffiのDLL計6件は一致した。一方、`ucrtbase.dll` と `api-ms-win-*.dll` の計39件は公式ZIPに含まれていなかった。公式CPythonに含まれるDLLにもWindowsビルド用の追加条件があるため、公式ファイルと一致することだけではCentralの一般配布に必要な条件を充足したとは判断できない。OpenSSLは当時のLinux ZIPで3.5.5、Windows・macOS ZIPで3.0.16だった。[CPython 3.12.10の配布物](https://www.python.org/downloads/release/python-31210/)・[Windows CRT追加条件](https://github.com/python/cpython/blob/v3.12.10/PC/crtlicense.txt)・[Universal CRTの配布](https://learn.microsoft.com/en-us/cpp/windows/universal-crt-deployment)

39件を展開対象から外したローカル試験では、Windowsビルド26200上で準拠SQLが通り、違反例でCP01・AL06を検出した。この試験では公式CPythonに含まれる6件は残した。公開用の最終ZIPの内容と、残したWindows CRTの再配布条件は未確認。

Linux x86-64版は、Ubuntu 26.04のランナーで生成された。ZIPを展開し `readelf --version-info` で必要シンボルを読むと、`libpython3.12.so.1.0` は `GLIBC_2.38`、`libtinfo.so.6` と `termios` 拡張は `GLIBC_2.42` を要求した。同じZIPをUbuntu 22.04（glibc 2.35）、24.04（2.39）、26.04（2.43）のコンテナで起動すると、22.04では `GLIBC_2.38 not found` で失敗し、24.04と26.04では基本のSQL検査が成功した。ライブラリは遅延ロードされる場合があるため、基本検査の成功だけでそのOSの全入力をサポートするとは判断しない。サポートする最も古い環境でビルドし、同じZIPの必須シンボルとSQL検査をその環境で確かめる案を検討する。[PyInstallerのLinux互換性](https://pyinstaller.org/en/stable/usage.html#making-gnu-linux-apps-forward-compatible)

ローカル試作ではDebian 11ベースの `python:3.12-slim-bullseye` でビルドし、非対話のSQL検査に使わない `readline`、`curses`、`termios` をPyInstallerの対象から外した。ZIP内のELFが要求するglibcシンボルの最大は `GLIBC_2.30` になり、Ubuntu 22.04のコンテナで準拠SQLを通し、違反SQLのCP01・AL06を検出できた。これはビルド方式の試作段階で、今後の対応OSやCIのベースイメージは実行結果を見て決める。

WindowsはServer 2025 x64、macOSは26.7.2 ARM64で利用側ビルドが成功した。サポート対象の下限は未確定。

同梱版の確認を再開する際は、まず実際に配るファイルの提供元、バージョン、再配布条件を確認し、必要なライセンス・著作権表示・対応ソースの案内をZIPに収録する。その後に、配布候補のZIPをCIで検証し、検証済みのZIPを公開ジョブに渡す。確認が済むまで、公開版 `0.2.0` のSQL検査には利用側で用意したSQLFluff 4.5.0を使用できる。[公開済みプラグインでの手順](resource-checks.md#javaに直接書いたsqlを検査する)
