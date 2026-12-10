package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.Rule;
import io.github.netakiryosuke.harness.rules.dependencies.BuildChanges;
import io.github.netakiryosuke.harness.rules.dependencies.DependencyRules;
import io.github.netakiryosuke.harness.rules.dependencies.PomDependencies;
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
import java.util.Set;
import java.util.TreeMap;

/** コミット間の直接依存の変更をリポジトリ単位で検査する。 */
@Mojo(name = "check-diff", aggregator = true, threadSafe = true)
public final class DiffMojo extends RuleMojo {
    @Parameter(property = "harness.base")
    private String base;
    @Parameter(property = "harness.head")
    private String head;
    @Parameter(property = "harness.repository", defaultValue = "${project.basedir}", required = true)
    private File directory;
    @Parameter(property = "harness.diffReport", defaultValue = "${project.build.directory}/spring-api-harness/diff.sarif",
            required = true)
    private File report;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        TreeMap<String, String> inputs = new TreeMap<>();
        Set<String> disabled;
        try {
            disabled = disabledRuleIds();
        } catch (IllegalArgumentException e) {
            Reports.report(report.toPath(), errors(e.toString(), Set.of()), inputs, Approvals.EMPTY, getLog());
            return;
        }
        Set<Rule> enabled = Set.copyOf(enabledRules(DependencyRules.DIFF, disabled));
        if (enabled.isEmpty()) {
            Reports.finish(report.toPath(), DependencyRules.DIFF.stream()
                    .map(rule -> CheckResult.skipped(rule, "disabledRules")).toList(), inputs,
                    () -> new Approvals.Scope(".", Approvals.EMPTY), getLog());
            return;
        }
        Map<Rule, List<CheckResult.Finding>> findings = new HashMap<>();
        enabled.forEach(rule -> findings.put(rule, new ArrayList<>()));
        boolean direct = enabled.contains(DependencyRules.DIRECT_DEPENDENCIES);
        boolean buildSettings = enabled.contains(DependencyRules.BUILD_CHANGE);
        boolean gateSettings = enabled.contains(DependencyRules.GATE_CHANGE);
        boolean scopeSettings = enabled.contains(DependencyRules.CHECK_SCOPE);
        Rule dependencyErrorRule = direct ? DependencyRules.DIRECT_DEPENDENCIES : DependencyRules.BUILD_CHANGE;
        String dependencyError = null;
        List<CheckResult> results;
        Approvals approvals = Approvals.EMPTY;
        Path root = directory.toPath();
        try {
            if (base == null || head == null) {
                throw new IllegalArgumentException("harness.baseとharness.headに完全なコミットIDを指定してください");
            }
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
                boolean checkFile = policy != null && enabled.contains(policy);
                boolean pomSettings = buildSettings || scopeSettings
                        || (gateSettings && !DependencyRules.GATE_CHANGE.equals(policy));
                boolean checkPom = pom && (direct || pomSettings);
                if (!checkFile && !checkPom) {
                    continue;
                }
                if (!List.of("A", "M", "D").contains(status)) {
                    throw new IOException("POMの変更種別を比較できません: " + status + " " + name);
                }
                if (checkFile) {
                    String before = status.equals("A") ? null : treeFile(root, from, name);
                    String after = status.equals("D") ? null : treeFile(root, head, name);
                    findings.get(policy).add(BuildChanges.fileChange(policy, name, before, after));
                }
                if (!checkPom) {
                    continue;
                }
                byte[] before = status.equals("A") ? null : blob(root, from, name);
                byte[] after = status.equals("D") ? null : blob(root, head, name);
                if (pomSettings) {
                    BuildChanges.pomChanges(name, before, after).forEach((rule, changes) -> {
                        if (enabled.contains(rule) && !rule.equals(policy)) {
                            findings.get(rule).addAll(changes);
                        }
                    });
                }
                if (!direct && !buildSettings) {
                    continue;
                }
                try {
                    PomDependencies oldPom = before == null ? PomDependencies.absent() : PomDependencies.read(before, direct);
                    PomDependencies newPom = after == null ? PomDependencies.absent() : PomDependencies.read(after, direct);
                    Optional<CheckResult.Finding> context = buildSettings ? oldPom.contextChange(name, newPom) : Optional.empty();
                    context.ifPresent(finding -> findings.get(DependencyRules.BUILD_CHANGE).add(finding));
                    if (direct) {
                        findings.get(DependencyRules.DIRECT_DEPENDENCIES)
                                .addAll(oldPom.changesTo(name, newPom, context.isPresent()));
                    }
                } catch (Exception failure) {
                    if (dependencyError == null) {
                        dependencyError = failure.toString();
                    }
                }
            }
            String error = dependencyError;
            results = DependencyRules.DIFF.stream().map(rule ->
                    !enabled.contains(rule) ? CheckResult.skipped(rule, "disabledRules")
                            : error != null && rule.equals(dependencyErrorRule) ? CheckResult.error(rule, error)
                            : CheckResult.completed(rule, findings.get(rule))).toList();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            results = errors("Gitの実行が中断されました", disabled);
        } catch (Exception e) {
            results = errors(e.toString(), disabled);
        }
        Approvals.Scope scope = new Approvals.Scope(".", approvals);
        Reports.finish(report.toPath(),
                results, inputs, () -> scope, getLog());
    }

    private static List<CheckResult> errors(String message, Set<String> disabled) {
        return DependencyRules.DIFF.stream().map(rule -> disabled.contains(rule.id())
                ? CheckResult.skipped(rule, "disabledRules") : CheckResult.error(rule, message)).toList();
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
