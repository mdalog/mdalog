package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.store.GraphStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;

/**
 * The whole server over the Streamable-HTTP transport on a random loopback port: initialize, the
 * tool listing, and {@code tools/call} round trips.
 */
@SpringBootTest(classes = MdalogMcpApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"mdalog.mcp.dump-enabled=false", "spring.main.banner-mode=off"})
class McpTransportIntegrationTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    static Path repo;

    @BeforeAll
    static void fixture() throws Exception {
        repo = Files.createTempDirectory("mdalog-mcp-transport");
        Fixture.repo(repo);
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("mdalog.mcp.repo-root", () -> repo.toString());
    }

    @LocalServerPort
    int port;

    @Autowired
    GraphStore store;

    private final RestTemplate rest = new RestTemplate();
    private String sessionId;
    private int nextId = 1;

    @Test
    void theSevenOpsAreServedOverStreamableHttpOnLoopback() throws Exception {
        String base = "http://127.0.0.1:" + port + "/mcp";
        assertTrue(port > 0, "the server bound a real port");

        JsonNode init = rpc(base, "initialize", Map.of(
                "protocolVersion", "2024-11-05",
                "capabilities", Map.of(),
                "clientInfo", Map.of("name", "mdalog-mcp-test", "version", "0.1.0")));
        assertEquals("mdalog-mcp", init.path("result").path("serverInfo").path("name").asText());
        notify(base, "notifications/initialized", Map.of());

        JsonNode tools = rpc(base, "tools/list", Map.of()).path("result").path("tools");
        List<String> names = new ArrayList<>();
        tools.forEach(t -> names.add(t.path("name").asText()));
        assertTrue(names.containsAll(List.of("entries.query", "entries.fold", "entries.occurrences", "entries.referenced_in",
                "entries.add", "entries.commit_bundle", "entries.ask", "entries.ask.complete")), names.toString());

        JsonNode queryTool = null;
        for (JsonNode t : tools) {
            if ("entries.query".equals(t.path("name").asText())) {
                queryTool = t;
            }
        }
        assertNotNull(queryTool);
        // The tool's input schema is the contract's argument schema.
        assertTrue(queryTool.path("inputSchema").path("properties").has("subcommand"));
        assertTrue(queryTool.path("inputSchema").path("properties").has("name"));

        JsonNode called = rpc(base, "tools/call", Map.of(
                "name", "entries.query",
                "arguments", Map.of("subcommand", "by-id", "id", "D-01")));
        JsonNode result = called.path("result");
        assertFalse(result.path("isError").asBoolean(false), result.toString());
        JsonNode payload = MAPPER.readTree(result.path("content").get(0).path("text").asText());
        assertEquals("D-01", payload.path("id").asText());

        // A domain failure is an isError result with the error code.
        JsonNode bad = rpc(base, "tools/call", Map.of(
                "name", "entries.fold", "arguments", Map.of("root", "not-a-entry-id")));
        assertTrue(bad.path("result").path("isError").asBoolean(false), bad.toString());
        JsonNode error = MAPPER.readTree(bad.path("result").path("content").get(0).path("text").asText());
        assertEquals("invalid_args", error.path("error").path("code").asText());

        // The first load dumped the index.
        assertTrue(Files.isRegularFile(store.indexFile()), store.indexFile().toString());
    }

    private JsonNode rpc(String url, String method, Map<String, Object> params) throws IOException {
        Map<String, Object> body = Map.of("jsonrpc", "2.0", "id", nextId++, "method", method, "params", params);
        ResponseEntity<String> response = post(url, body);
        String text = response.getBody();
        assertNotNull(text, method + " returned no body");
        String sid = response.getHeaders().getFirst("Mcp-Session-Id");
        if (sid != null) {
            sessionId = sid;
        }
        return MAPPER.readTree(unwrap(text));
    }

    private void notify(String url, String method, Map<String, Object> params) {
        post(url, Map.of("jsonrpc", "2.0", "method", method, "params", params));
    }

    private ResponseEntity<String> post(String url, Map<String, Object> body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.ACCEPT, "application/json, text/event-stream");
        if (sessionId != null) {
            headers.set("Mcp-Session-Id", sessionId);
        }
        return rest.postForEntity(url, new HttpEntity<>(body, headers), String.class);
    }

    /** A Streamable-HTTP reply is either bare JSON or one SSE frame; take the JSON either way. */
    private static String unwrap(String body) {
        if (body.stripLeading().startsWith("{")) {
            return body;
        }
        for (String line : body.split("\n")) {
            if (line.startsWith("data:")) {
                return line.substring("data:".length()).strip();
            }
        }
        return body;
    }
}
