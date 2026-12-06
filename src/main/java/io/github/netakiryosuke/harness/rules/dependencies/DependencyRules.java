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
    public static final List<Rule> RULES = List.of(DIRECT_DEPENDENCIES);

    private DependencyRules() {}
}
