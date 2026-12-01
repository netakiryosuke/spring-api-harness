# Maven Centralに初めて公開する

VS Code拡張を手動で公開したことがあれば、`vsce package` で作った `.vsix` をMarketplaceに渡す流れと似ている。このプラグインではMavenで `central-bundle.zip` を作り、ブラウザからCentral Portalに渡す。ZIPにはプラグイン本体・ソース・Javadoc・POMと、それぞれの署名・チェックサムが入る。公開後、利用者はアプリのPOMにプラグインの座標と版を指定すると、Mavenが取得する。[VS Code拡張の公開](https://code.visualstudio.com/api/working-with-extensions/publishing-extension)・[Centralの手動アップロード](https://central.sonatype.org/publish/publish-portal-upload/)

## 最初に一度だけ行うこと

1. **公開者の名前空間を確認する。** GitHubアカウント `netakiryosuke` でCentral Portalにサインインし、Namespacesを開く。`io.github.netakiryosuke` が検証済みであれば、このプロジェクトの `groupId` をそのまま使える。MarketplaceのPublisher名にあたる部分で、個人のGitHubアカウントには通常、自動で割り当てられる。表示されなければSonatypeの案内に従う。[Namespacesを開く](https://central.sonatype.com/publishing/namespaces)・[名前空間の検証](https://central.sonatype.org/register/namespace/)
2. **成果物を署名するPGP鍵を用意する。** 公開担当者が署名できる鍵を選び、その公開鍵をCentralが参照できる鍵サーバーに登録する。手元に鍵がない場合はSonatypeがGnuPGでの作成から公開鍵の登録までを案内している。この鍵で署名すれば、ダウンロードした人も配布物の署名を検証できる。[PGP鍵の作成と公開鍵の登録](https://central.sonatype.org/publish/requirements/gpg/)

## 1つの版を手動で公開する

1. **初版の番号を決める。** 開発中の座標は `io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT`。初版を例えば `0.1.0` とするなら、リリース用の変更でPOM、`scripts/check-pr-dependencies.sh`、`scripts/test-resources.py`、`verify.yml` のハーネス自己検査の対象バージョンを揃え、CIを通す。公開した同一バージョンの内容は固定される。[Centralのバージョンの扱い](https://central.sonatype.org/publish/requirements/immutability/)
2. **署名付きZIPを作る。** このリポジトリの `release-artifacts` は本体・sources・JavadocのJAR生成までを担当する。初版の準備で、下記の `central-release` プロファイルをPOMに追加する。正式版のチェックアウトでJDK 25と公開用署名鍵を使い、次を実行する。この設定の既定値は `skipUpload=true` なので、テスト、署名、ZIP生成までをローカルで行う。ブラウザからアップロードする場合、MavenにPortalトークンを設定する手順は不要。[現在のPOM](../pom.xml)・[ZIP生成の公式設定](https://central.sonatype.org/publish/publish-portal-maven/#skipupload)

   ```sh
   ./mvnw -Prelease-artifacts,central-release deploy
   ```

3. **ブラウザでアップロードする。** Central Portalの **Publish Component** を開き、Deployment Nameにこの版が分かる名前を入力する。**Upload File** で `target/central-publishing/central-bundle.zip` を選び、**Publish Component** を押すと検証が始まる。[Portalの画面付き手順](https://central.sonatype.org/publish/publish-portal-upload/)
4. **検証後に公開する。** Deploymentsで `VALIDATED` と座標・バージョンを確認し、**Publish** を押す。配信後、空のローカルMavenリポジトリを使う別のアプリで正式版を指定し、`./mvnw verify` がプラグインを取得し、設定した規約のSARIFを出すことを確認する。READMEの導入例も正式版に合わせる。[Deploymentsを開く](https://central.sonatype.com/publishing/deployments)

## CI/CDで公開する場合

このリポジトリではGitHub ActionsがPRと `main` へのpushでハーネスをビルドして試験する。Centralへのリリース用ワークフローは未実装。上の手動公開は通常のCIと独立して行える。[現在のCI](../.github/workflows/verify.yml)

CDを追加する場合は、例えばリリースタグを契機にテストを通し、リリース用ジョブで署名してPortalへアップロードできる。その場合はPortalで発行したUser Tokenのユーザー名・パスワードと署名用の秘密鍵・パスフレーズを、公開ジョブだけが使えるGitHub EnvironmentのSecretsに設定する。MavenのトークンはPortalにアップロードするための認証情報で、PGP鍵は成果物の署名に使う。[Portalトークンを発行する](https://central.sonatype.org/publish/generate-portal-token/)・[GitHub ActionsからのMavenパッケージ公開](https://docs.github.com/en/actions/tutorials/publish-packages/publish-java-packages-with-maven)

公開ジョブでは次のコマンドで自動アップロードを有効にする。下記の設定例は `autoPublish=false` なので最終の **Publish** は人が押す。検証成功後の公開まで自動化する選択肢が `autoPublish=true`。[Central Publishing Pluginの公開設定](https://central.sonatype.org/publish/publish-portal-maven/#autopublish)

```sh
./mvnw -B -Prelease-artifacts,central-release -Dcentral.skipUpload=false deploy
```

## リリース用のMaven設定例

初回リリースに向けて、次をプロジェクトの `pom.xml` の `profiles` に追加する。GPG PluginがPOMと3つのJARを署名し、Central Publishing Pluginが必要なチェックサムも含めてバンドルを生成する。[Maven GPG Plugin](https://maven.apache.org/plugins/maven-gpg-plugin/usage.html)・[Centralの成果物要件](https://central.sonatype.org/publish/requirements/)

```xml
<profile>
  <id>central-release</id>
  <properties>
    <central.skipUpload>true</central.skipUpload>
  </properties>
  <build>
    <plugins>
      <plugin>
        <groupId>org.apache.maven.plugins</groupId>
        <artifactId>maven-gpg-plugin</artifactId>
        <version>3.2.8</version>
        <executions>
          <execution>
            <id>sign-release</id>
            <phase>verify</phase>
            <goals>
              <goal>sign</goal>
            </goals>
          </execution>
        </executions>
      </plugin>
      <plugin>
        <groupId>org.sonatype.central</groupId>
        <artifactId>central-publishing-maven-plugin</artifactId>
        <version>0.12.0</version>
        <extensions>true</extensions>
        <configuration>
          <publishingServerId>central</publishingServerId>
          <skipUpload>${central.skipUpload}</skipUpload>
          <autoPublish>false</autoPublish>
        </configuration>
      </plugin>
    </plugins>
  </build>
</profile>
```

Mavenからアップロードする場合だけ、公開環境の `settings.xml` の `servers` に次を追加し、環境変数にPortalトークンの値を渡す。server IDは上の `publishingServerId` と揃える。[Mavenの認証設定](https://central.sonatype.org/publish/publish-portal-maven/#credentials)

```xml
<server>
  <id>central</id>
  <username>${env.CENTRAL_TOKEN_USERNAME}</username>
  <password>${env.CENTRAL_TOKEN_PASSWORD}</password>
</server>
```
