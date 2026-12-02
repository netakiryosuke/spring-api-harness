package io.github.netakiryosuke.harness;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.artifact.Artifact;
import org.eclipse.aether.artifact.DefaultArtifact;
import org.eclipse.aether.resolution.ArtifactRequest;
import org.eclipse.aether.resolution.ArtifactResolutionException;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;

/** SQLを検査するゴールでのみ、プラグインと同じ版の解析器を取得する。 */
abstract class SqlMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    protected MavenProject project;
    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    protected MavenSession session;
    @Parameter(defaultValue = "${plugin}", readonly = true, required = true)
    private PluginDescriptor plugin;
    @Inject
    private RepositorySystem repositories;
    @Parameter(property = "harness.python")
    private String python;

    final SqlRuntime openRuntime(Path build) throws IOException, ArtifactResolutionException {
        if (python != null && !python.isBlank()) {
            return SqlRuntime.external(python);
        }
        Artifact artifact = new DefaultArtifact(plugin.getGroupId(), plugin.getArtifactId(),
                SqlRuntime.classifier(System.getProperty("os.name"), System.getProperty("os.arch")), "zip",
                plugin.getVersion());
        ArtifactRequest request = new ArtifactRequest(artifact, project.getRemotePluginRepositories(), "plugin");
        Artifact resolved = repositories.resolveArtifact(session.getRepositorySession(), request).getArtifact();
        return SqlRuntime.extract(resolved.getFile().toPath(), build, artifact.getClassifier().startsWith("sqlfluff-windows-"));
    }
}
