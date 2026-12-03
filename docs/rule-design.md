# 規約の設計案

## 実装済みの規約を読む

実装済みの規約は `Rule.java` の各定数からたどれる。各規約のJavadocには何を守るための規約か、どんなコードが違反になるかを記す。実装は参照先から確認できる。各定数のID、規約版、説明、修正指針、例外の方針は、診断と `catalog` Goalがそのまま使う。SQLFluffやSpectralが実行する設定は同梱のスクリプトで確認できる。下の候補表は将来の検討に使う。[規約定義](../src/main/java/io/github/netakiryosuke/harness/Rule.java)・[SQLFluff設定](../src/main/resources/io/github/netakiryosuke/harness/sql.py)・[Spectral設定](../src/main/resources/io/github/netakiryosuke/harness/openapi.cjs)

検査範囲は判定に必要な条件で表す。たとえば層間の依存方向は、依存元と禁止する依存先で定まる。具体的な境界例はfixtureで確かめる。

IDEやsources JARで各規約のJavadocを読める。リポジトリから内部クラスも含むHTMLを生成するには、`./mvnw -Prelease-artifacts -Dshow=package javadoc:javadoc` を実行し、`target/reports/apidocs/io/github/netakiryosuke/harness/Rule.html` を開く。

## 規約が増えるとき

### 保守性と責務分離の評価

現在の6規約を追うことはできるが、規約を継続的に追加する構造としては改善が必要。ハーネス本体のJavaソース17ファイルは同じパッケージにある。`JavaSqlScanner` はJavaからのSQL抽出、`SqlRuntime` は解析器の展開と片付けを担当し、SQL規約の内容を変えてもこの2クラスを編集する必要はない。一方、JavaでもSQLでも、規約を追加する担当者は共通の `Rule` enumを編集する。現方式を続ければ数百の規約定義とJavadocが一つのファイルに集まる。`Rule.DOMAIN` の説明は `DomainCheck` の定数を参照し、`DomainCheck` も診断を作る際に `Rule.DOMAIN` を参照する。[規約定義](../src/main/java/io/github/netakiryosuke/harness/Rule.java)・[レイヤー検査](../src/main/java/io/github/netakiryosuke/harness/DomainCheck.java)

**提案する分け方**は、単一のMavenプラグインの中で、`java`・`layered`・`sql` など、同時に変更する規約と実行処理を近くに置くこと。各セットが規約ID、説明、修正指針、対応する検査を提供し、共通の `Rule` 型には一件分の定義を持たせる。セット内は関心ごとでまとめ、たとえば `layered` の依存方向に関する複数の単純な規約は、同じファイルに標準の `ArchRule` として並べられる。SQLFluffの標準規約はSQLセットの設定で表し、共通コードに個々のSQL規約は書かない。

全体で登録する単位はセットとし、カタログと台帳が使う全IDの索引をその内容から組み立てる。MojoはMavenからモジュールと設定を受け取り、担当セットを起動する。既存セットに一件追加しても、全体の登録箇所を編集する必要がない形を目指す。後続の整理候補として、`Reports` には承認適用の呼び出し、SARIF出力、ログ、Maven例外によるビルドの合否決定が集まっている。まず規約を追加するたびに変更が波及する部分を優先する。[Java検査の入口](../src/main/java/io/github/netakiryosuke/harness/CheckMojo.java)・[結果出力と合否](../src/main/java/io/github/netakiryosuke/harness/Reports.java)

### パッケージとクラスの分け方

配布単位は一つのMavenプラグインとする。Javaパッケージは「その変更を誰が引き受けるか」、クラスや設定ファイルは「何を一緒に読んで変更するか」で決める。以下は `io.github.netakiryosuke.harness` 配下に置く案。名前は移行時に既存の実装に合わせて調整する。

| パッケージ案 | 担当する変更 | 既存コードと具体例 |
| --- | --- | --- |
| `rules.layered` | レイヤード構成の方針とArchUnitによる検査 | `DomainCheck` の依存方向の定義を移す。同じクラス集合と検査目的を持つ複数の `ArchRule` は、例えば `LayerDependencies` の中で名前を付けて並べる。将来の循環検査は、判定や診断の作り方が異なる段階で同じパッケージの別クラスに置く |
| `rules.java`・`rules.sql`・`rules.openapi`・`rules.dependencies` | 各セットの規約と解析器への対応付け | `ExplicitTypeCheck` のような独自の構文木走査は専用クラスに置く。SQLFluffの標準規約はSQLセットの設定に並べ、対象IDをJavaとPythonで共有する。SQLの抽出、SQLFluffの呼出し、OS別解析器の展開はそれぞれ個別にテストできる境界を保つ。POM差分の意味付けは依存規約セットが担う |
| `core`・`approval`・`report` | 一件の規約を表す型、検査結果、承認照合、SARIF出力 | 共通型はID・規約版・説明・修正指針・例外可否を持つ。台帳はIDで規約を引き、SARIF出力は判定済みの結果を受け取る。これらはMavenや具体的な規約セットを参照しない |
| `maven` | Goalと組み込みセットの組み立て | Mojoがモジュールの入力を解決し、対象セットに渡す。ここで組み込みセットを明示的に登録し、同じ登録からカタログの列挙と実行予定を作る。判定結果からMavenの終了状態への変換もここで行う |

