package io.github.netakiryosuke.harness;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class ResourceAnalyzer {
    // SQLファイルとJava内SQLは、同じsql.pyが実際に実行する規約を共有する。
    static final List<Rule> SQL_RULES = List.of(Rule.KEYWORDS, Rule.ALIASES);
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final long TIMEOUT_SECONDS = 60;

    record Diagnostic(String code, int line, int column, String message, String target) {}

    static <T> T run(Class<T> resultType, String sourceName, String content, String executable, String script, String... options)
            throws IOException, InterruptedException {
        Path temporary = Files.createTempDirectory("spring-api-harness-");
        Path adapter = temporary.resolve(script);
        Path snapshot = temporary.resolve("source");
        Path output = temporary.resolve("diagnostics.json");
        Path errors = temporary.resolve("errors");
        try {
            Files.writeString(snapshot, content);
            List<String> command = new ArrayList<>();
            command.add(executable);
            try (InputStream stream = ResourceAnalyzer.class.getResourceAsStream(script)) {
                if (stream == null) {
                    throw new IOException("解析器のアダプターが見つかりません: " + script);
                }
                Files.copy(stream, adapter);
            }
            if (script.equals("sql.py")) {
                command.addAll(List.of("-I", "-B", "-X", "utf8"));
            }
            command.add(adapter.toString());
            command.add(snapshot.toString());
            command.addAll(List.of(options));
            Process process = new ProcessBuilder(command).directory(temporary.toFile())
                    .redirectOutput(output.toFile()).redirectError(errors.toFile()).start();
            try {
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IOException(sourceName + ": 解析がタイムアウトしました");
                }
                if (process.exitValue() != 0) {
                    throw new IOException(sourceName + ": " + new String(Files.readAllBytes(errors), StandardCharsets.UTF_8).strip());
                }
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly().waitFor();
                }
            }
            return JSON.readValue(output.toFile(), resultType);
        } finally {
            for (Path generated : List.of(adapter, snapshot, output, errors, temporary)) {
                Files.deleteIfExists(generated);
            }
        }
    }
}
