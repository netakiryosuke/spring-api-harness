package io.github.netakiryosuke.harness.rules.java;

import io.github.netakiryosuke.harness.rules.CheckResult;
import io.github.netakiryosuke.harness.rules.CheckResult.Status;
import io.github.netakiryosuke.harness.rules.StaticRuleSet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

class JavaResourceCheckTest {
    @TempDir Path base;

    @Test
    void reportsFileResourcesConsumedThroughDirectCalls() throws IOException {
        CheckResult result = check("""
                long count(Path path) throws IOException { return Files.lines(path).count(); }

                long filteredCount(Path path) throws IOException {
                    return (Files.lines(path).filter(line -> !line.isEmpty())).mapToInt(String::length).sum();
                }

                String read(Path path) throws IOException { return Files.newBufferedReader(path).readLine(); }

                void discard(Path path) throws IOException { Files.list(path); }

                long inMemory(Path path) { return OtherFiles.lines(path).count(); }

                static class OtherFiles {
                    static Stream<String> lines(Path path) { return Stream.of(path.toString()); }
                }
                """);

        assertFindings(result, Set.of("count", "filteredCount", "read", "discard"));
    }

    @Test
    void reportsEachLocalOrDirectAcquisitionOnce() throws IOException {
        CheckResult result = check("""
                long assigned(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    return lines.count();
                }

                long assignedPipeline(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path).filter(line -> !line.isEmpty());
                    return lines.count();
                }

                long assignedCount(Path path) throws IOException {
                    long count = Files.lines(path).count();
                    return count;
                }
                """);

        assertFindings(result, Set.of("assigned", "assignedPipeline", "assignedCount"));
    }

    @Test
    void reportsTheReaderWhenOnlyItsStreamIsConsumedOrClosed() throws IOException {
        CheckResult result = check("""
                long count(Path path) throws IOException {
                    return Files.newBufferedReader(path).lines().count();
                }

                void closeStream(Path path) throws IOException {
                    Files.newBufferedReader(path).lines().close();
                }

                Stream<String> handOffStream(Path path) throws IOException {
                    return Files.newBufferedReader(path).lines();
                }

                long tryStream(Path path) throws IOException {
                    try (Stream<String> lines = Files.newBufferedReader(path).lines()) {
                        return lines.count();
                    }
                }
                """);

        assertFindings(result, Set.of("count", "closeStream", "handOffStream", "tryStream"));
    }

    @Test
    void reportsReturnsThatBypassReleaseButAllowsFinallyAndOwnershipTransfer() throws IOException {
        CheckResult result = check("""
                String leak(Path path, boolean skip) throws IOException {
                    if (path == null) return null;
                    BufferedReader reader = Files.newBufferedReader(path);
                    if (skip) return null;
                    try (reader) { return reader.readLine(); }
                }
                void nested(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    if (skip) { if (path.isAbsolute()) return; }
                    lines.close();
                }
                String safe(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    try { if (skip) return null; return reader.readLine(); }
                    finally { reader.close(); }
                }
                void skippedCleanup(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    try { reader.readLine(); }
                    finally { if (skip) return; reader.close(); }
                }
                void alreadyClosed(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    try { reader.close(); }
                    finally { if (skip) return; }
                }
                void closed(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    if (skip) { reader.close(); return; }
                    try (reader) { reader.readLine(); }
                }
                Stream<String> transfer(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    if (!skip) return lines.map(String::trim);
                    lines.close();
                    return Stream.empty();
                }
                void separateScopes(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    Runnable callback = () -> { return; };
                    class Inner { void exit() { return; } }
                    lines.close();
                }
                """);
        assertFindings(result, Set.of("leak", "nested", "skippedCleanup"));
    }

