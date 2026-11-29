package io.github.netakiryosuke.harness;

import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

import java.util.ArrayList;
import java.util.List;

final class JavaLanguage {
    static List<String> options(MavenProject project, boolean test) {
        String goal = test ? "testCompile" : "compile";
        Xpp3Dom config = project.getGoalConfiguration("org.apache.maven.plugins", "maven-compiler-plugin", "default-" + goal, goal);
        String release = setting(project, config, "release");
        String source = setting(project, config, "source");
        if (test) {
            String testRelease = setting(project, config, "testRelease");
            String testSource = setting(project, config, "testSource");
            release = testRelease == null ? release : testRelease;
            source = testSource == null ? source : testSource;
        }
        List<String> options = new ArrayList<>();
        if (release != null) {
            options.addAll(List.of("--release", release));
        } else if (source != null) {
            options.addAll(List.of("--source", source));
        }
        if (Boolean.parseBoolean(setting(project, config, "enablePreview"))) {
            options.add("--enable-preview");
            if (options.size() == 1) {
                options.addAll(List.of("--source", Integer.toString(Runtime.version().feature())));
            }
        }
        return options;
    }

    private static String setting(MavenProject project, Xpp3Dom config, String name) {
        Xpp3Dom child = config == null ? null : config.getChild(name);
        return child == null ? project.getProperties().getProperty("maven.compiler." + name) : child.getValue();
    }

    private JavaLanguage() {}
}
