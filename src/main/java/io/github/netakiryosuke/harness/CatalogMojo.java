package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.RuleCatalog;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** 有効化できる規約の説明を出力する。 */
@Mojo(name = "catalog", threadSafe = true)
public final class CatalogMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private File buildDirectory;

    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File directory;

    @Override
    public void execute() throws MojoExecutionException {
        Approvals policy;
        try {
            policy = Approvals.workingTree(directory.toPath()).approvals();
        } catch (IOException e) {
            throw new MojoExecutionException("例外台帳を読み込めません", e);
        }
        StringBuilder text = new StringBuilder("# 規約一覧\n");
        for (Rule rule : RuleCatalog.rules()) {
            text.append("\n## ").append(rule.id()).append("\n\n")
                    .append(rule.description()).append("。").append(rule.guidance()).append("\n\n")
                    .append("規約セット: ").append(rule.set()).append(" / 検証手段: ").append(rule.tool())
                    .append(" / 規約版: ").append(rule.revision())
                    .append(" / 例外申請: ").append(policy.waivable(rule) ? "可" : "不可").append('\n');
        }
        Path path = buildDirectory.toPath().resolve(Reports.DIRECTORY).resolve("catalog.md");
        try {
            Reports.write(path, text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new MojoExecutionException("規約一覧を保存できません: " + path, e);
        }
    }
}
