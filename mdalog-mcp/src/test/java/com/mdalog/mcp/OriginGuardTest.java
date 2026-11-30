package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The DNS-rebinding guard in front of {@code POST /mcp}, over the real transport, plus the
 * {@link LoopbackBindGuard} at an actual boot.
 */
@SpringBootTest(classes = MdalogMcpApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mdalog.mcp.dump-enabled=false", "mdalog.mcp.watcher-enabled=false",
                "spring.main.banner-mode=off", "mdalog.mcp.allowed-origins=https://entries.example"})
class OriginGuardTest {

    static Path repo;

    @BeforeAll
    static void fixture() throws Exception {
        repo = Files.createTempDirectory("mdalog-mcp-origin");
        Fixture.repo(repo);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("mdalog.mcp.repo-root", () -> repo.toString());
    }

    @LocalServerPort
    int port;

    @Test
    void theDecisionTableIsLoopbackOrListedOrNothing() {
        Set<String> allowed = Set.of("https://entries.example");
        // A non-browser client sends no Origin.
        assertTrue(OriginGuard.originAllowed(null, Set.of()));
        assertTrue(OriginGuard.originAllowed("  ", Set.of()));
        for (String ok : List.of("http://localhost:3737", "http://127.0.0.1:3737", "https://127.0.0.1",
                "http://[::1]:3737", "http://127.8.9.10:1234", "HTTP://LocalHost:3737/")) {
            assertTrue(OriginGuard.originAllowed(ok, Set.of()), ok);
        }
        for (String no : List.of("http://evil.example", "https://entries.example.evil.test", "null",
                "file://", "chrome-extension://abcdef", "http://127.0.0.1.evil.test")) {
            assertFalse(OriginGuard.originAllowed(no, Set.of()), no);
        }
        // Other origins pass only when configured verbatim.
        assertTrue(OriginGuard.originAllowed("https://entries.example", allowed));
        assertFalse(OriginGuard.originAllowed("http://entries.example", allowed), "scheme is part of an origin");

        // A name that resolves to 127.0.0.1 still arrives as itself in Host.
        assertTrue(OriginGuard.hostAllowed("127.0.0.1:3737", Set.of()));
        assertTrue(OriginGuard.hostAllowed("localhost:3737", Set.of()));
        assertTrue(OriginGuard.hostAllowed("[::1]:3737", Set.of()));
        assertFalse(OriginGuard.hostAllowed("rebind.example:3737", Set.of()));
        assertTrue(OriginGuard.hostAllowed("entries.example", Set.of("entries.example")));
    }

    @Test
    void aBrowserOriginIsRefusedAndALoopbackOneIsNot() throws Exception {
        // No Origin (CLI, agent, curl): served.
        assertNotForbidden(post(null, null));
        // Loopback origins: served.
        assertNotForbidden(post("http://localhost:" + port, null));
        assertNotForbidden(post("http://127.0.0.1:" + port, null));
        // The configured extra origin: served.
        assertNotForbidden(post("https://entries.example", null));

        // Any other page in a browser: 403, with the reason.
        String forged = post("https://evil.example", null);
        assertTrue(forged.startsWith("HTTP/1.1 403"), forged);
        assertTrue(forged.contains("refusing a request from Origin https://evil.example"), forged);

        // A name rebound to 127.0.0.1 reaches the socket but not the endpoint.
        String rebound = post(null, "rebind.example:" + port);
        assertTrue(rebound.startsWith("HTTP/1.1 403"), rebound);
        assertTrue(rebound.contains("refusing a request from Host rebind.example"), rebound);
    }

    /** The refusal happens at a real boot, before any socket is opened. */
    @Test
    void aNonLoopbackBindAddressRefusesToBoot() {
        // Command-line arguments, because application.yml's server.address outranks builder
        // default properties.
        String[] argv = {"--server.address=0.0.0.0", "--server.port=0",
                "--mdalog.mcp.repo-root=" + repo, "--mdalog.mcp.watcher-enabled=false",
                "--mdalog.mcp.dump-enabled=false", "--spring.main.banner-mode=off"};
        SpringApplicationBuilder app = new SpringApplicationBuilder(MdalogMcpApplication.class);
        RuntimeException e = assertThrows(RuntimeException.class, () -> app.run(argv).close());
        assertTrue(reasons(e).contains("refusing to bind 0.0.0.0"), reasons(e));
    }

    private static String reasons(Throwable t) {
        StringBuilder out = new StringBuilder();
        for (Throwable c = t; c != null; c = c.getCause()) {
            out.append(c.getMessage()).append('\n');
        }
        return out.toString();
    }

    private static void assertNotForbidden(String response) {
        assertFalse(response.startsWith("HTTP/1.1 403"), "the guard let this through: " + response);
    }

    /**
     * A bare {@code initialize} over a raw socket, because {@code HttpURLConnection} does not let
     * the test forge {@code Host}.
     */
    private String post(String origin, String host) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{"
                + "\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},"
                + "\"clientInfo\":{\"name\":\"origin-guard-test\",\"version\":\"0.1.0\"}}}";
        StringBuilder request = new StringBuilder("POST /mcp HTTP/1.1\r\n");
        request.append("Host: ").append(host == null ? "127.0.0.1:" + port : host).append("\r\n");
        request.append("Accept: application/json, text/event-stream\r\n");
        request.append("Content-Type: application/json\r\n");
        if (origin != null) {
            request.append("Origin: ").append(origin).append("\r\n");
        }
        request.append("Content-Length: ").append(body.getBytes(StandardCharsets.UTF_8).length).append("\r\n");
        request.append("Connection: close\r\n\r\n").append(body);

        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 5_000);
            socket.setSoTimeout(3_000);
            OutputStream out = socket.getOutputStream();
            out.write(request.toString().getBytes(StandardCharsets.UTF_8));
            out.flush();
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            try (InputStream in = socket.getInputStream()) {
                int n;
                while (read.size() < 64 * 1024 && (n = in.read(chunk)) >= 0) {
                    read.write(chunk, 0, n);
                }
            } catch (SocketTimeoutException e) {
                // A served request may hold the stream open; the status line is already in hand.
            }
            return read.toString(StandardCharsets.UTF_8);
        }
    }
}
