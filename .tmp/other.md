# spring-api-harness 規約候補一覧

## 基本方針

- 一般的なバッドプラクティスの排除だけでなく、プロジェクト内で実装方式を統一することを重視する。
- AIエージェントによる不要な抽象化、過剰設計、設計方針の逸脱を防止する。
- 正解が複数存在する実装について、採用する方式を明確にする。
- 既存の静的解析ツールで実現可能な規約は、標準ルールを優先して利用する。
- コンパイラや一般的なLinterで十分に検出可能な事項について、独自の検証ロジックを実装しない。
- 規約を満たすために、かえって冗長なコードや不自然な設計が生成されることを避ける。
- アーキテクチャ固有の規約と、一般的なJava・Springの規約を区別する。
- 機械的な検証が困難な事項については、無理に静的解析を実装せず、AIまたは人間によるレビューに委ねる。

## アーキテクチャ

- 採用したアーキテクチャに応じて、パッケージ構成およびレイヤー間の依存方向を統一する。
- レイヤードアーキテクチャでは、presentation、application、domain、infrastructureの4層構成を基本とする。
- パッケージ間の循環依存を禁止する。
- レイヤー間の逆方向の依存を禁止する。
- ControllerからRepositoryへの直接アクセスを禁止する。
- ControllerからDomainServiceへの直接アクセスを禁止する。
- Domain層からWeb、SQL、外部通信などの技術要素への依存を禁止する。
- Domain層におけるBean Validationの利用は許容する。
- 他モジュールの内部パッケージへのアクセスを禁止する。
- レイヤー外への無秩序なクラス配置を禁止する。
- commonなどの責務が不明確なパッケージの作成を禁止する。
- configパッケージから各レイヤーへの依存を許容する。
- 各レイヤーからconfigパッケージへの直接依存は原則禁止する。
- Presentation層におけるDomain型の参照は許容するが、直接的なインスタンス生成は原則禁止する。
- Infrastructure層からApplication層への依存は原則禁止する。
- ただし、外部システムとの連携に必要なApplicationPortへの依存は許容する。

## Domain・DDD

- Entity、Aggregate、Value Object、DomainService、Repositoryインターフェースの配置を統一する。
- Entityは原則として通常のclassで実装する。ただし、イミュータブルなEntityとしてrecordを採用する構成も検討対象とする。
- Value Objectは原則としてrecordで実装する。
- Entityの汎用setterを原則禁止する。
- Entityの状態変更は、業務的な変更意図を表現したメソッドによって行う。
- Value Objectの不変性を維持する。
- Value Objectに可変オブジェクトを保持する場合は、防御的コピーなどによって不変性を確保する。
- 可変コレクションをそのまま外部に公開しない。
- 金額の表現にfloat・doubleを使用しない。
- BigDecimalをdoubleから直接生成しない。
- 業務ロジックにおける現在時刻の取得はClockを経由する。
- EntityやValue Objectに通信、ファイルI/O、データベース操作などの技術的処理を実装しない。
- Domain層でHTTPステータスコードなどの通信プロトコル固有の型を扱わない。
- Repositoryは原則としてDomain層のインターフェースとして定義する。
- ドメインモデルの不変条件は、生成時および状態変更時に保証する。
- バリデーションの実装方式を統一する。Bean Validationの利用は禁止しない。

## Application層

- ApplicationServiceは関連するユースケースを凝集させた単位で定義する。
- レイヤードアーキテクチャにおいて、ユースケースごとにApplicationServiceやUseCaseクラスを機械的に作成することを原則禁止する。
- ユースケースは原則としてApplicationServiceのメソッドとして表現する。
- ApplicationServiceの粒度はユースケース図や上流工程の設計情報と対応させる。
- ApplicationServiceの公開メソッド数に対する一律の上限・下限は設けない。
- ApplicationServiceとDomainServiceを識別できる命名規約を設ける。
- ApplicationServiceからControllerへの依存を禁止する。
- ApplicationServiceでHTTP固有のRequest・Response型を使用しない。
- ApplicationServiceはリクエスト間で共有される可変状態を保持しない。
- トランザクション境界は原則としてApplication層で管理する。
- 業務的な認可制御はApplication層で管理する。ただし、Spring SecurityなどによるHTTPレベルのアクセス制御は許容する。
- レイヤードアーキテクチャでは、Application層のDTOやCommandクラスを原則として作成しない。
- ApplicationServiceの入出力には、既存のDomain型や適切な基本型を優先して利用する。
- DTOやCommandクラスの追加が必要と判断された場合は、まずDomainモデルの表現力や責務分担が不足していないかを検討する。
- ただし、Domain型に無理に責務を追加することは避け、独立した契約型が必要となる合理的な場合は許容する。

## ApplicationPort・外部システム連携

