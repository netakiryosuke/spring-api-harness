package io.github.netakiryosuke.harness;

import org.apache.maven.project.MavenProject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class MavenJavaSourcesTest {
    @TempDir Path directory;

    @Test
    void resolvesCustomRootsAndExcludesGeneratedAndDuplicateSources() throws IOException {
        MavenProject project = new MavenProject();
        project.setFile(directory.resolve("pom.xml").toFile());
        project.getBuild().setDirectory("build");
        project.getBuild().setOutputDirectory("build/compiled");
        project.addCompileSourceRoot("src/main");
        project.addCompileSourceRoot("src/main/example");
        project.addCompileSourceRoot("build/generated");
        project.addCompileSourceRoot("absent");
        Path source = Files.createDirectories(directory.resolve("src/main/example"));
        Path generated = Files.createDirectories(directory.resolve("build/generated"));
        Files.createFile(generated.resolve("Generated.java"));
        Files.createFile(source.resolve("ignored.txt"));
        Path order = Files.createFile(source.resolve("Order.java"));
        Path client = Files.createFile(source.resolve("Client.java"));

        MavenJavaSources sources = new MavenJavaSources(project, null, null, null);
        Assertions.assertEquals(directory.resolve("build/compiled"), sources.output());
        Assertions.assertEquals(List.of(client, order), MavenJavaSources.files(sources.mainRoots()));
    }

    @Test
    void rejectsFilesOutsideTheModuleBeforeSendingSqlToTheAnalyzer() throws IOException {
        Path module = Files.createDirectory(directory.resolve("module")).toRealPath();
        Path outside = Files.createFile(directory.resolve("Outside.java"));
        Path inside = Files.createFile(module.resolve("Inside.java"));
        Assertions.assertEquals(List.of(inside), JavaSqlMojo.moduleSources(module, List.of(inside, inside)));
        Assertions.assertThrows(IOException.class, () -> JavaSqlMojo.moduleSources(module, List.of(inside, outside)));
    }
}
