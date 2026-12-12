# 規約一覧

<!-- catalog Goalで規約定義から生成 -->

規約IDから判定内容、修正方法、検証ツール、規約版を確認できます。
`disabledRules` は除外する規約、`resourceRules` は実行する規約をPOMで指定します。例外申請は違反ごとの承認に適用されます。

| 規約ID | 規約セット | 判定内容 | 規約単位の選択 | 例外申請 |
| --- | --- | --- | --- | --- |
| [`ddd.clock`](#dddclock) | `ddd` | 業務コードでClockを経由する | `disabledRules` | 可 |
| [`ddd.domain-model`](#ddddomain-model) | `ddd` | Domainの役割を配置で識別し、EntityとValue Objectにrecordを使う | `disabledRules` | 可 |
| [`ddd.enum-persistence`](#dddenum-persistence) | `ddd` | Enumの永続化を選択した保存形式に揃える | `disabledRules` | 可 |
| [`ddd.independent-contract`](#dddindependent-contract) | `ddd` | PortとDomain Repositoryに技術固有の型を公開しない | `disabledRules` | 可 |
| [`ddd.infrastructure-access`](#dddinfrastructure-access) | `ddd` | 永続化・外部HTTPクライアントをInfrastructureに置く | `disabledRules` | 可 |
| [`ddd.port-and-repository-placement`](#dddport-and-repository-placement) | `ddd` | PortとRepositoryの契約と実装を所定の層に置く | `disabledRules` | 可 |
| [`ddd.repository-signature`](#dddrepository-signature) | `ddd` | Repositoryの操作をSpring Dataの命名と型に合わせる | `disabledRules` | 可 |
| [`maven.build-change`](#mavenbuild-change) | `dependencies` | Java・親POM・BOM・プラグイン・Wrapperの変更を確認する | `disabledRules` | 可 |
| [`maven.check-scope-change`](#mavencheck-scope-change) | `dependencies` | テスト・規約の対象やスキップ設定の変更を確認する | `disabledRules` | 可 |
| [`maven.direct-dependency-change`](#mavendirect-dependency-change) | `dependencies` | 直接依存の変更には個別承認を要する | `disabledRules` | 可 |
| [`maven.managed-versions`](#mavenmanaged-versions) | `dependencies` | Spring Bootの依存管理と明示版を確認する | `disabledRules` | 可 |
| [`maven.plugin-versions`](#mavenplugin-versions) | `dependencies` | 宣言したMavenプラグインのバージョンを明示する | `disabledRules` | 可 |
| [`maven.quality-gate-change`](#mavenquality-gate-change) | `dependencies` | ハーネスとCI設定の変更を確認する | `disabledRules` | 可 |
| [`maven.version-properties`](#mavenversion-properties) | `dependencies` | 指定した依存の版をMavenプロパティで管理する | `disabledRules` | 可 |
| [`java.no-static-import`](#javano-static-import) | `java` | static importを使用しない | `disabledRules` | 可 |
| [`java.no-var`](#javano-var) | `java` | Javaの型宣言でvarを使用しない | `disabledRules` | 可 |
| [`java.close-resource`](#javaclose-resource) | `java-quality` | 直接取得したI/Oリソースを解放する | `disabledRules` | 可 |
| [`java.empty-not-null`](#javaempty-not-null) | `java-quality` | Optionalやコレクションをnullで返さない | `disabledRules` | 可 |
| [`java.exception-cause`](#javaexception-cause) | `java-quality` | 変換前の例外を原因として保持する | `disabledRules` | 可 |
| [`java.harness-suppression`](#javaharness-suppression) | `java-quality` | SuppressWarningsでハーネスの規約IDを抑止しない | `disabledRules` | 可 |
| [`java.mutable-shared-type`](#javamutable-shared-type) | `java-quality` | 既知の非スレッドセーフ型を共有せず、可変キーを避ける | `disabledRules` | 可 |
| [`java.optional-usage`](#javaoptional-usage) | `java-quality` | Optionalの直接取得、フィールドと引数への使用を禁止する | `disabledRules` | 可 |
| [`java.text-block`](#javatext-block) | `java-quality` | 複数行の文字列リテラルをテキストブロックにする | `disabledRules` | 可 |
| [`java.unnecessary-qualified-type`](#javaunnecessary-qualified-type) | `java-quality` | 不要な完全修飾型名を使用しない | `disabledRules` | 可 |
| [`java.value-comparison`](#javavalue-comparison) | `java-quality` | 評価対象を左辺に置き、文字列の値をnull安全に比較する | `disabledRules` | 可 |
| [`layered.application-contract`](#layeredapplication-contract) | `layered` | ApplicationのHTTP型と独自DTO・Commandを禁止する | `disabledRules` | 可 |
| [`layered.controller-repository`](#layeredcontroller-repository) | `layered` | ControllerからRepositoryに直接依存しない | `disabledRules` | 可 |
| [`layered.cycles`](#layeredcycles) | `layered` | レイヤー間の循環依存を禁止する | `disabledRules` | 可 |
| [`layered.direction`](#layereddirection) | `layered` | レイヤー間の依存方向を守る | `disabledRules` | 可 |
| [`layered.domain-dependency`](#layereddomain-dependency) | `layered` | 同じベースパッケージ内でdomainからapplication・infrastructure・presentationへの静的依存を禁止する | `disabledRules` | 不可 |
| [`layered.domain-technology`](#layereddomain-technology) | `layered` | DomainからWeb・SQL・ファイルI/O・通信に依存しない | `disabledRules` | 可 |
| [`layered.four-layers`](#layeredfour-layers) | `layered` | presentation・application・domain・infrastructureの四層に本番の型を置く | `disabledRules` | 可 |
| [`layered.module-internals`](#layeredmodule-internals) | `layered` | 他モジュールの非公開パッケージへの依存を禁止する | `disabledRules` | 可 |
| [`spectral.operation-id-pattern`](#spectraloperation-id-pattern) | `openapi` | operationIdを指定された命名形式にする | `disabledRules` / `resourceRules` | 可 |
| [`spectral.operation-operationId`](#spectraloperation-operationid) | `openapi` | 各API操作にoperationIdを付ける | `disabledRules` / `resourceRules` | 可 |
| [`spectral.operation-operationId-unique`](#spectraloperation-operationid-unique) | `openapi` | operationIdを文書内で一意にする | `disabledRules` / `resourceRules` | 可 |
| [`spring.constructor-injection`](#springconstructor-injection) | `spring` | 本番Beanはコンストラクタで依存を受け取る | `disabledRules` | 可 |
| [`spring.controller-no-sql`](#springcontroller-no-sql) | `spring` | ControllerからSQLを直接実行しない | `disabledRules` | 可 |
| [`spring.http-method-name`](#springhttp-method-name) | `spring` | HTTP Mappingに対応するメソッド名を使う | `disabledRules` | 可 |
| [`spring.no-circular-references`](#springno-circular-references) | `spring` | アプリケーション設定で循環参照を許可しない | `disabledRules` | 可 |
| [`spring.no-service-locator`](#springno-service-locator) | `spring` | 業務コードでBeanを直接生成・検索しない | `disabledRules` | 可 |
| [`spring.problem-detail`](#springproblem-detail) | `spring` | 共通のAdviceでProblemDetailによるエラー応答を組み立てる | `disabledRules` | 可 |
| [`spring.proxy-boundary`](#springproxy-boundary) | `spring` | TransactionalとAsyncのプロキシを経由する | `disabledRules` | 可 |
| [`spring.request-body-constraints`](#springrequest-body-constraints) | `spring` | RequestBodyのオブジェクトにBean Validation制約を定義する | `disabledRules` | 可 |
| [`spring.rest-domain-contract`](#springrest-domain-contract) | `spring` | RESTのリクエストボディ・レスポンスに専用DTOを作らない | `disabledRules` | 可 |
| [`spring.rest-input`](#springrest-input) | `spring` | RESTボディのBean Validationと選択したパス変数の形式を使う | `disabledRules` | 可 |
| [`spring.rest-path`](#springrest-path) | `spring` | APIパスを設定した命名形式にする | `disabledRules` | 可 |
| [`spring.structured-properties`](#springstructured-properties) | `spring` | 設定をConfigurationPropertiesで型付きに管理する | `disabledRules` | 可 |
| [`spring.transaction-boundary`](#springtransaction-boundary) | `spring` | 既知のDB書き込みを行うApplicationServiceにトランザクション境界を置く | `disabledRules` | 可 |
| [`spring.typed-qualifier`](#springtyped-qualifier) | `spring` | 注入箇所のQualifierを型付き注釈にする | `disabledRules` | 可 |
| [`sql.no-comma-join`](#sqlno-comma-join) | `sql` | カンマ結合を禁止する | `disabledRules` / `resourceRules` | 可 |
| [`sql.no-select-wildcard`](#sqlno-select-wildcard) | `sql` | SELECTの投影列にワイルドカードを使わない | `disabledRules` / `resourceRules` | 可 |
| [`sqlfluff.AL01`](#sqlfluffal01) | `sql` | 表別名にASを付ける | `disabledRules` / `resourceRules` | 可 |
| [`sqlfluff.AL06`](#sqlfluffal06) | `sql` | 明示した表別名を2文字以上にする | `disabledRules` / `resourceRules` | 不可 |
| [`sqlfluff.AM05`](#sqlfluffam05) | `sql` | JOINの種類を明示する | `disabledRules` / `resourceRules` | 可 |
| [`sqlfluff.AM08`](#sqlfluffam08) | `sql` | JOINの条件を明示する | `disabledRules` / `resourceRules` | 可 |
| [`sqlfluff.CP01`](#sqlfluffcp01) | `sql` | SQLキーワードを大文字にする | `disabledRules` / `resourceRules` | 不可 |
| [`sqlfluff.RF02`](#sqlfluffrf02) | `sql` | 複数表を参照するクエリの列を修飾する | `disabledRules` / `resourceRules` | 可 |
| [`testing.data-jdbc-sql`](#testingdata-jdbc-sql) | `testing` | DataJdbcTestの@Sqlはモジュールのリソースを参照し、DDLはリソースに置く | `disabledRules` | 可 |
| [`testing.given-when-then`](#testinggiven-when-then) | `testing` | JUnitテストにGiven・When・Thenの構造コメントを置く | `disabledRules` | 可 |
| [`testing.no-inject-mocks`](#testingno-inject-mocks) | `testing` | テストでMockitoの@InjectMocksを使用しない | `disabledRules` | 可 |
| [`testing.use-assertj`](#testinguse-assertj) | `testing` | テストの値や例外の検証にAssertJを使う | `disabledRules` | 可 |
| [`testing.use-mockmvc-tester`](#testinguse-mockmvc-tester) | `testing` | MVCテストでMockMvc.performの代わりにMockMvcTesterを使う | `disabledRules` | 可 |

## ddd.clock

業務コードでClockを経由する。

Clockを注入し、now(clock)またはclock.instant()を使用してください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.domain-model

Domainの役割を配置で識別し、EntityとValue Objectにrecordを使う。

Domainに配置してrecordを使用してください。JPA Entityは通常classで構いません。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.enum-persistence

Enumの永続化を選択した保存形式に揃える。

指定したEnumerated形式またはConvertを使用してください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.independent-contract

PortとDomain Repositoryに技術固有の型を公開しない。

Domain型または独立した契約型へ変換してください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.infrastructure-access

永続化・外部HTTPクライアントをInfrastructureに置く。

DomainのRepositoryまたはApplicationのPortを介してください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.port-and-repository-placement

PortとRepositoryの契約と実装を所定の層に置く。

契約をインターフェースとし、実装はInfrastructureへ配置してください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## ddd.repository-signature

Repositoryの操作をSpring Dataの命名と型に合わせる。

Spring DataのCRUDまたは派生クエリで表せる名前、引数、戻り値にしてください。

- 規約セット `ddd`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.build-change

Java・親POM・BOM・プラグイン・Wrapperの変更を確認する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.check-scope-change

テスト・規約の対象やスキップ設定の変更を確認する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.direct-dependency-change

直接依存の変更には個別承認を要する。

依存変更を確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 2
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.managed-versions

Spring Bootの依存管理と明示版を確認する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.plugin-versions

宣言したMavenプラグインのバージョンを明示する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.quality-gate-change

ハーネスとCI設定の変更を確認する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## maven.version-properties

指定した依存の版をMavenプロパティで管理する。

意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。

- 規約セット `dependencies`
- 検証ツール Git / Maven POM
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.no-static-import

static importを使用しない。

宣言元の型をimportし、型名を付けてメンバーを参照してください。

- 規約セット `java`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.no-var

Javaの型宣言でvarを使用しない。

変数やパターンには型を明示してください。ラムダ引数はvarを外して型を省略することもできます。

- 規約セット `java`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.close-resource

直接取得したI/Oリソースを解放する。

try-with-resourcesでリソースを閉じるか、呼び出し側へ所有権を返してください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.empty-not-null

Optionalやコレクションをnullで返さない。

Optional.empty()または空コレクションを使ってください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.exception-cause

変換前の例外を原因として保持する。

新しい例外にメッセージと元の例外を渡してください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.harness-suppression

SuppressWarningsでハーネスの規約IDを抑止しない。

必要な場合はハーネスの例外台帳を使ってください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.mutable-shared-type

既知の非スレッドセーフ型を共有せず、可変キーを避ける。

スレッドごとに保持するか、Mapには不変キーを使ってください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.optional-usage

Optionalの直接取得、フィールドと引数への使用を禁止する。

Optionalを戻り値で使い、mapやorElseThrowなどで値を処理してください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.text-block

複数行の文字列リテラルをテキストブロックにする。

複数の行をテキストブロックで記述してください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.unnecessary-qualified-type

不要な完全修飾型名を使用しない。

同じ型を指す場合はパッケージ名を省き、必要に応じて型をimportしてください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## java.value-comparison

評価対象を左辺に置き、文字列の値をnull安全に比較する。

値を左辺に置き、文字列同士はObjects.equalsで比較してください。

- 規約セット `java-quality`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.application-contract

ApplicationのHTTP型と独自DTO・Commandを禁止する。

Domain型または正式に定義したPortの契約を使ってください。専用パッケージと、Dto・DTO・Commandで終わる型名を検査します。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.controller-repository

ControllerからRepositoryに直接依存しない。

ApplicationServiceを経由してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.cycles

レイヤー間の循環依存を禁止する。

依存を整理して循環を解消してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.direction

レイヤー間の依存方向を守る。

許可されたレイヤーまたはPortを経由してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.domain-dependency

同じベースパッケージ内でdomainからapplication・infrastructure・presentationへの静的依存を禁止する。

Domainが必要とするインターフェースをDomain側に置き、実装を外側の層に移してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 不可

## layered.domain-technology

DomainからWeb・SQL・ファイルI/O・通信に依存しない。

処理をInfrastructure等へ移してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.four-layers

presentation・application・domain・infrastructureの四層に本番の型を置く。

不足したパッケージに、その層の責務を持つ本番型を配置してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## layered.module-internals

他モジュールの非公開パッケージへの依存を禁止する。

他モジュールの公開APIを参照してください。

- 規約セット `layered`
- 検証ツール ArchUnit
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spectral.operation-id-pattern

operationIdを指定された命名形式にする。

operationIdをプロジェクトの命名形式に合わせてください。

- 規約セット `openapi`
- 検証ツール Spectral
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## spectral.operation-operationId

各API操作にoperationIdを付ける。

該当する操作にoperationIdを追加してください。

- 規約セット `openapi`
- 検証ツール Spectral
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## spectral.operation-operationId-unique

operationIdを文書内で一意にする。

各操作に重複しないIDを付けてください。

- 規約セット `openapi`
- 検証ツール Spectral
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## spring.constructor-injection

本番Beanはコンストラクタで依存を受け取る。

フィールドとメソッドでの注入をコンストラクタに移してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.controller-no-sql

ControllerからSQLを直接実行しない。

ApplicationServiceとInfrastructureを経由してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.http-method-name

HTTP Mappingに対応するメソッド名を使う。

get、post、put、patch、deleteなど、対応するHTTP動詞を使用してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.no-circular-references

アプリケーション設定で循環参照を許可しない。

循環依存を解消し、spring.main.allow-circular-references=trueを取り除いてください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.no-service-locator

業務コードでBeanを直接生成・検索しない。

Springが管理するBeanをコンストラクタに注入してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.problem-detail

共通のAdviceでProblemDetailによるエラー応答を組み立てる。

例外処理をRestControllerAdviceに集約し、ProblemDetailまたはErrorResponseを使ってください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.proxy-boundary

TransactionalとAsyncのプロキシを経由する。

別Beanから呼び出し、プロキシで扱えるメソッドとして宣言してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.request-body-constraints

RequestBodyのオブジェクトにBean Validation制約を定義する。

ボディ型や検証対象のプロパティに入力条件を表す制約を宣言してください。制約が不要な場合は個別申請できます。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.rest-domain-contract

RESTのリクエストボディ・レスポンスに専用DTOを作らない。

Domain型を使い、専用DTOが必要な場合は個別申請してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.rest-input

RESTボディのBean Validationと選択したパス変数の形式を使う。

必要な入力制約を有効にし、パス変数は選択された契約に合わせてください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.rest-path

APIパスを設定した命名形式にする。

Mappingのパスを利用側の命名規約に合わせてください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.structured-properties

設定をConfigurationPropertiesで型付きに管理する。

設定はConfigurationPropertiesにまとめ、利用側が指定した設定項目の型に合わせてください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 2
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.transaction-boundary

既知のDB書き込みを行うApplicationServiceにトランザクション境界を置く。

書き込みを含むユースケースの型またはメソッドに@Transactionalを付けてください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## spring.typed-qualifier

注入箇所のQualifierを型付き注釈にする。

Qualifierをメタアノテーションとする型付き注釈を定義してください。

- 規約セット `spring`
- 検証ツール javac / Spring
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## sql.no-comma-join

カンマ結合を禁止する。

明示的なJOINに置き換えてください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## sql.no-select-wildcard

SELECTの投影列にワイルドカードを使わない。

必要な列を列挙してください。COUNT(*)は使用できます。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## sqlfluff.AL01

表別名にASを付ける。

FROM orders AS ord のように記述してください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## sqlfluff.AL06

明示した表別名を2文字以上にする。

表名を省略せずに参照してください。自己結合で区別が必要な場合は、役割の分かる別名を使ってください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 不可

## sqlfluff.AM05

JOINの種類を明示する。

INNER JOINなどの結合種別を明記してください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## sqlfluff.AM08

JOINの条件を明示する。

ONまたはUSINGを使い、直積ならCROSS JOINを使ってください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## sqlfluff.CP01

SQLキーワードを大文字にする。

キーワードを大文字にしてください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 不可

## sqlfluff.RF02

複数表を参照するクエリの列を修飾する。

表名または表別名を列名の前に記述してください。

- 規約セット `sql`
- 検証ツール SQLFluff
- 規約版 1
- 規約単位の選択 `disabledRules` / `resourceRules`
- 例外申請 可

## testing.data-jdbc-sql

DataJdbcTestの@Sqlはモジュールのリソースを参照し、DDLはリソースに置く。

初期データは@Sqlで指定し、DDLはリソースのSQLファイルに置いてください。

- 規約セット `testing`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## testing.given-when-then

JUnitテストにGiven・When・Thenの構造コメントを置く。

// Given、// When、// Thenの順に記述し、操作と検証を兼ねる場合は// When・Thenを使ってください。

- 規約セット `testing`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## testing.no-inject-mocks

テストでMockitoの@InjectMocksを使用しない。

テストメソッド内で依存をコンストラクタに渡し、テスト対象を生成してください。

- 規約セット `testing`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## testing.use-assertj

テストの値や例外の検証にAssertJを使う。

AssertJのassertThat、assertThatThrownByなどに置き換えてください。assertAllとタイムアウト検査は使用できます。

- 規約セット `testing`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可

## testing.use-mockmvc-tester

MVCテストでMockMvc.performの代わりにMockMvcTesterを使う。

MockMvcTesterを使用してリクエストを組み立て、期待するレスポンスを検証してください。

- 規約セット `testing`
- 検証ツール javac
- 規約版 1
- 規約単位の選択 `disabledRules`
- 例外申請 可