- Application層から外部APIや外部システムを利用する場合、必要に応じてApplicationPortを定義する。
- ApplicationPortはapplication.portなどの専用パッケージに配置する。
- ApplicationPortは原則としてインターフェースとして定義する。
- ApplicationPortの実装はInfrastructure層に配置する。
- Infrastructure層からApplicationPortおよびその契約型への依存は許容する。
- Infrastructure層からApplicationServiceなど、ApplicationPort以外のApplication層への依存は禁止する。
- ApplicationPortは外部サービスのSDK、HTTPクライアント、外部API固有のリクエスト・レスポンス型に依存しない。
- 外部API固有の型からApplicationPortの契約型への変換はInfrastructure層で行う。
- ApplicationPortの入出力には、既存のDomain型や基本型を優先して利用する。
- 外部システム連携の契約として独立した型が必要な場合は、ApplicationPortの契約型として定義する。
- ApplicationPortへの依存許可は、個別の例外承認ではなく、アーキテクチャ規約における正式な依存許可として扱う。

## Presentation・REST API

- Controller、KafkaListener、Schedulerなど、外部からの処理の入口となる機能はPresentation層に配置する。
- Controllerのメソッド名はget、post、put、patch、deleteなど、対応するHTTPメソッド名に統一する。
- 同一Controllerで同じHTTPメソッドを複数扱う場合の命名・分割方針を定義する。
- HTTPメソッド別のMappingアノテーションを優先して使用する。
- Request・Response型はPresentation層に配置する。
- Request・Response型は原則としてrecordで実装する。
- Controllerは入力の受け取り、入力検証、ApplicationServiceへの処理の委譲、レスポンスへの変換を担当する。
- リクエストの入力検証にはBean Validationを優先して利用する。
- エラーレスポンスはRFC 9457に準拠する。
- エラーレスポンスにはSpring標準のProblemDetailを優先して使用する。
- 共通のRestControllerAdviceによって例外処理を集約する。
- Controllerで独自のエラーレスポンスを組み立てることを原則禁止する。
- JPA Entityを直接レスポンスとして返すことを禁止する。
- ControllerにTransactionalを設定することを禁止する。
- Controller内で直接SQLを実行することを禁止する。
- APIパスの命名規約を統一する。
- GETリクエストによる業務データの更新など、HTTPメソッドの意味に反する処理を検出する。

## Spring・DI

- コンストラクタインジェクションを使用する。
- フィールドインジェクションを禁止する。
- 単一コンストラクタに対する不要なAutowiredアノテーションを禁止する。
- ApplicationContext.getBeanなどによるService Locator方式の実装を原則禁止する。
- Springコンテナによる管理を前提としたBeanを、業務コード内で直接newすることを制限する。
- Qualifierアノテーションによる文字列ベースのBean識別を原則禁止する。
- Beanの識別が必要な場合は、Qualifierをメタアノテーションとして利用したカスタムアノテーションを定義する。
- Qualifierの直接利用は、カスタムアノテーションの定義など、正当な用途に限定する。
- 循環DIを許可する設定を禁止する。
- クラスの責務とSpringのステレオタイプアノテーションを対応させる。

## Spring・設定管理

- アプリケーション設定値の取得にValueアノテーションを使用することを原則禁止する。
- 設定値はConfigurationPropertiesを使用して、責務ごとに構造化された型として管理する。
- ConfigurationPropertiesは原則としてrecordで実装する。
- ConfigurationPropertiesのprefixはkebab-caseで記述する。
- 設定値の制約には必要に応じてBean Validationを使用する。
- 時間を表す設定値にはDurationを優先して使用する。
- データサイズを表す設定値にはDataSizeを優先して使用する。
- Environment.getPropertyなどを使用した無秩序な設定値の直接取得を制限する。
- 動的な設定取得やSpring固有の機能に必要となる特殊な用途は区別して扱う。

## Spring固有のバッドプラクティス

- プロキシ方式のTransactionalメソッドの自己呼び出しを検出する。
- プロキシ方式でトランザクションが適用されないメソッド定義を検出する。
- Transactional内での例外の握りつぶしなど、意図しないコミットにつながる実装を検出する。
- プロキシ方式のAsyncメソッドの自己呼び出しを検出する。
- Singleton Beanにおけるリクエスト固有の可変インスタンス状態の保持を禁止する。

## Repository

