# レビュー観点からの規約候補

コードレビューの観点を、開発版の実装済み規約と照合した。「レビュー上の根拠」には、過去の指摘で重視された点と理由を匿名化して記載する。未実装の候補には、機械的に検出できる範囲と決めておくべき方針を示す。 [実装済みの規約表](rules.md)・[判定器の追加方法](rule-design.md)

## 開発版に取り込んだレビュー観点

「検出例」と「準拠例」は各規約のリンク先に記載する。適用条件や判定を保留するケースは[検査範囲](architecture.md#開発版で広げた検査範囲)を参照する。

| レビュー観点 | レビュー上の根拠 | 開発版の規約 | 参考資料 |
| --- | --- | --- | --- |
| **DBの更新件数を直接捨てる** | 更新や削除が成功したかを件数で確認する。件数を捨てると、対象が存在しない場合も更新成功として扱い得る。 | [`spring.jdbc-update-count`](rules.md#springjdbc-update-count) | [JDBC更新API](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/jdbc/core/simple/JdbcClient.StatementSpec.html#update()) |
| **検証につながらない `assertThat`** | テストでは処理が呼ばれた事実に加え、結果の値や副作用など、利用側にとって重要な期待結果を確かめる。 | [`testing.no-discarded-assert-that`](rules.md#testingno-discarded-assert-that) | [AssertJのガイド](https://assertj.github.io/doc/) |
| **必須 `@PathVariable` とパスの不一致** | APIの契約をURIと引数の宣言から読み取れるようにする。URIの識別子と検索条件を区別し、ハンドラーがどの値を受け取るかを明確にする。 | [`spring.required-path-variable`](rules.md#springrequired-path-variable) | [Spring MVCのMapping仕様](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-requestmapping.html) |
| **`Environment.getRequiredProperty` による直接参照** | 外部設定を型付きの設定オブジェクトで受け取ると、設定キーと利用箇所の対応を追いやすく、型の変換や既定値も確認しやすい。 | [`spring.structured-properties`](rules.md#springstructured-properties) | [SpringのPropertyResolver](https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/core/env/PropertyResolver.html) |

## プロジェクトの方針を決めてから検討する候補

| 候補 | レビュー上の根拠 | 決定論的にできる範囲 | 先に決めること |
| --- | --- | --- | --- |
| **DBの期待更新件数を確認する** | 更新されたことに加え、期待どおりの件数かを確認する。一件を更新する操作で0件や複数件を成功扱いすると、対象の不存在や条件の誤りが隠れる。 | 一件更新を約束する操作で、0件・1件・複数件を返した場合の結果をテストする | 対象の契約を明示する。条件付き更新、一括処理、何度呼んでも同じ状態になる操作では期待件数が異なる |
| **HTTPボディの型を明示する** | 引数と戻り値で、許容する入力や起こり得る応答を表す。汎用型に寄せると、呼び出し側が契約を宣言から読み取りにくい。 | Controllerの `@RequestBody Object`、応答の生の `ResponseEntity` など、境界で型情報を失う宣言を識別する | 動的JSON、複数種の応答、BFFの扱いを決める。既存のDTO方針と併用する。 [RESTの入出力規約](rules.md#springrest-domain-contract) |
| **Repositoryの対象型を一貫させる** | 一つのRepositoryがどのEntityや集約を復元・保存するのかを、名前と型にそろえて示す。関係の薄い型が混ざると永続化の責務が曖昧になる。 | 明示された対象Entityを含む保存・取得の契約を照合できる。`Repository<T, ID>` や `@RepositoryDefinition` から解決した型を使える | Spring Dataのプロジェクション、集計、別の読み取り用Repositoryをどう扱うか決める。派生名を検索条件と照合する検査は既存の規約を使う。 [Repositoryの規約](rules.md#dddrepository-signature) |
| **握りつぶした例外を検出する** | 想定した失敗を処理し、呼び出し側に失敗の意味が伝わるようにする。失敗時の処理を省くと、正常終了や別の業務結果として扱われ得る。 | 文がない `catch` や、その場で例外を使わずに終了する特定の形を検出する。例外をラップして再送出する場合は原因保持の規約で検査する | 明示的に無視してよい失敗や、復旧処理で完了する場合を決める。正常系と異常系をテストして例外をHTTPへ変換する契約も確認する。 [原因保持の規約](rules.md#javaexception-cause) |
| **型付き設定の制約を実行する** | 型付き設定によってキーとフィールドの対応を明示し、利用者が設定した値の妥当性を確認できるようにする。型や制約を宣言していても、検証が実行される条件は確認が要る。 | Bean Validation制約がある `@ConfigurationProperties` で、型や登録メソッドの `@Validated` の有無を確認できる。欠けた場合の起動失敗を利用側テストで確かめる | Beanの登録方式、共通Validator、外部設定の供給経路を決める。設定キーの完全な一致を検査するならメタデータ、別名、追加の設定ソースも扱う。 [Spring Bootの設定検証](https://docs.spring.io/spring-boot/reference/features/external-config.html#features.external-config.typesafe-configuration-properties.validation) |
| **ローカル専用設定の成果物への混入を検出する** | 開発環境の接続情報や設定は、ローカルの起動時に渡す。配布物に含まれると、利用側の実行環境からもその設定を読み取れる。 | リリース用JARの内容を調べ、利用側が明示したローカル専用リソースのパターンと照合する | 開発専用とするファイルやプロファイルをリポジトリで指定する。ファイル名だけで秘密値の有無を推測する検査は避ける。 [公開成果物の検証](releasing.md#版を公開する) |
| **生の転送ヘッダーへの依存を点検する** | 転送ヘッダーなどの外部入力を信頼境界で検証する。認証やURLの決定に使う値は、信頼できる経路から供給されたかを確認する。 | 認証やURL決定を担うと明示されたコードで、転送ヘッダーを直接読む呼び出しを型と名前で拾う。実際の信頼境界はプロキシ込みのテストで確認する | 使用するプロキシと信頼済みヘッダーの処理経路は配置ごとに決める。監査目的の参照は用途を明示する |
| **秘密情報の混入を検出する** | 認証情報をログやレビュー、配布物に残すと、閲覧や配布の範囲まで秘密が広がる。検出結果自体にも値が出ないようにする。 | Git差分や配布物を、固定した設定の秘密検出器で検査する。既存のGitleaksなどを利用する案 | 走査範囲、誤検知の扱い、出力の秘匿方法を先に決める。実行時に値がログへ流れる経路はテストとレビューで確認する。 [既存ツールの調査](research.md) |

## 実装済みの規約と重なる観点

| レビュー観点 | 現行の規約 |
| --- | --- |
| Domainの独立、技術依存、RepositoryやPortの配置 | `layered.domain-dependency`、`layered.domain-technology`、`ddd.independent-contract`、`ddd.infrastructure-access`、`ddd.port-and-repository-placement` |
| 型付きSpring設定と依存の明示 | `spring.structured-properties`、`spring.constructor-injection`、`spring.typed-qualifier` |
| 失敗の境界、入力制約、トランザクション | `spring.problem-detail`、`spring.rest-input`、`spring.request-body-constraints`、`spring.transaction-boundary`、`java.exception-cause` |
| テスト構造と依存の見通し | `testing.given-when-then`、`testing.no-inject-mocks`、`testing.use-mockmvc-tester` |
| PRでの変更範囲と理由の確認 | `maven.direct-dependency-change`、`maven.quality-gate-change`、`maven.check-scope-change` が所定の差分を確認する。変更の目的や説明はレビューで確認する |

JSONアノテーションへのDomainからの直接依存は、現行規約の検出範囲に含まれない。JSONの表現をどの層で決めるかを別途方針化する場合は、RESTでDomain型を使う既存規約と合わせて検討する。 [Domainの技術依存規約](rules.md#layereddomain-technology)・[RESTの入出力規約](rules.md#springrest-domain-contract)

## テストやレビューで判断する観点

- ユースケース名や型名が業務の意図を表すか、DTOや変換層がどんな責務を分離するかは、契約と利用箇所をレビューする。
- HTTPステータスの適切さ、テストが重要な値や失敗条件を網羅するか、Mockの呼び出し確認だけで十分かは、振る舞いのテストとそのレビューで確かめる。
- N+1、インデックス、キャッシュ、ページングは、データ量やクエリ実行数を明示したテストで検証する。検出した構文や注釈から確認に必要なコードを絞れる。
- PRの粒度、説明の十分さ、提案をマージ前の必須条件にするかは、影響範囲と残存リスクをレビューする。
