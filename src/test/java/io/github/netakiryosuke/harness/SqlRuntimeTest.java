package io.github.netakiryosuke.harness;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class SqlRuntimeTest {
    @TempDir
    Path temporary;

    @Test
    void matchesTheClassifiersOfNativeBuilders() throws Exception {
        assertEquals("sqlfluff-linux-x86_64", SqlRuntime.classifier("Linux", "amd64"));
        assertEquals("sqlfluff-macos-aarch64", SqlRuntime.classifier("Mac OS X", "aarch64"));
        assertEquals("sqlfluff-windows-x86_64", SqlRuntime.classifier("Windows 11", "AMD64"));
        assertThrows(IOException.class, () -> SqlRuntime.classifier("Linux", "riscv64"));
    }

    @Test
    void failedExtractionCleansOnlyItsOwnDirectory() throws Exception {
        Path reports = Files.createDirectory(temporary.resolve(Reports.DIRECTORY));
        Path previousReport = Files.writeString(reports.resolve("sql.sarif"), "previous report");
        Path archive = temporary.resolve("incomplete.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("_internal/module"));
            zip.write(1);
            zip.closeEntry();
        }
        assertThrows(IOException.class, () -> SqlRuntime.extract(archive, temporary, false));
        try (Stream<Path> files = Files.list(reports)) {
            assertEquals(List.of(previousReport), files.toList());
        }
    }
}
