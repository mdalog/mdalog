package com.mdalog.mcp.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mdalog.core.ingest.Reranker.Candidate;
import com.mdalog.core.ingest.Reranker.Choice;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** {@link ClaudeReranker} against a loopback stand-in for {@code POST /v1/messages}. */
class ClaudeRerankerTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<Candidate> CANDIDATES = List.of(
            new Candidate("D-01", "first decision"),
            new Candidate("D-02", "second decision"));

    record Recorded(String method, String path, Map<String, List<String>> headers, JsonNode body) {
    }

    record Reply(int status, String body, Map<String, String> headers) {
        static Reply ok(String body) {
            return new Reply(200, body, Map.of());
        }
    }

    private HttpServer server;
    private final List<Recorded> requests = new ArrayList<>();
    private final Deque<Reply> replies = new ArrayDeque<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            byte[] in = exchange.getRequestBody().readAllBytes();
            synchronized (requests) {
                requests.add(new Recorded(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                        Map.copyOf(exchange.getRequestHeaders()), JSON.readTree(in)));
            }
            Reply reply = replies.isEmpty() ? new Reply(500, "{\"error\":\"no reply queued\"}", Map.of()) : replies.poll();
            reply.headers().forEach((k, v) -> exchange.getResponseHeaders().add(k, v));
            byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ClaudeReranker reranker(Optional<String> credential) {
        URI base = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
        return new ClaudeReranker(HttpClient.newHttpClient(), base, () -> credential);
    }

    private static String toolUse(String choice, String rationale) {
        return """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5","stop_reason":"tool_use",
                 "content":[{"type":"tool_use","id":"toolu_1","name":"choose_candidate",
                             "input":{"choice":"%s","rationale":"%s"}}]}""".formatted(choice, rationale);
    }

    @Test
    void sendsAForcedStrictToolCallAndReturnsTheChosenId() {
        replies.add(Reply.ok(toolUse("D-02", "it names the second decision")));

        Choice choice = reranker(Optional.of("test-key")).choose("segment text", CANDIDATES);

        assertEquals(new Choice(Optional.of("D-02"), "it names the second decision"), choice);
        assertEquals(1, requests.size());
        Recorded r = requests.get(0);
        assertEquals("POST", r.method());
        assertEquals("/v1/messages", r.path());
        assertEquals(List.of("2026-10-21"), r.headers().get("Anthropic-version"));
        assertEquals(List.of("Bearer test-key"), r.headers().get("Authorization"));

        JsonNode body = r.body();
        assertEquals("claude-opus-5", body.path("model").asText());
        assertEquals(1024, body.path("max_tokens").asInt());
        assertEquals("low", body.path("output_config").path("effort").asText());
        assertEquals("tool", body.path("tool_choice").path("type").asText());
        assertEquals("choose_candidate", body.path("tool_choice").path("name").asText());

        JsonNode tool = body.path("tools").get(0);
        assertEquals("choose_candidate", tool.path("name").asText());
        assertTrue(tool.path("strict").asBoolean());
        JsonNode schema = tool.path("input_schema");
        assertEquals("object", schema.path("type").asText());
        assertEquals(JSON.valueToTree(List.of("D-01", "D-02", "none")), schema.path("properties").path("choice").path("enum"));
        assertEquals("string", schema.path("properties").path("rationale").path("type").asText());
        assertEquals(JSON.valueToTree(List.of("choice", "rationale")), schema.path("required"));
        assertTrue(schema.path("additionalProperties").isBoolean());
        assertEquals(false, schema.path("additionalProperties").asBoolean());

        JsonNode message = body.path("messages").get(0);
        assertEquals("user", message.path("role").asText());
        String prompt = message.path("content").asText();
        assertTrue(prompt.contains("Segment:\nsegment text\n"), prompt);
        assertTrue(prompt.contains("- D-01: first decision\n- D-02: second decision"), prompt);
    }

    @Test
    void noneMeansNoCandidateFits() {
        replies.add(Reply.ok(toolUse("none", "nothing matches")));

        assertEquals(new Choice(Optional.empty(), "nothing matches"),
                reranker(Optional.of("k")).choose("segment", CANDIDATES));
    }

    @Test
    void noToolCallIsReportedWithTheStopReason() {
        replies.add(Reply.ok("""
                {"type":"message","role":"assistant","stop_reason":"refusal","content":[]}"""));

        Choice choice = reranker(Optional.of("k")).choose("segment", CANDIDATES);

        assertEquals(Optional.empty(), choice.candidateId());
        assertEquals("model returned no tool call (stop_reason=refusal)", choice.rationale());
    }

    @Test
    void noCandidatesMakesNoRequest() {
        Choice choice = reranker(Optional.of("k")).choose("segment", List.of());

        assertEquals(new Choice(Optional.empty(), "no candidates offered"), choice);
        assertEquals(0, requests.size());
    }

    @Test
    void retriesAnOverloadedApiAndThenSucceeds() {
        replies.add(new Reply(529, "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\"}}", Map.of("retry-after", "0")));
        replies.add(Reply.ok(toolUse("D-01", "first")));

        assertEquals(Optional.of("D-01"), reranker(Optional.of("k")).choose("segment", CANDIDATES).candidateId());
        assertEquals(2, requests.size());
    }

    @Test
    void aClientErrorFailsWithoutRetrying() {
        replies.add(new Reply(400, "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"bad\"}}", Map.of()));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> reranker(Optional.of("k")).choose("segment", CANDIDATES));
        assertTrue(e.getMessage().startsWith("Claude API returned HTTP 400"), e.getMessage());
        assertEquals(1, requests.size());
    }

    @Test
    void noCredentialFailsBeforeAnyRequest() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> reranker(Optional.empty()).choose("segment", CANDIDATES));
        assertTrue(e.getMessage().contains("ANTHROPIC_API_KEY"), e.getMessage());
        assertEquals(0, requests.size());
    }

    /**
     * The Anthropic Java SDK made the native mdalog-mcp image too large to build on the 7 GB
     * macos-arm64 release runner (186k reachable methods; the builder needs more than 4.5 GB of heap).
     * Keep it off this module's classpath.
     */
    @Test
    void theAnthropicSdkIsNotOnTheClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.anthropic.client.AnthropicClient"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("kotlin.reflect.full.KClasses"));
    }
}
