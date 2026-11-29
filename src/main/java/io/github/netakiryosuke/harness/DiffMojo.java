package io.github.netakiryosuke.harness;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

/** コミット間の直接依存の変更をリポジトリ単位で検査する。 */
@Mojo(name = "check-diff", aggregator = true, threadSafe = true)
public final class DiffMojo extends AbstractMojo {
    @Parameter(property = "harness.base", required = true)
    private String base;
    @Parameter(property = "harness.head", required = true)
    private String head;
    @Parameter(defaultValue = "${project.basedir}", readonly = true, required = true)
    private File directory;
    @Parameter(defaultValue = "${project.build.directory}", readonly = true, required = true)
    private File buildDirectory;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        var inputs = new TreeMap<String, String>();
        var findings = new ArrayList<CheckResult.Finding>();
        CheckResult result;
        Path root = directory.toPath();
        try {
            root = Path.of(string(git(root, "rev-parse", "--show-toplevel")).stripTrailing());
            for (String sha : List.of(base, head)) {
                if (!sha.matches("(?:[a-fA-F0-9]{40}|[a-fA-F0-9]{64})")
                        || !string(git(root, "cat-file", "-t", sha)).strip().equals("commit")) {
                    throw new IllegalArgumentException("完全なコミットIDが必要です");
                }
            }
            inputs.put("base", base);
            inputs.put("head", head);
            if ("true".equals(string(git(root, "rev-parse", "--is-shallow-repository")).strip())) {
                throw new IllegalArgumentException("完全な履歴を取得して再実行してください");
            }
            var ancestors = string(git(root, "merge-base", "--all", base, head)).lines().toList();
            if (ancestors.size() != 1) {
                throw new IllegalArgumentException("共通祖先を一意に決定できません");
            }
            String from = ancestors.getFirst();
            inputs.put("mergeBase", from);
            String names = string(git(root, "diff", "--no-renames", "--name-only", "-z", from, head, "--"));
            for (String name : names.split("\u0000")) {
                if (name.equals("pom.xml") || name.endsWith("/pom.xml")) {
                    var oldPom = PomDependencies.read(git(root, "show", from + ":" + name));
                    var newPom = PomDependencies.read(git(root, "show", head + ":" + name));
                    findings.addAll(oldPom.changesTo(name, newPom));
                } else if (name.startsWith(".mvn/") || name.startsWith(".github/workflows/")
                        || name.equals("mvnw") || name.equals("mvnw.cmd")) {
                    throw new IllegalArgumentException("検証・ビルド設定の変更を確認してください: " + name);
                }
            }
            result = CheckResult.completed(Rule.DEPENDENCIES, findings);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            result = CheckResult.error(Rule.DEPENDENCIES, "Gitの実行が中断されました");
        } catch (Exception e) {
            result = CheckResult.error(Rule.DEPENDENCIES, e.toString());
        }
        Reports.finish(buildDirectory.toPath().resolve(Reports.DIRECTORY).resolve("diff.sarif"),
                List.of(result), inputs, root, getLog());
    }

    private static byte[] git(Path root, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("git", "--no-replace-objects", "-C", root.toString()));
        command.addAll(Arrays.asList(args));
        var process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var stream = process.getInputStream()) {
            byte[] output = stream.readAllBytes();
            if (process.waitFor() != 0) {
                throw new IOException("git " + args[0] + " の入力を確認してください: " + args[args.length - 1]);
            }
            return output;
        } finally {
            process.destroy();
        }
    }

    private static String string(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }
}