    @Test
    void distinguishesAClosedResourceFromAReturnOverriddenByFinally() throws IOException {
        CheckResult result = check("""
                Stream<String> overridden(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    try { return lines; }
                    finally { if (skip) return Stream.empty(); }
                }
                Stream<String> conditional(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    try { if (skip) return lines; lines.close(); }
                    finally { return Stream.empty(); }
                }
                Stream<String> preserved(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    try { return lines; }
                    finally { if (skip) return lines.map(String::trim); }
                }
                Stream<String> released(Path path, boolean skip) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    try { return lines; }
                    finally { if (skip) { lines.close(); return Stream.empty(); } }
                }
                """);
        assertFindings(result, Set.of("overridden", "conditional"));
    }

    @Test
    void checksEarlyReturnsInsideSynchronizedBlocks() throws IOException {
        CheckResult result = check("""
                void leak(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    synchronized (this) { if (skip) return; }
                    reader.close();
                }
                void safe(Path path, boolean skip) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    synchronized (this) { if (skip) { reader.close(); return; } }
                    reader.close();
                }
                """);
        assertFindings(result, Set.of("leak"));
    }

    @Test
    void permitsClosingOrReturningAnAcquiredResourceThroughAStreamPipeline() throws IOException {
        CheckResult result = check("""
                Stream<String> handOff(Path path) throws IOException { return Files.lines(path); }

                Stream<String> handOffPipeline(Path path) throws IOException {
                    return Files.lines(path).filter(line -> !line.isEmpty()).onClose(() -> {});
                }

                Stream<String> handOffLocal(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    return lines.map(String::trim);
                }

                long tryPipeline(Path path) throws IOException {
                    try (Stream<String> lines = Files.lines(path).filter(line -> !line.isEmpty())) {
                        return lines.count();
                    }
                }

                long tryExisting(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path).filter(line -> !line.isEmpty());
                    try (lines) {
                        return lines.count();
                    }
                }

                long tryAlias(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    try (Stream<String> trimmed = lines.map(String::trim)) {
                        return trimmed.count();
                    }
                }

                void closePipeline(Path path) throws IOException {
                    Files.lines(path).mapToInt(String::length).close();
                    Files.newInputStream(path).close();
                }

                void closeLocal(Path path) throws IOException {
                    Stream<String> lines = Files.lines(path);
                    lines.mapToInt(String::length).close();
                }

                long tryReader(Path path) throws IOException {
                    try (BufferedReader reader = Files.newBufferedReader(path)) {
                        return reader.lines().count();
                    }
                }

                long tryExistingReader(Path path) throws IOException {
                    BufferedReader reader = Files.newBufferedReader(path);
                    try (reader) {
                        return reader.lines().count();
                    }
                }
                """);

        Assertions.assertEquals(Status.PASS, result.status(), result.toString());
    }

    private CheckResult check(String body) throws IOException {
        Path source = Files.writeString(base.resolve("Sample.java"), """
                import java.io.BufferedReader;
                import java.io.IOException;
                import java.nio.file.Files;
                import java.nio.file.Path;
                import java.util.stream.Stream;
                class Sample {
                """ + body + "}\n");
        StaticRuleSet.JavaInput java = new StaticRuleSet.JavaInput(StandardCharsets.UTF_8,
                List.of(new StaticRuleSet.SourceSet(List.of(source), List.of("--release", "17"))));
        StaticRuleSet.Inputs inputs = new StaticRuleSet.Inputs(base, base.resolve("classes"), List.of(base), List.of(source),
                null, () -> java);
        return JavaQualityRules.SET.evaluate(inputs, Set.of()).stream()
                .filter(item -> item.rule().equals(JavaQualityRules.CLOSE)).findFirst().orElseThrow();
    }

    private static void assertFindings(CheckResult result, Set<String> methods) {
        Assertions.assertEquals(Status.FAIL, result.status(), result.toString());
        Assertions.assertEquals(methods.size(), result.findings().size(), result.toString());
        Assertions.assertEquals(methods, result.findings().stream().map(CheckResult.Finding::target)
                .map(target -> target.substring(target.indexOf('#') + 1, target.indexOf('(')))
                .collect(Collectors.toSet()), result.toString());
        for (CheckResult.Finding finding : result.findings()) {
            Assertions.assertTrue(finding.line() > 0);
            Assertions.assertNotNull(finding.fingerprint());
        }
    }
}
