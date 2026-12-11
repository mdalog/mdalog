package com.mdalog.mcp.ingest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mdalog.core.ingest.Reranker;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.function.Supplier;

/**
 * {@link Reranker} over the Claude Messages API, kept out of {@code mdalog} core so the core has no
 * model dependency. The tool call is forced and its {@code choice} argument is a strict enum of the
 * candidate ids plus {@code "none"}, so the model can only pick a real id or decline.
 *
 * <p>The model is fixed to {@code claude-opus-5}. This is a narrow, repeated classification call,
 * so effort is set to {@code low} for cost.
 *
 * <p>One {@code POST /v1/messages} over {@link HttpClient}, built and read with the Jackson tree
 * model, rather than the Anthropic Java SDK: the SDK's client and model classes made the native
 * {@code mdalog-mcp} image too large to build on the 7 GB macos-arm64 release runner. The tree model
 * needs no reflection metadata in the native image.
 */
public final class ClaudeReranker implements Reranker {

    static final String MODEL = "claude-opus-5";
    /** The version anthropic-java 3.17 sent, so the request means the same to the API as before. */
    static final String API_VERSION = "2026-10-21";
    static final String DEFAULT_BASE_URL = "https://api.anthropic.com";

    private static final String NONE = "none";
    private static final String TOOL_NAME = "choose_candidate";
    private static final int MAX_RETRIES = 2;
    private static final Duration REQUEST_TIMEOUT = Duration.ofMinutes(10);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HttpClient http;
    private final URI messagesUri;
    private final Supplier<Optional<String>> credential;

    ClaudeReranker(HttpClient http, URI baseUrl, Supplier<Optional<String>> credential) {
        this.http = http;
        String base = baseUrl.toString();
        this.messagesUri = URI.create((base.endsWith("/") ? base.substring(0, base.length() - 1) : base) + "/v1/messages");
        this.credential = credential;
    }

    /**
     * Configured like the SDK's {@code AnthropicOkHttpClient.fromEnv()}: the base URL from
     * {@code anthropic.baseUrl} or {@code ANTHROPIC_BASE_URL}, the credential from {@code anthropic.apiKey} /
     * {@code ANTHROPIC_API_KEY}, else {@code anthropic.authToken} / {@code ANTHROPIC_AUTH_TOKEN}. The
     * credential is read at call time, so the bean can be created without one; only an
     * {@code entries.ingest} call needs it.
     */
    public static ClaudeReranker fromEnv() {
        String base = setting("anthropic.baseUrl", "ANTHROPIC_BASE_URL").orElse(DEFAULT_BASE_URL);
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
        return new ClaudeReranker(http, URI.create(base), () -> setting("anthropic.apiKey", "ANTHROPIC_API_KEY")
                .or(() -> setting("anthropic.authToken", "ANTHROPIC_AUTH_TOKEN")));
    }

    private static Optional<String> setting(String property, String env) {
        return Optional.ofNullable(System.getProperty(property))
                .or(() -> Optional.ofNullable(System.getenv(env)))
                .filter(v -> !v.isBlank());
    }

    @Override
    public Choice choose(String segmentText, List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return new Choice(Optional.empty(), "no candidates offered");
        }

