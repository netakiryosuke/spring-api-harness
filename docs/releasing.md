# Maven Centralに初めて公開する

利用側がPOMに固定バージョンを書くだけでプラグインを取得できるよう、公開担当者が正式版を登録する手順。現在の開発版は `io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT`。まず次をリポジトリのルートで実行すると、JDK 25でテストが走り、`target/` に本体・sources・Javadocの3つのJARができる。ここまではローカルで確認できる。[現在のPOM](../pom.xml)

```sh
./mvnw -Prelease-artifacts verify
```

## 1. 名前空間と初回の版を決める

1. 公開担当者がGitHubの `netakiryosuke` アカウントでCentral Portalにサインインし、Namespacesで `io.github.netakiryosuke` が検証済みで、自分に公開権限があることを確認する。GitHubで登録した個人ユーザーには通常、対応する名前空間が自動付与される。表示されない場合はSonatypeの案内に従う。[Central Portal](https://central.sonatype.com/publishing/namespaces)・[名前空間の検証](https://central.sonatype.org/register/namespace/)
2. 正式版番号（例 `0.1.0`）を決め、リリース用変更でPOMのプロジェクトバージョンを更新する。`scripts/check-pr-dependencies.sh` と `scripts/test-resources.py` にも開発版の座標があるため、検証・配布が同じ版を参照するよう揃える。READMEの利用側設定例も合わせ、対象コミットで通常のCIを通す。Centralで公開済みの同じ座標・バージョンには上書きできない。[公開済み成果物の扱い](https://central.sonatype.org/publish/requirements/immutability/)

## 2. 署名鍵とPortalトークンを準備する

- 公開担当者がリリース用のPGP鍵を用意し、**公開鍵**をCentralが参照できる鍵サーバーに送る。秘密鍵は署名を行う環境で管理する。CentralにはPOM、本体JAR、sources JAR、Javadoc JARそれぞれの分離署名（`.asc`）と必要なチェックサムを提出する。[署名と公開鍵の手順](https://central.sonatype.org/publish/requirements/gpg/)・[提出物の要件](https://central.sonatype.org/publish/requirements/)
- Central PortalでUser Tokenを生成する。公開環境のMaven `settings.xml` の `<servers>` に次の設定を追加し、2つの環境変数にはPortalが生成したトークンのユーザー名とパスワードを渡す。実値と秘密鍵はリポジトリに保存しない。[Portalトークンの発行](https://central.sonatype.org/publish/generate-portal-token/)・[Mavenの認証設定](https://central.sonatype.org/publish/publish-portal-maven/#credentials)

```xml
<server>
  <id>central</id>
  <username>${env.CENTRAL_TOKEN_USERNAME}</username>
  <password>${env.CENTRAL_TOKEN_PASSWORD}</password>
</server>
```

## 3. リリース時だけ署名とアップロードを有効にする

現行の `release-artifacts` プロファイルが担当するのはsources・Javadocの添付まで。以下はリリース準備時に `pom.xml` の `profiles` に追加する設定例。GPG PluginがPOMと添付物に署名し、Central Publishing Pluginがチェックサムを含むバンドルを作り、Portalへ送る。`central` は前項のserver IDと一致させる。[Apache Maven GPG Plugin](https://maven.apache.org/plugins/maven-gpg-plugin/usage.html)・[Central Publishing Plugin](https://central.sonatype.org/publish/publish-portal-maven/)

```xml
<profile>
  <id>central-release</id>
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
            <goals><goal>sign</goal></goals>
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
          <autoPublish>false</autoPublish>
        </configuration>
      </plugin>
    </plugins>
  </build>
</profile>
```

## 4. 検証結果を見てから公開する

1. 正式版のPOMと上記プロファイルを含むリリース用チェックアウトで、署名鍵を利用可能にする。`./mvnw -Prelease-artifacts,central-release verify` で試験・JAR生成・署名を確認する。
2. アップロードを行う段階で `./mvnw -Prelease-artifacts,central-release deploy` を実行する。`autoPublish=false` なので、アップロードに成功するとPortalでの公開判断を待つ。[Mavenからのアップロード](https://central.sonatype.org/publish/publish-portal-maven/#publishing)
3. PortalのDeploymentsで `VALIDATED`、座標、正式版番号を確認して **Publish** を選ぶ。検証に失敗した場合は診断を確認し、修正したバンドルを再提出する。[Central Portalの公開操作](https://central.sonatype.org/publish/publish-portal-upload/)
4. 公開・配信後、空のローカルMavenリポジトリを使う別のアプリで、POMに正式版のプラグインを指定して `./mvnw verify` を実行する。Centralから取得され、設定した規約のSARIFが出るところまで確認したら、READMEの事前インストール手順を正式版向けに更新する。

公開前にバンドルの中身も試したい場合は、作業用コピーでCentral Publishing Pluginの `configuration` に `<skipUpload>true</skipUpload>` を追加して同じ `deploy` を実行する。送信を行わず `target/central-publishing/central-bundle.zip` を生成する。この方法で試験鍵を使い、POMと3つのJARそれぞれの署名とチェックサムをローカルで確認した。Portalに送るときは通常のリリース設定を使う。[skipUploadの仕様](https://central.sonatype.org/publish/publish-portal-maven/#skipupload)
