package com.mdalog.mcp;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.boot.web.server.ConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Binds the server to {@code 127.0.0.1} and refuses to start on any non-loopback address. The MCP
 * endpoint has no CORS and no auth. The check runs while the web-server factory is configured, so
 * it fails before a socket is opened.
 */
@Component
public class LoopbackBindGuard implements WebServerFactoryCustomizer<ConfigurableWebServerFactory> {

    public static final String LOOPBACK = "127.0.0.1";

    /** Refusal wording; {@code %s} is the offending address. */
    public static final String REFUSAL =
            "mdalog-mcp: refusing to bind %s. There is no CORS and no auth on the MCP endpoint, "
                    + "so binding to anything other than 127.0.0.1 / localhost exposes the "
                    + "mdalog + workflow-write surface to everything on that interface. "
                    + "The server binds 127.0.0.1 and refuses otherwise; set server.address=127.0.0.1 or leave it unset.";

    private final Environment environment;

    public LoopbackBindGuard(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void customize(ConfigurableWebServerFactory factory) {
        String configured = environment.getProperty("server.address", "").trim();
        factory.setAddress(check(configured));
    }

    /** The address to bind, or {@link IllegalStateException} with {@link #REFUSAL} when it is not loopback. */
    public static InetAddress check(String configured) {
        if (configured.isEmpty()) {
            return loopback();
        }
        InetAddress addr;
        try {
            addr = InetAddress.getByName(configured);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(REFUSAL.formatted(configured), e);
        }
        if (!addr.isLoopbackAddress()) {
            throw new IllegalStateException(REFUSAL.formatted(configured));
        }
        return addr;
    }

    private static InetAddress loopback() {
        try {
            return InetAddress.getByName(LOOPBACK);
        } catch (UnknownHostException e) {
            throw new IllegalStateException("no 127.0.0.1 on this host", e);
        }
    }
}