- Repositoryインターフェースのメソッドシグネチャは、Spring DataのCRUDおよびクエリメソッドの規約に準拠させる。
- 永続化方式がJPA、JDBC、その他の方式であるかにかかわらず、共通のメソッド命名規約を適用する。
- IDによる取得にはfindByIdを使用する。
- 条件による取得にはfindByを基本とする。
- 存在確認にはexistsByを使用する。
- 件数取得にはcountByを使用する。
- 保存にはsave、saveAllなどの標準的なメソッド名を使用する。
- 削除にはdelete、deleteById、deleteByなどの標準的なメソッド名を使用する。
- 標準CRUDメソッドについては、メソッド名だけでなく、引数および戻り値の型も統一する。
- 単一のEntityを検索するメソッドは、該当するEntityが存在しない場合をOptionalで表現する。
- 複数のEntityを検索するメソッドは、原則としてコレクションを返し、nullを返さない。
- existsBy系のメソッドはbooleanを返す。
- countBy系のメソッドはlongを返す。
- 検索条件、メソッド名、引数の対応関係を可能な範囲で検証する。
- Domain層のRepositoryインターフェースは、JpaRepositoryなどの永続化技術固有のインターフェースに直接依存しない。
- Repositoryの入出力に永続化技術固有の型を露出させない。
- 標準CRUDや条件検索では表現できない業務固有の操作については、必要に応じて専用メソッドを許容する。

## Infrastructure・永続化

- Repositoryインターフェースの実装はInfrastructure層に配置する。
- DAOはInfrastructure層に配置する。
- RepositoryとDAOの責務を区別する。
- テーブル間のリレーションや集約の再構成など、DAOを必要とする条件を定義する。
- 必要性のないDAOを機械的に作成しない。
- JPA EntityとDomainモデルの分離方針を統一する。
- 永続化ライブラリの利用はInfrastructure層に限定する方針を基本とし、採用した永続化モデルに応じて適用する。
- EntityManager、JdbcClient、JdbcTemplateなどの利用箇所を制限する。
- JPAのEAGER Fetchを原則制限する。
- EntityでLombokのDataアノテーションを使用することを禁止する。
- Enumの永続化方式を統一する。
- 本番環境におけるddl-auto=create、create-dropなどの破壊的なスキーマ生成設定を禁止する。
- DBマイグレーションの配置・命名規約を統一する。
- 適用済みDBマイグレーションの無断変更を禁止する。
- 外部APIのSDKおよびHTTPクライアントの利用は原則としてInfrastructure層に限定する。

## SQL

- SQLの予約語は大文字で記述する。
- 1文字のテーブルエイリアスを禁止する。
- テーブルエイリアスにおけるASの有無を統一する。
- 複数テーブルを扱うSQLのカラム参照は、必要に応じてテーブル名またはエイリアスで修飾する。
- 暗黙的なJOINを禁止する。
- SELECT *の利用を原則禁止する。
- 外部入力をSQL文字列に直接連結することを禁止する。
- SQLへの値の受け渡しにはバインドパラメータを使用する。
- WHERE句のないUPDATE・DELETEを検出する。ただし、意図的な全件操作は区別する。
- 複数行のSQLをJavaコード内に記述する場合は、テキストブロックを使用する。
- SQLファイルだけでなく、Javaコードやアノテーション内に埋め込まれたSQLも検証対象とする。

## Java・型設計

- finalにできるフィールドは原則としてfinalにする。
- Optionalをフィールドおよびメソッド引数として利用することを原則禁止する。
- Optional.get()の直接利用を禁止する。
- Optionalの値はmap、flatMap、orElseThrow、ifPresentOrElseなどによって処理する。
- Optionalにnullを代入・返却することを禁止する。
- コレクションを返すメソッドからnullを返すことを禁止する。
- Nullabilityアノテーションの利用方式を、採用するJavaおよびSpringのバージョンに応じて統一する。

## Java・実装スタイル

- アプリケーションコードへのコメントは原則禁止する。
- 必要なJavadoc、ライセンス表記、外部仕様への対応などについては、適用範囲を区別する。
- varの利用は原則禁止する。
- 比較演算子におけるヨーダ記法を禁止する。
- null、定数、リテラルとの比較では、原則として評価対象を左辺に記述する。
- 文字列のnull安全な比較方式を統一する。
- Streamの中間操作における外部の可変状態への変更を禁止する。
- Streamの変換処理において、forEachで外部コレクションへ要素を蓄積する実装を原則禁止する。
- 不必要なparallelStreamの利用を制限する。
- プロジェクトで採用したコードフォーマットを統一する。

## Java・バグ防止

- 例外の握りつぶしを禁止する。
- 例外の再送出時に元の例外原因を失うことを禁止する。
- Throwable、Error、Exceptionなどの過度に広い例外捕捉を制限する。
- リソースのクローズ漏れを検出する。
- AutoCloseableリソースにはtry-with-resourcesを優先して使用する。
- 戻り値の利用が必須となるAPIについて、戻り値の無視を検出する。
- 共有されるスレッドセーフでないオブジェクトの利用を検出する。
- その他の一般的なJavaのバグ防止については、既存の静的解析ツールの標準ルールを優先して利用する。