依存の向きは、Mavenの入口から各セットと承認・出力処理へ、各セットから共通の規約型と検査結果へ向ける。現在の `CheckResult.Finding` が `Approvals.Entry` を持つ箇所は、検出した事実と承認適用後の表示情報を区別して移す。これで共通型から台帳のJSON形式を参照する循環を避けられる。[現在の検査結果](../src/main/java/io/github/netakiryosuke/harness/CheckResult.java)

たとえば「PresentationからInfrastructureへの直接依存を制限する」という候補を試す場合、`rules.layered` の依存方向の定義に、安定ID・方針・対応する `ArchRule` を一組として追加し、同じセットの準拠例・違反例を更新する。レビューする差分はその定義と検証例で済む。新しい解析方式や新しいセットを導入するときに初めて、解析の呼出しやセットの登録先に変更が及ぶ。

移行は次の順で検証する。

1. 既存6規約のカタログ、各GoalのSARIFと終了コード、承認済み違反の指紋を既存fixtureで記録する。公開中のGoal名・POM設定・台帳形式を利用側の互換契約とする。
2. 共通の `Rule` を一件分の型へ移し、列挙定数を各セットに戻す。`EnumMap` と `Rule.values()` の利用箇所を移行し、全体の索引でIDの重複と廃止IDの再利用を検出する。まず `java`・`layered` の既存規約で、セットを追加・列挙・実行する経路を通す。
3. SQL、OpenAPI、依存差分を同じ索引に接続する。SQLファイルとJava内SQLの両方で選択した規約の結果が返ることを確かめる。Javaパッケージ変更時は、JAR内の解析スクリプトの参照とPython同梱版の起動も確認する。
4. 試験用の規約を一つ追加・削除し、実際の変更ファイル、登録漏れの検出、変更前後の出力をレビューする。複雑な規約だけを専用クラスに切り出し、規約セット間で共有する型だけをパッケージ外に見せる。規約数に応じてMavenモジュールを増やす必要はない。

### 登録漏れを再現した例

現行6件には共通の規約IDがあり、重複IDと廃止IDの再利用は初期化時に検出できる。承認台帳はモジュール・規約ID・指紋で索引を引く。カタログ生成、SARIF出力、個別承認の照合は規約を増やしても再利用できる。[規約の索引](../src/main/java/io/github/netakiryosuke/harness/Rule.java)・[承認の照合](../src/main/java/io/github/netakiryosuke/harness/Approvals.java)

**規約を増やす前に解消したいのは、実行の登録漏れ。** 開発版 `258f084` の一時コピーで、`java` セットの試験用IDを `Rule` に一つ追加し、`CheckMojo` には登録せずに `./mvnw verify` を実行した。単体23件・利用側ビルド4件が成功し、Bootの検証用プロジェクトのカタログにはこのIDが載った。同じプロジェクトの `results.sarif` にあったのは従来の2規約だけだった。現在の `catalog` は全定義を列挙し、`check` は規約の呼び出し、POMモジュールのSKIPPED、設定異常のERRORをそれぞれ個別に列挙している。[カタログの生成](../src/main/java/io/github/netakiryosuke/harness/CatalogMojo.java)・[Javaの実行と設定](../src/main/java/io/github/netakiryosuke/harness/CheckMojo.java)

SQLにも同じ保守上の課題がある。たとえば3件目の標準規約の追加は、`Rule` とJava側のSQL規約一覧に加え、Python側の実行対象と受理する診断コードにも及ぶ。SQLファイルとJava内SQLは同じアダプターを使うので、この二つの入口で同じ規約IDを検証できる。[Java側の一覧](../src/main/java/io/github/netakiryosuke/harness/ResourceAnalyzer.java)・[SQLFluffの呼び出し](../src/main/resources/io/github/netakiryosuke/harness/sql.py)

### 解析コストの実測

