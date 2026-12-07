package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.dependencies.BuildChanges;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;
import io.github.netakiryosuke.harness.rules.dependencies.PomDependencies;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** コミット間の直接依存の変更をリポジトリ単位で検査する。 */
@Mojo(name = "check-diff", aggregator = true, threadSafe = true)
public final class DiffMojo extends AbstractMojo {
    @Parameter(property = "harness.base", required = true)
    private String base;
    @Parameter(property = "harness.head", required = true)
    private String head;
    @Parameter(property = "harness.repository", defaultValue = "${project.basedir}", required = true)
    private File directory;
    @Parameter(property = "harness.diffReport", defaultValue = "${project.build.directory}/spring-api-harness/diff.sarif",
            required = true)
    private File report;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        TreeMap<String, String> inputs = new TreeMap<>();
        Map<Rule, List<CheckResult.Finding>> findings = new HashMap<>();
        DependencyRules.DIFF.forEach(rule -> findings.put(rule, new ArrayList<>()));
        String directError = null;
        List<CheckResult> results;
        Approvals approvals = Approvals.EMPTY;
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
            List<String> ancestors = string(git(root, "merge-base", "--all", base, head)).lines().toList();
            if (ancestors.size() != 1) {
                throw new IllegalArgumentException("共通祖先を一意に決定できません");
            }
            String from = ancestors.getFirst();
            inputs.put("mergeBase", from);
            approvals = approvalsAt(root, head);
            String names = string(git(root, "diff", "--no-renames", "--name-status", "-z", from, head, "--"));
            String[] paths = names.split("\u0000");
            for (int i = 0; !names.isEmpty() && i < paths.length; i += 2) {
                String status = paths[i];
                String name = paths[i + 1];
                boolean pom = name.equals("pom.xml") || name.endsWith("/pom.xml");
                Rule policy = BuildChanges.forFile(name);
                if (!pom && policy == null) {
                    continue;
                }
                if (!List.of("A", "M", "D").contains(status)) {
                    throw new IOException("POMの変更種別を比較できません: " + status + " " + name);
                }
                if (policy != null) {
                    String before = status.equals("A") ? null : treeFile(root, from, name);
                    String after = status.equals("D") ? null : treeFile(root, head, name);
                    findings.get(policy).add(BuildChanges.fileChange(policy, name, before, after));
                    continue;
                }
                byte[] before = status.equals("A") ? null : blob(root, from, name);
                byte[] after = status.equals("D") ? null : blob(root, head, name);
                Map<Rule, List<CheckResult.Finding>> build = BuildChanges.pomChanges(name, before, after);
                build.forEach((rule, changes) -> findings.get(rule).addAll(changes));
                try {
                    PomDependencies oldPom = before == null ? PomDependencies.absent() : PomDependencies.read(before);
                    PomDependencies newPom = after == null ? PomDependencies.absent() : PomDependencies.read(after);
                    Optional<CheckResult.Finding> context = oldPom.contextChange(name, newPom);
                    context.ifPresent(finding -> findings.get(DependencyRules.BUILD_CHANGE).add(finding));
                    findings.get(DependencyRules.DIRECT_DEPENDENCIES)
                            .addAll(oldPom.changesTo(name, newPom, context.isPresent()));
                } catch (Exception failure) {
                    if (directError == null) {
                        directError = failure.toString();
                    }
                }
            }
            String error = directError;
            results = DependencyRules.DIFF.stream().map(rule ->
                    error != null && rule.equals(DependencyRules.DIRECT_DEPENDENCIES) ? CheckResult.error(rule, error)
                            : CheckResult.completed(rule, findings.get(rule))).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            results = errors("Gitの実行が中断されました");
        } catch (Exception e) {
            results = errors(e.toString());
        }
        Approvals.Scope scope = new Approvals.Scope(".", approvals);
        Reports.finish(report.toPath(),
                results, inputs, () -> scope, getLog());
    }

    private static List<CheckResult> errors(String message) {
        return DependencyRules.DIFF.stream().map(rule -> CheckResult.error(rule, message)).toList();
    }

    private static Approvals approvalsAt(Path root, String sha) throws IOException, InterruptedException {
        String parent = string(git(root, "ls-tree", sha, "--", ".harness"));
        if (parent.isEmpty()) {
            return Approvals.EMPTY;
        }
        if (!parent.startsWith("040000 tree ")) {
            throw new IOException(".harnessにはGitディレクトリが必要です");
        }
        if (string(git(root, "ls-tree", sha, "--", Approvals.FILE)).isEmpty()) {
            return Approvals.EMPTY;
        }
        return Approvals.read(new ByteArrayInputStream(blob(root, sha, Approvals.FILE)));
    }

    private static byte[] blob(Path root, String sha, String name) throws IOException, InterruptedException {
        treeFile(root, sha, name);
        return git(root, "show", sha + ":" + name);
    }

    private static String treeFile(Path root, String sha, String name) throws IOException, InterruptedException {
        String entry = string(git(root, "--literal-pathspecs", "ls-tree", sha, "--", name));
        if (!entry.startsWith("100644 blob ") && !entry.startsWith("100755 blob ")) {
            throw new IOException("通常ファイルが必要です: " + name);
        }
        return entry.substring(0, entry.indexOf('\t'));
    }

    private static byte[] git(Path root, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git", "--no-replace-objects", "-C", root.toString()));
        command.addAll(Arrays.asList(args));
        Process process = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (InputStream stream = process.getInputStream()) {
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
