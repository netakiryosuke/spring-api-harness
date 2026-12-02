package io.github.netakiryosuke.harness;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.Locale;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** ゴールの実行中だけモジュールのビルド領域に専用のSQL解析器を展開する。 */
final class SqlRuntime implements AutoCloseable {
    private final String executable;
    private final Path directory;

    private SqlRuntime(String executable, Path directory) {
        this.executable = executable;
        this.directory = directory;
    }

    static SqlRuntime external(String python) {
        return new SqlRuntime(python, null);
    }

    static String classifier(String os, String architecture) throws IOException {
        String name = os.toLowerCase(Locale.ROOT);
        String platform;
        if (name.startsWith("windows")) {
            platform = "windows";
        } else if (name.equals("linux")) {
            platform = "linux";
        } else if (name.equals("mac os x") || name.equals("darwin")) {
            platform = "macos";
        } else {
            throw new IOException("SQL解析器の未対応OS: " + os);
        }
        String cpu = switch (architecture.toLowerCase(Locale.ROOT)) {
            case "amd64", "x86_64" -> "x86_64";
            case "aarch64", "arm64" -> "aarch64";
            default -> throw new IOException("SQL解析器の未対応CPU: " + architecture);
        };
        return "sqlfluff-" + platform + "-" + cpu;
    }

    static SqlRuntime extract(Path archive, Path build, boolean windows) throws IOException {
        Path parent = Files.createDirectories(build.toAbsolutePath().resolve(Reports.DIRECTORY));
        Path root = Files.createTempDirectory(parent, "sql-runtime-");
        Path launcher = root.resolve(windows ? "harness-sql.exe" : "harness-sql");
        SqlRuntime runtime = new SqlRuntime(launcher.toString(), root);
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                Path output = root.resolve(entry.getName()).normalize();
                if (!output.startsWith(root) || output.equals(root)) {
                    throw new IOException("SQL解析器のZIPに不正なパスがあります");
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(output);
                } else {
                    Files.createDirectories(output.getParent());
                    try (InputStream input = zip.getInputStream(entry)) {
                        Files.copy(input, output);
                    }
                }
            }
            if (!Files.isRegularFile(launcher) || (!windows && !launcher.toFile().setExecutable(true, true))) {
                throw new IOException("SQL解析器を実行できません: " + launcher);
            }
            return runtime;
        } catch (IOException | RuntimeException e) {
            try {
                runtime.close();
            } catch (IOException cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    <T> T run(Class<T> type, String source, String content, String... options) throws IOException, InterruptedException {
        return ResourceAnalyzer.run(type, source, content, executable, directory == null ? "sql.py" : null, options);
    }

    @Override
    public void close() throws IOException {
        if (directory != null) {
            try (Stream<Path> paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(path);
                }
            }
        }
    }
}
