package io.github.netakiryosuke.harness;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

class SqlRuntimeTest {
    private static final String CHECKSUM_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @TempDir
    Path temporary;

    @Test
    void matchesTheUpstreamPlatforms() throws Exception {
        Assertions.assertEquals("x86_64-unknown-linux-gnu", SqlRuntime.platform("Linux", "amd64"));
        Assertions.assertEquals("aarch64-apple-darwin", SqlRuntime.platform("Mac OS X", "aarch64"));
        Assertions.assertEquals("x86_64-pc-windows-msvc", SqlRuntime.platform("Windows 11", "AMD64"));
        Assertions.assertThrows(IOException.class, () -> SqlRuntime.platform("Linux", "riscv64"));
    }

    @Test
    void rejectsADownloadWithDifferentBytes() throws Exception {
        Path archive = Files.writeString(temporary.resolve("python.tar.gz"), "abc");
        SqlRuntime.verifyArchive(archive, CHECKSUM_OF_ABC);
        Files.writeString(archive, "altered");
        Assertions.assertThrows(IOException.class, () -> SqlRuntime.verifyArchive(archive, CHECKSUM_OF_ABC));
    }

    @Test
    void timeoutAlsoAppliesToTheResponseBody() throws Exception {
        Path archive = temporary.resolve("python.tar.gz");
        CountDownLatch finishResponse = new CountDownLatch(1);
        HttpServer server = serve(exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, 2);
                exchange.getResponseBody().write('a');
                exchange.getResponseBody().flush();
                if (!finishResponse.await(8, TimeUnit.SECONDS)) {
                    exchange.getResponseBody().write('b');
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            Assertions.assertThrows(HttpTimeoutException.class, () -> SqlRuntime.download(origin(server), archive, Duration.ofSeconds(2)));
            Assertions.assertEquals("a", Files.readString(archive));
            // After cancellation, Windows must allow the partially written file to be removed.
            Files.delete(archive);
        } finally {
            finishResponse.countDown();
            server.stop(0);
        }
    }

    @Test
    void failedInstallLeavesExistingReportsAndCachesInPlace() throws Exception {
        Path report = Files.writeString(temporary.resolve("sql.sarif"), "previous result");
        Path runtimes = Files.createDirectory(temporary.resolve("sql-runtime"));
        Path completed = Files.createDirectory(runtimes.resolve("previous-runtime"));
        Path marker = Files.writeString(completed.resolve(".ready"), "previous runtime");
        Path previousPython = Files.createFile(completed.resolve("python"));
        Path cached = runtimes.resolve("new-runtime");
        HttpServer server = serve(exchange -> {
            try (exchange) {
                byte[] body = "altered".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        try {
            IOException failure = Assertions.assertThrows(IOException.class,
                    () -> SqlRuntime.install(cached, cached.resolve("python"), origin(server), CHECKSUM_OF_ABC, new byte[0], false));
            Assertions.assertTrue(failure.getMessage().contains("SHA-256"));
        } finally {
            server.stop(0);
        }
        Assertions.assertEquals("previous result", Files.readString(report));
        Assertions.assertEquals("previous runtime", Files.readString(marker));
        Assertions.assertTrue(Files.isRegularFile(previousPython));
        try (Stream<Path> entries = Files.list(runtimes)) {
            Assertions.assertEquals(List.of(completed), entries.toList());
        }
    }

    @Test
    void replacesOnlyAnIncompleteCache() throws Exception {
        Path cached = Files.createDirectory(temporary.resolve("cache"));
        Path python = cached.resolve("python");
        Files.createFile(cached.resolve(".ready"));
        Path first = Files.createDirectory(temporary.resolve("setup-first"));
        Files.createFile(first.resolve(".ready"));
        Files.writeString(first.resolve("python"), "first installation");
        SqlRuntime.publish(first, cached, python);
        Assertions.assertEquals("first installation", Files.readString(python));

        Path second = Files.createDirectory(temporary.resolve("setup-second"));
        Files.createFile(second.resolve(".ready"));
        Files.writeString(second.resolve("python"), "second installation");
        SqlRuntime.publish(second, cached, python);
        Assertions.assertEquals("first installation", Files.readString(python));
        Assertions.assertTrue(Files.isRegularFile(cached.resolve(".ready")));
    }

    private static HttpServer serve(HttpHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/archive", handler);
        server.start();
        return server;
    }

    private static URI origin(HttpServer server) {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/archive");
    }
}