Linux x86-64、Corretto 25、ArchUnit 1.5.1で、101個のコンパイル済みクラスに1・10・100件の依存規約を適用した。各規約の依存元は別のクラスで、あらかじめ違反を入れた依存元だけがFAIL相当になることを毎回照合した。下表は同じJVMをウォームアップした後の3回の中央値。計測区間はクラス読込から最後の規約評価までで、fixtureのコンパイル、Mavenの起動、SARIFの書き出しは含まない。

| 規約数 | クラスを一度読み込み全規約で共有 | 規約ごとにクラスを再読込 |
| ---: | ---: | ---: |
| 1 | 43 ms | 44 ms |
| 10 | 34 ms | 317 ms |
| 100 | 26 ms | 2,098 ms |

同じ規約数の列を比較すると、100件では読込を1回にまとめる効果が大きい。ウォームアップと規約の軽さが短い計測に影響するため、規約数から実アプリのビルド時間は予測できない。現行の `DomainCheck` は1規約の中でクラスを読み込む。次のArchUnit規約を置く際には、モジュールの入力チェックと読込をまとめ、そのクラス集合に各 `ArchRule` を適用する。[現在の読込箇所](../src/main/java/io/github/netakiryosuke/harness/DomainCheck.java)

次のコマンドで同じ入力を生成して計測できる。出力は各回のミリ秒。[計測コード](../scripts/experiments/RuleScaling.java)

```sh
./mvnw -q dependency:build-classpath -Dmdep.outputFile=target/archunit-scaling.cp
java -Xmx512m -cp "$(cat target/archunit-scaling.cp)" scripts/experiments/RuleScaling.java
```

### 規約追加を再開する条件

1. 同じ解析器に単純な試験用規約を足す変更が、そのセットの定義・解析器の標準設定と検証例で完結する。セットの登録からカタログと実行予定を導き、既存の各Goalや台帳・SARIF出力の編集を要しない。
2. 各Goal・モジュールで、予定した規約IDごとに結果がちょうど一つあることを照合する。登録した検査の結果欠落と重複を意図的に起こし、ビルドが失敗することを確認する。準拠コードで違反が0件でも、規約の実行結果は1件必要。
3. 既存fixtureで規約ID、規約版、状態、診断位置、承認指紋と終了コードを変更前後で照合する。試験用規約を一つ取り除くときも、稼働中の他セットとその承認記録への変更が不要か確かめる。廃止したIDの再利用防止は維持する。

まず既存規約でこの構成を試し、同じ解析器に規約を追加する試験で実際の変更ファイルをレビューしてから、下の候補表に着手する。解析コストの計測は、複数の検査で入力の読込を共有する際の参考値として使う。

### プロジェクトごとの採用方針

`var` を許容するチームでは、一度POMで採用方針を決めればよい。現行の `check` で `java` と `layered` を選び、`basePackage` を設定した利用側プロジェクトに、次を `configuration` 配下で指定して確認した。

```xml
<disabledRules>
  <disabledRule>java.no-var</disabledRule>
</disabledRules>
```

