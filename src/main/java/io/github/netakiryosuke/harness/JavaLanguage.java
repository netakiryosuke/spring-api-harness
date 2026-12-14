package io.github.netakiryosuke.harness;

import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.plugin.InvalidPluginDescriptorException;
import org.apache.maven.plugin.MavenPluginManager;
import org.apache.maven.plugin.MojoNotFoundException;
import org.apache.maven.plugin.PluginDescriptorParsingException;
import org.apache.maven.plugin.PluginResolutionException;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.configuration.PlexusConfiguration;
import org.codehaus.plexus.util.xml.Xpp3Dom;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

final class JavaLanguage {
    private static final String GROUP = "org.apache.maven.plugins";
    private static final String COMPILER = "maven-compiler-plugin";

    static List<String> options(MavenProject project, MavenSession session, MavenPluginManager plugins, boolean test)
            throws IOException {
        Properties userProperties = session.getUserProperties();
        String goal = test ? "testCompile" : "compile";
        Xpp3Dom config = project.getGoalConfiguration(GROUP, COMPILER, "default-" + goal, goal);
        String release = setting(project, userProperties, config, "release");
        String source = setting(project, userProperties, config, "source");
        if (test) {
            String testRelease = setting(project, userProperties, config, "testRelease");
            String testSource = setting(project, userProperties, config, "testSource");
            release = testRelease == null ? release : testRelease;
            source = testSource == null ? source : testSource;
        }
        if (release == null && source == null) {
            PlexusConfiguration defaults = compilerDefaults(project, session, plugins, goal);
            if (defaults != null) {
                release = defaultValue(defaults, "release");
                source = defaultValue(defaults, "source");
            }
        }
        List<String> options = new ArrayList<>();
        if (release != null) {
            options.addAll(List.of("--release", release));
        } else if (source != null) {
            options.addAll(List.of("--source", source));
        }
        if (Boolean.parseBoolean(setting(project, userProperties, config, "enablePreview"))) {
            options.add("--enable-preview");
            if (options.size() == 1) {
                options.addAll(List.of("--source", Integer.toString(Runtime.version().feature())));
            }
        }
        return options;
    }

    // Mavenを動かすJDKと、compiler pluginが既定で受け付ける構文の版は異なる。
    private static PlexusConfiguration compilerDefaults(MavenProject project, MavenSession session,
                                                        MavenPluginManager plugins, String goal) throws IOException {
        Plugin compiler = project.getPlugin(GROUP + ":" + COMPILER);
        if (compiler == null) {
            return null;
        }
        try {
            return plugins.getMojoDescriptor(compiler, goal, project.getRemotePluginRepositories(),
                    session.getRepositorySession()).getMojoConfiguration();
        } catch (MojoNotFoundException | PluginResolutionException | PluginDescriptorParsingException
                 | InvalidPluginDescriptorException e) {
            throw new IOException("compiler pluginの既定のソースレベルを取得できません", e);
        }
    }

    private static String defaultValue(PlexusConfiguration defaults, String name) {
        PlexusConfiguration parameter = defaults.getChild(name, false);
        return parameter == null ? null : parameter.getAttribute("default-value");
    }

    private static String setting(MavenProject project, Properties userProperties, Xpp3Dom config, String name) {
        Xpp3Dom child = config == null ? null : config.getChild(name);
        if (child != null && child.getValue() != null) {
            return child.getValue();
        }
        String key = "maven.compiler." + name;
        return userProperties.getProperty(key, project.getProperties().getProperty(key));
    }

    private JavaLanguage() {}
}
