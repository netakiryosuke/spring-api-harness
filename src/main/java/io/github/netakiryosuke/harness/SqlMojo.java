package io.github.netakiryosuke.harness;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

import java.io.IOException;
import java.nio.file.Path;

/** SQLを検査するときにだけ、指定されたPythonまたは自動取得したランタイムを使う。 */
abstract class SqlMojo extends AbstractMojo {
    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    protected MavenProject project;
    @Parameter(defaultValue = "${session}", readonly = true, required = true)
    protected MavenSession session;
    @Parameter(property = "harness.python")
    private String python;

    final SqlRuntime openRuntime(Path build) throws IOException, InterruptedException {
        if (python != null && !python.isBlank()) {
            return new SqlRuntime(python);
        }
        return SqlRuntime.prepare(build, session.getRequest().isOffline());
    }
}