同じ `var` 宣言が既定ではFAIL、この設定ではSKIPPEDになり、台帳を作らずにビルドが成功した。そこでDomainからInfrastructureへの参照を加えると、その規約だけがFAILしてビルドは失敗した。一方、`java` セットだけで唯一の規約を無効化すると、空の静的検査を防ぐ既存のチェックによりERRORとなる。Java検査を一切採用しない構成なら、そのPOMで `check` のexecutionを省略できる。`var` を必須にする逆向きの検査は未実装。[利用側の設定の入口](architecture.md#mavenとの接続)

後続のカスタマイズでは、親POMで選んだセットを基準に、採用する規約と個別に外すIDをレビューできる設定を検討する。現在、SQLファイルには `resourceRules` による選択があり、Java内SQLには同じ選択がない。両方の入力で選択と結果が一致するかを検証する。採用方針の変更はPOMのレビュー、採用した規約の一件限りの免除は既存の承認台帳で扱う。採用した申請不可の規約が個別免除できるような設定は設けない。利用側が独自規約を配布するための公開APIは、既存規約の選択・設定で満たせない具体例が出た段階で判断する。

## 規約を書く場所と識別方法

- ArchUnitではセットごとに関連する標準の `ArchRule` をまとめる。たとえば「DomainからInfrastructureへの依存を禁止」は送信元・宛先のパッケージ述語で記述し、`as()` に方針、`because()` に理由を置く。アダプターが `ClassFileImporter`、`evaluate()`、`EvaluationResult` を使用する。対象クラスや依存元・先は違反ハンドラーから取得できる範囲で渡す。自由文の解析にしか頼れない規約は例外対象にしない。[ArchUnitガイド](https://www.archunit.org/userguide/html/000_Index.html)
- Checkstyleは標準XMLのモジュール、PMDはrulesetを維持する。ルール名と既定値を再実装せず、Checkstyleでは監査イベントからチェック、ファイル、行・列を取得する。一つのルールを異なる設定で使う場合は設定インスタンスのIDを明示する。[Checkstyle設定](https://checkstyle.org/config.html)・[PMD](https://pmd.github.io/)
- ツールが公開する安定IDを優先し、衝突を避けるためにツール名を付ける（例 `sqlfluff.CP01`）。独自規約はセット内に意味のある固定キーを一つ定義する（例 `layered.domain-dependency`）。クラス名・フィールド名はリファクタリングで変わり、説明文は翻訳で変わる。独自アノテーションは検出を自動化できるがJava以外の規約に効かない。初期はセット内の「固定キーとArchRule」の対応で足りる。旧IDを再利用せず、意味が変わるときは規約版を上げる。
- 一件の違反は、規約ID・版、モジュール、正規化した対象の組で識別する。例として依存辺には依存元メンバーと依存先、POM変更にはモジュールと依存座標・変更前後の値を用いる。表示用の行番号・説明文を識別の根拠にしない。同じ箇所を一意に区別できない場合は自動照合を拒む。承認は台帳を置いたリポジトリ内の相対モジュール・ファイル・違反の内容に限定し、無関係なコミットが進んでも再利用する。
- カタログは有効化に使う同じセットを列挙し、ArchUnitの `getDescription()`、既存チェックのID・設定、共通既定値からID、説明、方式、対象、設定、重大度、例外可否、修正指針を出す。標準データで足りない項目だけセット定義に補う。Javadocはランタイムで取得できずXMLにも適用できないため生成の前提にしない。固定順・UTF-8で出力し、重複IDや実行不能な定義は生成時にもエラーにする。単純な規約の追加はセット定義とfixtureの変更で完結させる。

## 候補の検証方法

難度は「低＝標準規約やファイル照合」「中＝設定・型情報・fixtureが必要」「高＝実行時の振る舞いやプロジェクト固有の意味を扱う」を目安とする。採用時期は提案である。

| 候補 | 検証方法 | 限界・誤検知と難度 |
| --- | --- | --- |
| Domainから他層への依存方向（MVP） | ArchUnitで同じベースパッケージ内の指定した層への型参照を検査 | 中。対象外のパッケージへの参照や、リフレクションやDIで動的に選ぶ実装は判定しない |
| 全層の依存方向、層の飛び越し | 許可する送信元・先の表を規約セットに置きArchUnitで照合 | 中。DTOや起動時の構成クラスの扱いは設計ごとに異なる |
| 循環、モジュール境界 | ArchUnitのslice・cycle、Modulith採用時はモジュール検証 | 中～高。パッケージ境界とリアクター境界の違い、複数出力の同時解析が必要 |
| パッケージ構成・公開範囲 | パッケージ・アクセス修飾子・参照元の検査 | 中。新しい機能パッケージを自動で誤分類しない仕組みが必要 |
| Entityはclass、Value Objectはrecord | 設定した役割別パッケージ／既存のマーカーから対象を選び、型種別を検査 | 中。対象を特定する合意が先。Entityでinterface・record・enum等を除外。VOの意味や深い不変性は保証できない |
| Domain Service、Entity、VOの配置 | 役割マーカーとパッケージの組を検査 | 中。パッケージだけで役割を識別すると、誤配置そのものを見落とす |
| Repositoryはinterface、実装はInfrastructure | 役割を特定してinterface判定、実装型の配置を照合 | 中。利用側でSpring Data生成実装や複数アダプターを許すかで結果が変わる |
| Domainから外部技術への依存（候補） | プロジェクトが境界を設けたい技術と禁止する参照を定め、別の規約として検査 | 中。採用する永続化方式やモデルの配置に依存する。層間の依存方向だけからこの方針は決まらない |
| VO不変条件、Bean Validation・コンストラクタ・独自検証 | 構造はAST、値の境界と生成経路は振る舞いテスト | 高。注釈の存在は検証が実行された証拠にならない。制約内容はドメインレビュー |
| setter、ファクトリ、イミュータビリティ | 公開setter・コンストラクタ、非finalフィールドは構造検査。可変コレクション等はテスト | 中～高。setter風でない変更メソッド、内部参照の流出は命名だけで判別できない |
| ApplicationServiceとユースケースの対応・粒度 | 宣言済みユースケースIDの対応を照合。振る舞いは受け入れテスト | 高。一意性と欠落は機械で検出可能。粒度や業務上の妥当性はAI補助と人間レビュー |
| トランザクション境界、Service間依存 | 注釈の配置・型参照は静的検査、実トランザクションは統合テスト | 中～高。代理呼び出し、自己呼び出し、プログラムによる境界を考慮 |
| レイヤー別DTO、Request/Responseの配置・型 | メソッド境界と型のパッケージ・形状を検査。Application DTOの禁止はセットで選択 | 中。外部型や共有値、単なる末尾名をDTOと誤認し得る |
| Controller名とHTTPメソッド | Springのマッピングを解決してメソッド名を比較。実行時マッピングもfixtureにする | 中～高。合成注釈、複数HTTPメソッド、同一Controllerの同型引数による衝突時の命名が未決 |
| 入力検証、HTTPステータス、RFC 9457 | MockMvcで無効入力を送り、ステータス、content type、ProblemDetail本文を確認 | 中。必須項目は仕様とアプリ契約を区別。例外ハンドラーの注釈だけで返却内容は決まらない。[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) |
| OpenAPIと実装の一致 | Spectralで仕様をlintし、契約テストで実レスポンスを照合 | 高。仕様単独のlintでは実装との一致は確認できない |
| DAO利用条件、永続化方式 | 配置・依存は静的検査、関係の意味とDAOの必要性は設計レビュー | 高。SQLとドメインの対応にプロジェクト固有の判断が必要 |
| SQL予約語の大文字、1文字の表別名 | SQLFluffのCP01にupper、AL06の最短長に2を設定 | 低～中。AL06の対象は表別名。列別名まで含めるかは要決定。方言とテンプレートを指定。[SQLFluff rules](https://docs.sqlfluff.com/en/stable/reference/rules/) |
| SELECT *、JOIN | SQLFluffの方言別構文木で判定し、標準規約の検出範囲をfixtureで確認 | 中。件数集計、EXISTS、JOINの種類・結合順の方針を明確化 |
| SQLファイル、DBマイグレーション配置・命名 | リソースパス、版番号、重複、命名パターンを検査 | 低～中。Flyway等の採用有無と設定したフォルダを基準にする |
| Javaに埋め込まれたSQL | 定数文字列・テキストブロックのみ抽出し位置を対応付ける | 高。動的SQLの再構成は困難。パーサー未対応を準拠扱いしない |
| コメント原則禁止 | コメントトークンを取得し、ライセンス、許可Javadoc等を識別 | 中。文字列中のURLやコメント記号は対象外。必要な説明かは意味判断を伴う |
| `var` の原則禁止 | JDKコンパイラの型解決前の構文木で宣言を検査し、違反ごとに台帳と照合 | PMDのUseExplicitTypesはラムダ引数の `var` を許す。ここでは明示した `(var x) ->` も検査し、型省略の `x ->` は許容する。Java 8で型名として使う `var` は対象外。[PMDの標準規約](https://docs.pmd-code.org/latest/pmd_rules_java_codestyle.html#useexplicittypes) |
| フィールド注入、Optional、null | 注入種別と構文はArchUnit/Checkstyle/PMD、null経路は型解析とテスト | 中～高。戻り値の設計やnull許容の妥当性は人間が判断 |
| フォーマット | Spotlessのcheck、明示的なapply | 低。改行、フォーマッタ・JDKの版を固定 |
| 直接依存の追加・削除・版変更（MVP） | 同じモジュールのPOM要素を正規化しGitの2ツリー間で比較 | 中。書式差は除外。親、プロファイル、BOM、推移依存の解決結果には別の検証が必要 |
| Java・Boot・親・BOM・プラグイン変更 | POMの対象カテゴリ別に差分を検出。解決後の比較は追加段階 | 中～高。共有プロパティ一つが複数依存に波及する。未対応変更はCIで要確認 |
| Wrapper、CI、ハーネス版・設定、規約無効化 | 保護対象パスとPOMの構造差分を検査。変更前の設定で判断 | 中。親POM、.mvn、外部workflow参照も対象 |
| Suppress、検査の除外 | 許可した抑制・対象範囲の変更を検出し規約変更としてレビュー | 高。すべての迂回の自動発見は保証できない。信頼側で入力範囲を固定する |

意味的な命名やビジネスロジックの適切さは、人間のレビューで判断する。AIは判断材料を整理し、修正可能な違反を診断できる。どの方式でも検査可能な範囲を超えた「準拠」は表明しない。
