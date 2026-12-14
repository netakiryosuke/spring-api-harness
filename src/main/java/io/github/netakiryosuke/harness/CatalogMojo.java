package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import io.github.netakiryosuke.harness.rules.RuleExample;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** 有効化できる規約の説明を出力する。 */
@Mojo(name = "catalog", threadSafe = true)
public final class CatalogMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private File buildDirectory;

    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File directory;

    /** Markdownの出力先。省略時はビルドディレクトリに保存する。 */
    @Parameter(property = "harness.catalogOutput")
    private File outputFile;

    @Override
    public void execute() throws MojoExecutionException {
        Approvals policy;
        try {
            policy = Approvals.workingTree(directory.toPath()).approvals();
        } catch (IOException e) {
            throw new MojoExecutionException("例外台帳を読み込めません", e);
        }
        Path path = outputFile == null ? buildDirectory.toPath().resolve(Reports.DIRECTORY).resolve("catalog.md")
                : directory.toPath().resolve(outputFile.toPath());
        try {
            Reports.write(path, render(policy).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MojoExecutionException("規約一覧を保存できません: " + path, e);
        }
    }

    static String render(Approvals policy) {
        List<Rule> rules = RuleCatalog.rules().stream()
                .sorted(Comparator.comparing(Rule::set).thenComparing(Rule::id)).toList();
        StringBuilder text = new StringBuilder("""
                # 規約一覧

                <!-- catalog Goalで規約定義から生成 -->

                規約IDから判定内容、検出例と準拠例、修正方法、検証ツール、規約版を確認できます。
                例は、その規約が有効なときに判定する箇所を抜粋しています。Git差分の検出例では該当する承認がない場合を示します。
                `disabledRules` は除外する規約、`resourceRules` は実行する規約をPOMで指定します。例外申請は違反ごとの承認に適用されます。

                | 規約ID | 規約セット | 判定内容 | 規約単位の選択 | 例外申請 |
                | --- | --- | --- | --- | --- |
                """);
        for (Rule rule : rules) {
            String anchor = rule.id().toLowerCase(Locale.ROOT).replace(".", "");
            text.append("| [`").append(rule.id()).append("`](#").append(anchor).append(") | `")
                    .append(rule.set()).append("` | ").append(escapeCell(rule.description()))
                    .append(" | ").append(selection(rule)).append(" | ").append(waivable(policy, rule)).append(" |\n");
        }
        for (Rule rule : rules) {
            text.append("\n## ").append(rule.id()).append("\n\n")
                    .append(rule.description()).append("。\n\n")
                    .append(rule.guidance()).append("\n\n");
            RuleExample example = rule.example();
            appendExample(text, "検出例", example.language(), example.detection());
            appendExample(text, "準拠例", example.language(), example.compliance());
            text.append("- 規約セット `").append(rule.set()).append("`\n")
                    .append("- 検証ツール ").append(rule.tool()).append('\n')
                    .append("- 規約版 ").append(rule.revision()).append('\n')
                    .append("- 規約単位の選択 ").append(selection(rule)).append('\n')
                    .append("- 例外申請 ").append(waivable(policy, rule)).append('\n');
        }
        return text.toString();
    }

    private static void appendExample(StringBuilder text, String label, String language, String example) {
        text.append("**").append(label).append("**\n\n")
                .append("```").append(language).append('\n')
                .append(example.stripTrailing()).append("\n```\n\n");
    }

    private static String escapeCell(String value) {
        return value.replace("\\", "\\\\").replace("|", "\\|").replace('\n', ' ');
    }

    private static String selection(Rule rule) {
        return switch (rule.set()) {
            case "sql", "openapi" -> "`disabledRules` / `resourceRules`";
            default -> "`disabledRules`";
        };
    }

    private static String waivable(Approvals policy, Rule rule) {
        return policy.waivable(rule) ? "可" : "不可";
    }
}
