package io.github.netakiryosuke.harness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class SqlRuntimeTest {
    @TempDir
    Path temporary;

    @Test
    void matchesTheUpstreamPlatforms() throws Exception {
        assertEquals("x86_64-unknown-linux-gnu", SqlRuntime.platform("Linux", "amd64"));
        assertEquals("aarch64-apple-darwin", SqlRuntime.platform("Mac OS X", "aarch64"));
        assertEquals("x86_64-pc-windows-msvc", SqlRuntime.platform("Windows 11", "AMD64"));
        assertThrows(IOException.class, () -> SqlRuntime.platform("Linux", "riscv64"));
    }

    @Test
    void rejectsADownloadWithDifferentBytes() throws Exception {
        String checksumOfAbc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        Path archive = Files.writeString(temporary.resolve("python.tar.gz"), "abc");
        SqlRuntime.verifyArchive(archive, checksumOfAbc);
        Files.writeString(archive, "altered");
        assertThrows(IOException.class, () -> SqlRuntime.verifyArchive(archive, checksumOfAbc));
    }
}