## ログ・例外処理

- プロダクションコードではSystem.out、System.errではなく、SLF4Jなど所定のログ出力機構を利用する。
- ログ出力における文字列連結を原則禁止し、パラメータ化ログを使用する。
- パスワード、トークン、個人情報などの機密情報をログに出力しない。
- ログ出力後に同じ例外を再送出するなど、不要な二重ログにつながる実装を制限する。
- 内部エラーの詳細、スタックトレース、SQLなどをクライアントに露出しない。

## OpenAPI・API契約

- operationIdの命名規約を統一する。
- operationIdの重複を禁止する。
- エラーレスポンスのスキーマをRFC 9457に準拠した形式で統一する。
- OpenAPIの定義とControllerのMappingの整合性を検証する。
- OpenAPIのrequired項目と実装の入力検証の整合性を可能な範囲で検証する。
- 既存APIの破壊的変更をGit差分などによって検出する。

## Maven・依存関係・ビルド

- 無断の依存ライブラリの追加・削除・バージョン変更を禁止する。
- Java、Spring Boot、Mavenプラグイン、Maven Wrapperなどの無断変更を禁止する。
- 親POMおよびBOMの無断変更を禁止する。
- Spring Bootの親POMまたはBOMによる依存バージョン管理を優先する。
- BOMで管理されている依存関係への不要なバージョン指定を禁止する。
- 明示的に管理する依存バージョンのpropertiesによる管理方針を統一する。
- Mavenプラグインのバージョンは親POMなども含めて明示的に管理する。
- リリース時のSNAPSHOT依存を禁止する。
- バージョン範囲などの動的な依存バージョン指定を禁止する。
- 依存関係のバージョン競合を検出する。
- 本番コードからテスト専用ライブラリへの依存を禁止する。
- 依存関係のスコープが不適切な可能性を検出する。
- Javaのプレビュー機能の無断有効化を禁止する。
- ビルドおよびCIではMaven Wrapperを使用する。

## 変更管理・品質ゲート

- ハーネスのバージョン、規約設定、検証対象などの無断変更を検出する。
- CIワークフローの無断変更を検出する。
- SuppressWarningsや検証対象の除外などによる品質ゲートの迂回を制限する。
- テストをスキップする設定変更を検出する。
- 例外申請を許可する規約は限定する。
- 現行の例外ファイルによる例外管理方式を維持する。
- 例外記録の追加・変更は通常のPull Requestの差分で確認できるようにする。
- 例外承認専用のPull Requestや専用承認システムの利用は強制しない。
- ローカルで実行可能な規約はCIでも検証する。
- Git差分を必要とする規約は、Pull RequestのCIでも検証する。

## セキュリティ・設定

- ハードコードされた秘密情報を検出する。
- 設定ファイルへの認証情報の直接記載を禁止する。
- 既知の依存関係脆弱性を検出する。
- 意図しない認証・認可の無効化を検出する。
- 過剰に広いCORS設定を検出する。
- 本番環境におけるActuatorの公開範囲を制限する。
- セキュリティ用途ではSecureRandomなどの暗号学的に安全な乱数生成器を使用する。
- 安全でない暗号アルゴリズムの利用を検出する。
- TLS証明書検証の無効化を禁止する。
- 外部HTTP通信における適切なタイムアウト設定を検証する。

## テスト

- 単体テストと統合テストを区別し、配置および実行方式を統一する。
- テスト対象の依存関係はコンストラクタなどを利用して明示的に設定する。
- MockitoのInjectMocksアノテーションの利用を禁止する。
- Thread.sleepによるテスト内の待機を原則禁止する。
- Disabledなどによるテストの無効化を検出する。
- アサーションや検証処理が存在しないテストを検出する。
- カバレッジ基準はプロジェクト単位で設定できるようにする。
- テストコードにおける依存関係、命名、フォーマットなどの規約については、本番コードとは適用範囲を区別する。

## 静的検証の対象外または将来的な検討事項

以下については、一律の静的規約として強制することを当面の目的としない。

- ビジネスロジックの妥当性
- ドメインモデルの表現力
- 集約境界の妥当性
- クラス、メソッド、変数の意味的な命名
- ApplicationServiceの業務的な凝集性そのもの
- ユースケース設計そのものの妥当性
- テストケースの業務的な十分性
- Mockitoの使用量の妥当性
- インデックス設計の妥当性
- N+1クエリなどの実行時の性能問題
- メソッドやクラスの一律の行数制限
- メソッドの引数数や公開メソッド数の一律の制限
- 最新言語機能の積極的な利用そのもの
- 静的解析では判断できない設計上の責務分担

機械可読な設計情報、動的検証、契約テストなどによって実現可能となる場合は、将来的な追加を検討する。
