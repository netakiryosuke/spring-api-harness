package io.github.netakiryosuke.harness;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** SQL検査に必要なPythonとSQLFluffを、利用側のビルドディレクトリに用意する。 */
record SqlRuntime(String executable) {
    private static final String MANIFEST = "sql-python.properties";
    private static final String REQUIREMENTS = "sql-requirements.lock";
    private static final String READY = ".ready";
    private static final int CACHE_KEY_BYTES = 16;
    private static final Duration TIMEOUT = Duration.ofMinutes(3);

    static String platform(String os, String arch) throws IOException {
        String name = os.toLowerCase(Locale.ROOT);
        String cpu = arch.toLowerCase(Locale.ROOT);
        if (cpu.equals("amd64") || cpu.equals("x86_64")) {
            if (name.equals("linux")) {
                return "x86_64-unknown-linux-gnu";
            }
            if (name.startsWith("windows")) {
                return "x86_64-pc-windows-msvc";
            }
        }
        if ((cpu.equals("aarch64") || cpu.equals("arm64")) && (name.equals("mac os x") || name.equals("darwin"))) {
            return "aarch64-apple-darwin";
        }
        throw new IOException("SQLランタイムの自動取得に未対応: " + os + " / " + arch + "。harness.pythonを指定してください");
    }

    static SqlRuntime prepare(Path build, boolean offline) throws IOException, InterruptedException {
        String platform = platform(System.getProperty("os.name"), System.getProperty("os.arch"));
        boolean windows = platform.endsWith("windows-msvc");
        Properties manifest = new Properties();
        try (InputStream input = resource(MANIFEST)) {
            manifest.load(input);
        }
        String checksum = manifest.getProperty(platform);
        String release = manifest.getProperty("release");
        String version = manifest.getProperty("version");
        URI origin = URI.create("https://github.com/astral-sh/python-build-standalone/releases/download/" + release
                + "/cpython-" + version + "%2B" + release + "-" + platform + "-install_only_stripped.tar.gz");
        byte[] requirements;
        try (InputStream input = resource(REQUIREMENTS)) {
            requirements = input.readAllBytes();
        }
        MessageDigest key = sha256();
        key.update(checksum.getBytes(StandardCharsets.UTF_8));
        // Python packages contain deeply nested paths on Windows.
        String fingerprint = HexFormat.of().formatHex(key.digest(requirements), 0, CACHE_KEY_BYTES);
        Path parent = build.toAbsolutePath().resolve(Reports.DIRECTORY).resolve("sql-runtime");
        Path cached = parent.resolve(fingerprint);
        Path python = cached.resolve(windows ? "python/python.exe" : "python/bin/python3");
        if (!ready(cached, python)) {
            if (offline) {
                throw new IOException("オフラインでSQLランタイムを取得できません。初回はオンラインで実行するか、harness.pythonを指定してください");
            }
            Files.createDirectories(parent);
            install(parent, cached, python, origin, checksum, requirements, windows);
        }
        return new SqlRuntime(python.toString());
    }

    <T> T run(Class<T> type, String source, String content, String... options) throws IOException, InterruptedException {
        return ResourceAnalyzer.run(type, source, content, executable, "sql.py", options);
    }

    private static void install(Path parent, Path cached, Path python, URI origin, String checksum,
                                byte[] requirements, boolean windows) throws IOException, InterruptedException {
        Path staging = Files.createTempDirectory(parent, "setup-");
        try {
            Path archive = staging.resolve("python.tar.gz");
            HttpRequest request = HttpRequest.newBuilder(origin).timeout(TIMEOUT).build();
            try (HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NORMAL).build()) {
                HttpResponse<Path> response = http.send(request, HttpResponse.BodyHandlers.ofFile(archive));
                if (response.statusCode() != 200) {
                    throw new IOException("Pythonの取得に失敗しました (HTTP " + response.statusCode() + "): " + origin);
                }
            }
            verifyArchive(archive, checksum);
            execute(staging, windows, List.of("tar", "-xzf", archive.toString()), "Pythonの展開");
            Files.delete(archive);
            Path lock = Files.write(staging.resolve(REQUIREMENTS), requirements);
            Path stagedPython = staging.resolve(cached.relativize(python));
            execute(staging, windows, List.of(stagedPython.toString(), "-I", "-B", "-X", "utf8", "-m", "pip", "--isolated",
                    "--disable-pip-version-check", "install", "--no-input", "--no-cache-dir", "--no-compile",
                    "--no-user", "--index-url", "https://pypi.org/simple", "--only-binary", ":all:",
                    "--require-hashes", "-r", lock.toString()), "SQLFluffの導入");
            Files.createFile(staging.resolve(READY));
            try {
                try {
                    Files.move(staging, cached, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(staging, cached);
                }
            } catch (IOException e) {
                if (!ready(cached, python)) {
                    throw e;
                }
            }
        } finally {
            if (Files.exists(staging)) {
                try (Stream<Path> paths = Files.walk(staging)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                        Files.delete(path);
                    }
                }
            }
        }
    }

    private static boolean ready(Path root, Path python) {
        return Files.isRegularFile(root.resolve(READY)) && Files.isRegularFile(python);
    }

    private static void execute(Path dir, boolean windows, List<String> command, String operation)
            throws IOException, InterruptedException {
        Path log = dir.resolve("setup.log");
        ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile())
                .redirectErrorStream(true).redirectOutput(log.toFile());
        builder.environment().remove("TAR_OPTIONS");
        builder.environment().put("PIP_CONFIG_FILE", windows ? "NUL" : "/dev/null");
        Process process = builder.start();
        try {
            if (!process.waitFor(TIMEOUT.toSeconds(), TimeUnit.SECONDS)) {
                throw new IOException(operation + "がタイムアウトしました");
            }
            if (process.exitValue() != 0) {
                throw new IOException(operation + "に失敗しました: " + new String(Files.readAllBytes(log), StandardCharsets.UTF_8).strip());
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor();
            }
        }
        Files.delete(log);
    }

    static void verifyArchive(Path archive, String checksum) throws IOException {
        MessageDigest hash = sha256();
        try (DigestInputStream stream = new DigestInputStream(Files.newInputStream(archive), hash)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        if (!HexFormat.of().formatHex(hash.digest()).equals(checksum)) {
            throw new IOException("PythonアーカイブのSHA-256が一致しません");
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static InputStream resource(String name) throws IOException {
        InputStream stream = SqlRuntime.class.getResourceAsStream(name);
        if (stream == null) {
            throw new IOException("SQLランタイムの定義が見つかりません: " + name);
        }
        return stream;
    }
}