        JsonNode response = send(requestBody(segmentText, candidates));
        for (JsonNode block : response.path("content")) {
            if ("tool_use".equals(block.path("type").asText())) {
                JsonNode input = block.path("input");
                String choice = text(input.path("choice"));
                String rationale = text(input.path("rationale"));
                return NONE.equals(choice) ? new Choice(Optional.empty(), rationale) : new Choice(Optional.of(choice), rationale);
            }
        }
        // The tool call is forced, so no tool_use block means the model refused or was cut off.
        return new Choice(Optional.empty(), "model returned no tool call (stop_reason=" + text(response.path("stop_reason")) + ")");
    }

    static ObjectNode requestBody(String segmentText, List<Candidate> candidates) {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", MODEL);
        body.put("max_tokens", 1024);
        body.putObject("output_config").put("effort", "low");

        ObjectNode tool = body.putArray("tools").addObject();
        tool.put("name", TOOL_NAME);
        tool.put("description", "Pick the candidate that this segment belongs to, or \"" + NONE + "\" if none fit.");
        ObjectNode schema = tool.putObject("input_schema");
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        ObjectNode choice = properties.putObject("choice");
        choice.put("type", "string");
        ArrayNode enumValues = choice.putArray("enum");
        for (Candidate c : candidates) {
            enumValues.add(c.id());
        }
        enumValues.add(NONE);
        choice.put("description", "The chosen candidate id, or \"" + NONE + "\" if none fit.");
        ObjectNode rationale = properties.putObject("rationale");
        rationale.put("type", "string");
        rationale.put("description", "One short sentence explaining the choice.");
        schema.putArray("required").add("choice").add("rationale");
        schema.put("additionalProperties", false);
        tool.put("strict", true);

        ObjectNode toolChoice = body.putObject("tool_choice");
        toolChoice.put("type", "tool");
        toolChoice.put("name", TOOL_NAME);

        ObjectNode message = body.putArray("messages").addObject();
        message.put("role", "user");
        message.put("content", prompt(segmentText, candidates));
        return body;
    }

    private JsonNode send(ObjectNode body) {
        String key = credential.get().orElseThrow(() -> new IllegalStateException(
                "Claude reranker has no credentials: set ANTHROPIC_API_KEY or ANTHROPIC_AUTH_TOKEN"));
        HttpRequest request = HttpRequest.newBuilder(messagesUri)
                .timeout(REQUEST_TIMEOUT)
                .header("content-type", "application/json")
                .header("accept", "application/json")
                .header("anthropic-version", API_VERSION)
                .header("authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();

        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response;
            try {
                response = http.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException e) {
                if (attempt < MAX_RETRIES) {
                    pause(backoff(attempt, Optional.empty()));
                    continue;
                }
                throw new IllegalStateException("Claude API request failed: " + e.getMessage(), e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while calling the Claude API", e);
            }
            int status = response.statusCode();
            if (status / 100 == 2) {
                try {
                    return JSON.readTree(response.body());
                } catch (IOException e) {
                    throw new IllegalStateException("Claude API returned unreadable JSON", e);
                }
            }
            if (retryable(status) && attempt < MAX_RETRIES) {
                pause(backoff(attempt, response.headers().firstValue("retry-after")));
                continue;
            }
            throw new IllegalStateException("Claude API returned HTTP " + status + ": " + abbreviate(response.body()));
        }
    }

    /** The statuses the SDK retries: request timeout, lock conflict, rate limit, and server errors (overloaded is 529). */
    private static boolean retryable(int status) {
        return status == 408 || status == 409 || status == 429 || status >= 500;
    }

    private static Duration backoff(int attempt, Optional<String> retryAfter) {
        Optional<Duration> fromServer = retryAfter.flatMap(v -> {
            try {
                return Optional.of(Duration.ofMillis((long) (Double.parseDouble(v.trim()) * 1000)));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).filter(d -> !d.isNegative() && d.compareTo(Duration.ofMinutes(1)) <= 0);
        return fromServer.orElse(Duration.ofMillis(500L << attempt));
    }

    private static void pause(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting to retry the Claude API", e);
        }
    }

    private static String text(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return "null";
        }
        return node.isTextual() ? node.textValue() : node.toString();
    }

    private static String abbreviate(String s) {
        return s.length() <= 500 ? s : s.substring(0, 500) + "...";
    }

    private static String prompt(String segmentText, List<Candidate> candidates) {
        StringJoiner sj = new StringJoiner("\n");
        sj.add("A corpus segment needs to be matched to exactly one of the candidates below, or none.");
        sj.add("Segment:");
        sj.add(segmentText);
        sj.add("");
        sj.add("Candidates:");
        for (Candidate c : candidates) {
            sj.add("- " + c.id() + ": " + c.description());
        }
        return sj.toString();
    }
}
