package com.mdalog.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The MCP spec's DNS-rebinding countermeasure, applied in front of the MCP endpoint. Without it any
 * page a browser loads could POST to {@code http://127.0.0.1:3737/mcp}, directly or through a
 * hostname that resolves to 127.0.0.1.
 *
 * <ul>
 *   <li>No {@code Origin} header: allowed (non-browser clients send none).
 *   <li>A loopback {@code Origin} ({@code localhost}, {@code 127.0.0.0/8}, {@code ::1}) over
 *       http/https: allowed.
 *   <li>Any other {@code Origin}, including {@code "null"}: 403 unless listed in
 *       {@code mdalog.mcp.allowed-origins}.
 *   <li>The {@code Host} header must be a loopback name or the host of an allowed origin, which
 *       stops {@code evil.example} resolving to 127.0.0.1.
 * </ul>
 */
public class OriginGuard extends HttpFilter {

    private static final Logger log = LoggerFactory.getLogger(OriginGuard.class);

    /** Refusal wording; {@code %s} is the offending header value. */
    public static final String REFUSAL =
            "mdalog-mcp: refusing a request from %s. The MCP endpoint is bound to 127.0.0.1 and "
                    + "accepts only loopback origins (the MCP spec's DNS-rebinding countermeasure); there is "
                    + "no CORS and no auth behind it. Add the origin to mdalog.mcp.allowed-origins if it is "
                    + "genuinely yours.";

    private static final Set<String> LOOPBACK_NAMES = Set.of("localhost", "127.0.0.1", "::1", "[::1]", "0:0:0:0:0:0:0:1");

    /** Normalised {@code scheme://host[:port]} values that are allowed besides loopback. */
    private final Set<String> allowedOrigins;
    /** The {@code host[:port]} authorities those origins carry, allowed in {@code Host}. */
    private final Set<String> allowedHosts;

    public OriginGuard(List<String> allowedOrigins) {
        Set<String> origins = new LinkedHashSet<>();
        Set<String> hosts = new LinkedHashSet<>();
        for (String raw : allowedOrigins) {
            String origin = normalise(raw);
            if (origin.isEmpty()) {
                continue;
            }
            origins.add(origin);
            authorityOf(origin).ifPresent(hosts::add);
        }
        this.allowedOrigins = Set.copyOf(origins);
        this.allowedHosts = Set.copyOf(hosts);
    }

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String origin = request.getHeader("Origin");
        String host = request.getHeader("Host");
        if (!originAllowed(origin, allowedOrigins)) {
            reject(response, "Origin " + origin);
            return;
        }
        if (!hostAllowed(host, allowedHosts)) {
            reject(response, "Host " + host);
            return;
        }
        chain.doFilter(request, response);
    }

    private void reject(HttpServletResponse response, String what) throws IOException {
        String message = REFUSAL.formatted(what);
        log.warn("[mcp] {}", message);
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType("application/json");
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"error\":{\"code\":\"forbidden\",\"message\":"
                + quote(message) + "}}");
    }

    /** A missing origin passes (non-browser client); loopback passes; anything else must be listed. */
    static boolean originAllowed(String origin, Set<String> allowed) {
        if (origin == null || origin.isBlank()) {
            return true;
        }
        String normalised = normalise(origin);
        if (allowed.contains(normalised)) {
            return true;
        }
        URI uri;
        try {
            uri = new URI(normalised);
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) {
            return false;
        }
        return isLoopbackName(uri.getHost());
    }

    /** The Host the client dialled: loopback, or the authority of an allowed origin. */
    static boolean hostAllowed(String host, Set<String> allowedHosts) {
        if (host == null || host.isBlank()) {
            // HTTP/1.1 requires Host; a request without one cannot have been aimed at a name.
            return true;
        }
        String authority = host.strip().toLowerCase(Locale.ROOT);
        if (allowedHosts.contains(authority)) {
            return true;
        }
        return isLoopbackName(hostOf(authority));
    }

    /** {@code host[:port]} to {@code host}, keeping a bracketed IPv6 literal intact. */
    private static String hostOf(String authority) {
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            return close < 0 ? authority : authority.substring(0, close + 1);
        }
        int colon = authority.indexOf(':');
        return colon < 0 ? authority : authority.substring(0, colon);
    }

    private static boolean isLoopbackName(String host) {
        if (host == null || host.isEmpty()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (LOOPBACK_NAMES.contains(h)) {
            return true;
        }
        // The whole 127.0.0.0/8 block is loopback, and no DNS name looks like one.
        return h.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
    }

    private static java.util.Optional<String> authorityOf(String origin) {
        try {
            URI uri = new URI(origin);
            if (uri.getHost() == null) {
                return java.util.Optional.empty();
            }
            String authority = uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
            return java.util.Optional.of(authority.toLowerCase(Locale.ROOT));
        } catch (URISyntaxException e) {
            return java.util.Optional.empty();
        }
    }

    private static String normalise(String value) {
        String v = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        return v;
    }

    private static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
