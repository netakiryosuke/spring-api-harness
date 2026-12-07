package io.github.netakiryosuke.harness.rules.dependencies;

import io.github.netakiryosuke.harness.rules.Rule;

import java.util.List;

public final class DependencyRules {
    /**
     * 利用するライブラリの変更を人間がレビューできるよう、Mavenの直接依存の追加・削除・バージョン変更には個別の承認を求める。
     * Gitのmerge baseとheadのPOMを比較し、一致する承認がない変更を報告する。
     * @see PomDependencies
     */
    public static final Rule DIRECT_DEPENDENCIES = new Rule("dependencies", "maven.direct-dependency-change",
            "Git / Maven POM", 2, "直接依存の変更には個別承認を要する",
            "依存変更を確認し、必要な場合は対象の座標と変更理由をレビューに提示してください。");
    /** ビルドの実行環境と依存解決を変える変更を、明示的なレビューの対象にする。 */
    public static final Rule BUILD_CHANGE = rule("build-change", "Java・親POM・BOM・プラグイン・Wrapperの変更を確認する");
    /** 使っている規約、ハーネス、CI設定が変更されたことをコミット差分から確認する。 */
    public static final Rule GATE_CHANGE = rule("quality-gate-change", "ハーネスとCI設定の変更を確認する");
    /** テストや検査範囲を縮める設定の変更を、通常のビルド設定と区別する。 */
    public static final Rule CHECK_SCOPE = rule("check-scope-change", "テスト・規約の対象やスキップ設定の変更を確認する");
    /** Spring BootのBOMまたは親POMの管理版に、同じ版を書き直していないか確認する。 */
    public static final Rule MANAGED_VERSIONS = rule("managed-versions", "Spring Bootの依存管理と明示版を確認する");
    /** 意図せずMavenやプラグインの暗黙の版に依存しないよう、宣言されたプラグインの版を固定する。 */
    public static final Rule PLUGIN_VERSIONS = rule("plugin-versions", "宣言したMavenプラグインのバージョンを明示する");
    /** 利用側が選んだ依存の明示バージョンを、単一のMavenプロパティから管理する。 */
    public static final Rule VERSION_PROPERTIES = rule("version-properties", "指定した依存の版をMavenプロパティで管理する");

    public static final List<Rule> DIFF = List.of(DIRECT_DEPENDENCIES, BUILD_CHANGE, GATE_CHANGE, CHECK_SCOPE);
    public static final List<Rule> POM = List.of(MANAGED_VERSIONS, PLUGIN_VERSIONS, VERSION_PROPERTIES);
    public static final List<Rule> RULES = java.util.stream.Stream.concat(DIFF.stream(), POM.stream()).toList();

    private static Rule rule(String id, String description) {
        return new Rule("dependencies", "maven." + id, "Git / Maven POM", 1, description,
                "意図した設定を確認し、必要に応じて該当箇所のレビューを依頼してください。");
    }

    private DependencyRules() {}
}
