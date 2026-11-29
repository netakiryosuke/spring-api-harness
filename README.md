# spring-api-harness

Spring BootのREST APIで採用した規約を、コーディングエージェントと人間が開発中に検証するためのMavenプラグインです。ローカルとCIで同じ検査を実行し、違反箇所、修正指針、終了コードを返します。

A Maven plugin for local and CI checks on Java API projects.

## 試す

JDK 25で、このリポジトリの `./mvnw verify` を実行してください。プラグイン単体の試験に加えて、Java 8向け、Java 17向け、Spring Boot 4.2.0・Java 25の利用側プロジェクトを実際にビルドします。Java 8・17向けクラスの解析もMavenはJDK 25で起動します。Windowsの入口は `mvnw.cmd verify` です。

別のプロジェクトに導入するには、このリポジトリで `./mvnw install` を実行して開発版をローカルに配置し、利用側の `build/plugins` に [POM設定例](docs/architecture.md) を追加します。利用側のMaven Wrapperも3.10.2以上に設定し、`./mvnw verify` を実行します。

| Goal | 調べるもの | 出力先（各モジュールのビルドディレクトリ以下） |
| --- | --- | --- |
| `check` | `layered` 選択時のDomainから他層への依存 | `spring-api-harness/results.sarif` |
| `check-diff` | Gitの2コミット間での直接依存の変更 | `spring-api-harness/diff.sarif` |
| [`check-resources`](docs/resource-checks.md) | 指定したSQLファイル・OpenAPI文書の任意検査 | `spring-api-harness/sql.sarif` または `openapi.sarif` |
| `catalog` | 同梱の規約と修正指針 | `spring-api-harness/catalog.md` |

差分は利用側リポジトリのルートで `./mvnw -N spring-api-harness:check-diff -Dharness.base=<base SHA> -Dharness.head=<head SHA>` を実行します。両方に完全なコミットIDを指定してください。このリポジトリで規約カタログを読むには、`./mvnw install` 後に `./mvnw io.github.netakiryosuke:spring-api-harness-maven-plugin:0.1.0-SNAPSHOT:catalog` を実行し、`target/spring-api-harness/catalog.md` を開いてください。SQLの2規約は [CP01・AL06の設定とSQL例](docs/resource-checks.md#cp01とal06をレビューする) から直接確認できます。

エージェントは違反を確認して修正し、準拠が難しい場合だけ、対象と理由を示してチャットで人間に判断を求めます。Domainの依存方向とSQLの2規約は申請不可、直接依存変更は個別申請可です。OpenAPIは仕様書を検査したいプロジェクトの任意機能で、operationId規約はレビューまで暫定的に申請できます。許可できる違反は、人間の承認をエージェントがGit管理の台帳に記録すれば、同じ条件で再実行したときに `WAIVED` として成功できます。マージ制限は利用側のプロジェクト設定です。[例外承認の登録例](docs/ci-governance.md#承認した一件を再実行でも許可する)

## 設計とレビュー

- [残作業と人間のレビュー待ち](docs/mvp.md#レビュー待ちと引き継ぎ)
- [ローカル開発、CI、例外の扱い](docs/ci-governance.md)
- [要件とアーキテクチャ](docs/architecture.md)
- [規約候補の検証方法と限界](docs/rule-design.md)
- [調査と技術選定](docs/research.md)

依頼の原文は [PROMPT.md](PROMPT.md) にあります。ライセンスは [MIT](LICENSE) です。
