package io.github.netakiryosuke.harness;

import io.github.netakiryosuke.harness.rules.sql.SqlRules;
import io.github.netakiryosuke.harness.rules.Rule;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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
            install(cached, python, origin, checksum, requirements, windows);
        }
        return new SqlRuntime(python.toString());
    }

    <T> T run(Class<T> type, String source, String content, String dialect, List<Rule> enabled, String... options)
            throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>(List.of(dialect, SqlRules.engineCodes(enabled)));
        arguments.addAll(List.of(options));
        return ResourceAnalyzer.run(type, source, content, executable, "sql.py", arguments.toArray(String[]::new));
    }

    static void install(Path cached, Path python, URI origin, String checksum, byte[] requirements, boolean windows)
            throws IOException, InterruptedException {
        Path staging = Files.createTempDirectory(cached.getParent(), "setup-");
        try (Closeable cleanup = () -> deleteTree(staging)) {
            Path archive = staging.resolve("python.tar.gz");
            download(origin, archive, TIMEOUT);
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
            publish(staging, cached, python);
        }
    }

    static void download(URI origin, Path archive, Duration timeout) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(origin).timeout(timeout).build();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(timeout)
                .followRedirects(HttpClient.Redirect.NORMAL).build()) {
            CompletableFuture<HttpResponse<Path>> response = http.sendAsync(request, HttpResponse.BodyHandlers.ofFile(archive));
            try {
                // JDK 25's request timeout ends at the headers. The future waits for the file to finish.
                int status = response.get(timeout.toNanos(), TimeUnit.NANOSECONDS).statusCode();
                if (status != 200) {
                    throw new IOException("Pythonの取得に失敗しました (HTTP " + status + "): " + origin);
                }
            } catch (TimeoutException e) {
                response.cancel(true);
                http.shutdownNow();
                throw new HttpTimeoutException("Pythonの取得がタイムアウトしました: " + origin);
            } catch (InterruptedException e) {
                response.cancel(true);
                http.shutdownNow();
                throw e;
            } catch (ExecutionException e) {
                if (e.getCause() instanceof IOException failure) {
                    throw failure;
                }
                throw new IOException("Pythonの取得に失敗しました: " + origin, e.getCause());
            }
        }
    }

    static void publish(Path staging, Path cached, Path python) throws IOException {
        Path lock = cached.resolveSibling(cached.getFileName() + ".lock");
        // Share the monitor across Maven class loaders so this JVM opens only one channel per lock file.
        String monitor = ("spring-api-harness:sql:" + lock.getParent().toRealPath().resolve(lock.getFileName())).intern();
        synchronized (monitor) {
            // Keep the lock file so separate Maven processes keep locking the same file.
            try (FileChannel channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock cacheLock = channel.lock()) {
                if (ready(cached, python)) {
                    return;
                }
                deleteTree(cached);
                try {
                    Files.move(staging, cached, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(staging, cached);
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.delete(path);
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
