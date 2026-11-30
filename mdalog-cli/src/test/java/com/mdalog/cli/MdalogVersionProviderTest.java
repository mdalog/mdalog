package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;
import org.junit.jupiter.api.Test;

/**
 * {@code mdalog --version} must track {@code mdalog-version.properties}, the resource
 * {@code mdalog-cli/pom.xml} filters to {@code ${project.version}} at build time, instead of a
 * hard-coded literal.
 */
class MdalogVersionProviderTest {

    @Test
    void versionFlagPrintsTheFilteredResourceVersion() throws Exception {
        String version = resourceVersion();
        // If resource filtering stops running, the resource keeps the literal placeholder and the
        // equality assertion below would pass trivially against itself.
        assertFalse(version.contains("${"), "mdalog-version.properties was not filtered: " + version);

        AddCommandTest.Run r = new AddCommandTest.Run("--version");
        assertEquals(0, r.exit, r.err);
        assertEquals("mdalog " + version + "\n", r.out);
    }

    private static String resourceVersion() throws IOException {
        try (InputStream in = MdalogVersionProvider.class.getResourceAsStream("/mdalog-version.properties")) {
            Properties props = new Properties();
            props.load(in);
            return props.getProperty("version");
        }
    }
}
