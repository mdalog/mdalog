package com.mdalog.cli;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import picocli.CommandLine.IVersionProvider;

/**
 * Reads the version picocli prints for {@code --version} from {@code mdalog-version.properties}, a
 * classpath resource filtered at build time to {@code ${project.version}}. Falls back to
 * {@code "unknown"} when the resource is absent or unreadable.
 */
public final class MdalogVersionProvider implements IVersionProvider {

    @Override
    public String[] getVersion() {
        return new String[] {"mdalog " + readVersion()};
    }

    private static String readVersion() {
        try (InputStream in = MdalogVersionProvider.class.getResourceAsStream("/mdalog-version.properties")) {
            if (in == null) {
                return "unknown";
            }
            Properties props = new Properties();
            props.load(in);
            String version = props.getProperty("version");
            return (version == null || version.isBlank()) ? "unknown" : version;
        } catch (IOException e) {
            return "unknown";
        }
    }
}
