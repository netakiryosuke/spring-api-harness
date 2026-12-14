package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleExample;

import java.util.List;

public final class DependencyRules {
    /**
     * 利用するライブラリの変更を人間がレビューできるよう、Mavenの直接依存の追加・削除・バージョン変更には個別の承認を求める。
     * Gitのmerge baseとheadのPOMを比較し、一致する承認がない変更を報告する。
     * 同じPOMのプロファイルで版が変わる場合は、既定値と参照先の両方を比較する。
     * @see PomDependencies
     */
    public static final Rule DIRECT_DEPENDENCIES = new Rule("dependencies", "maven.direct-dependency-change",
            "Git / Maven POM", 2, "直接依存の変更には個別承認を要する",
            "プロファイルによる版の上書きも確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。",
            new RuleExample("diff",
                "# pom.xml の example:client\n-<version>1.0</version>\n+<version>2.0</version>",
                "# example:client の版を維持\n <version>1.0</version>"));
    /** ビルドの実行環境と依存解決を変える変更を、明示的なレビューの対象にする。 */
    public static final Rule BUILD_CHANGE = rule("build-change", "Java・親POM・BOM・プラグイン・Wrapperの変更を確認する",
            "diff",
            "-<maven.compiler.release>17</maven.compiler.release>\n+<maven.compiler.release>21</maven.compiler.release>",
            "# 機能修正でJavaの版を維持\n <maven.compiler.release>17</maven.compiler.release>");
    /** 使っている規約、ハーネス、CI設定が変更されたことをコミット差分から確認する。 */
    public static final Rule GATE_CHANGE = rule("quality-gate-change", "ハーネスとCI設定の変更を確認する",
            "diff",
            "# .github/workflows/verify.yml\n-      - name: Verify the application\n-        run: ./mvnw verify",
            "# ワークフローの検査を維持\n       - name: Verify the application\n         run: ./mvnw verify");
    /** テストや検査範囲を縮める設定の変更を、通常のビルド設定と区別する。 */
    public static final Rule CHECK_SCOPE = rule("check-scope-change", "テスト・規約の対象やスキップ設定の変更を確認する",
            "diff",
            " <configuration>\n+  <skipTests>true</skipTests>\n </configuration>",
            "# テストの実行設定を維持\n <configuration>\n </configuration>");
    /** Spring BootのBOMまたは親POMの管理版に、同じ版を書き直していないか確認する。 */
    public static final Rule MANAGED_VERSIONS = rule("managed-versions", "Spring Bootの依存管理と明示版を確認する",
            "xml",
            """
            <!-- Spring BootのBOMが同じ4.2.0を管理 -->
            <dependency>
              <groupId>org.springframework.boot</groupId>
              <artifactId>spring-boot-starter-web</artifactId>
              <version>4.2.0</version>
            </dependency>
            """,
            """
            <dependency>
              <groupId>org.springframework.boot</groupId>
              <artifactId>spring-boot-starter-web</artifactId>
            </dependency>
            """);
    /** 意図せずMavenやプラグインの暗黙の版に依存しないよう、宣言されたプラグインの版を固定する。 */
    public static final Rule PLUGIN_VERSIONS = rule("plugin-versions", "宣言したMavenプラグインのバージョンを明示する",
            "xml",
            """
            <!-- 親POMやpluginManagementにも明示版がない -->
            <plugin>
              <artifactId>maven-surefire-plugin</artifactId>
            </plugin>
            """,
            """
            <plugin>
              <artifactId>maven-surefire-plugin</artifactId>
              <version>3.6.1</version>
            </plugin>
            """);
    /** 利用側が選んだ依存の明示バージョンを、単一のMavenプロパティから管理する。 */
    public static final Rule VERSION_PROPERTIES = rule("version-properties", "指定した依存の版をMavenプロパティで管理する",
            "xml",
            """
            <!-- versionPropertyCoordinates で example:client を指定 -->
            <dependency>
              <groupId>example</groupId>
              <artifactId>client</artifactId>
              <version>1.2.0</version>
            </dependency>
            """,
            """
            <properties>
              <client.version>1.2.0</client.version>
            </properties>
            <!-- 依存の宣言 -->
            <dependency>
              <groupId>example</groupId>
              <artifactId>client</artifactId>
              <version>${client.version}</version>
            </dependency>
            """);

    public static final List<Rule> DIFF = List.of(DIRECT_DEPENDENCIES, BUILD_CHANGE, GATE_CHANGE, CHECK_SCOPE);
    public static final List<Rule> POM = List.of(MANAGED_VERSIONS, PLUGIN_VERSIONS, VERSION_PROPERTIES);
    public static final List<Rule> RULES = java.util.stream.Stream.concat(DIFF.stream(), POM.stream()).toList();

    private static Rule rule(String id, String description, String exampleLanguage, String detectionExample, String complianceExample) {
        return new Rule("dependencies", "maven." + id, "Git / Maven POM", 1, description,
                "意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。",
                new RuleExample(exampleLanguage, detectionExample, complianceExample));
    }

    private DependencyRules() {}
}
