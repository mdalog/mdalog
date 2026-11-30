package com.mdalog.mcp;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerTransportProviderBase;
import com.mdalog.core.ingest.AnchorCandidates;
import com.mdalog.core.ingest.IngestOp;
import com.mdalog.core.ingest.ConfirmQueue;
import com.mdalog.core.ingest.PendingIngest;
import com.mdalog.core.ingest.Reranker;
import com.mdalog.core.ingest.TypeCandidates;
import com.mdalog.core.store.GraphStore;
import com.mdalog.mcp.contract.EntriesContract;
import com.mdalog.mcp.ingest.ClaudeReranker;
import com.mdalog.mcp.ops.EntriesOpException;
import com.mdalog.mcp.ops.EntriesOps;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Random;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;

/**
 * The server's wiring: store, watcher, write queue, idempotency cache, ask handoff, and the
 * contract ops published as MCP tools over the Spring AI Streamable-HTTP transport (see
 * application.yml).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(McpProperties.class)
public class MdalogMcpConfiguration {

    private static final Logger log = LoggerFactory.getLogger(MdalogMcpConfiguration.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** The MCP endpoint path the Spring AI starter publishes; the origin guard covers only this path. */
    static final String ENDPOINT_PROPERTY = "spring.ai.mcp.server.streamable-http.mcp-endpoint";
    static final String DEFAULT_ENDPOINT = "/mcp";

    /** {@link OriginGuard} first in the filter chain, scoped to the MCP endpoint path. */
    @Bean
    FilterRegistrationBean<OriginGuard> originGuard(McpProperties properties, Environment environment) {
        String endpoint = environment.getProperty(ENDPOINT_PROPERTY, DEFAULT_ENDPOINT);
        FilterRegistrationBean<OriginGuard> registration =
                new FilterRegistrationBean<>(new OriginGuard(properties.getAllowedOrigins()));
        registration.setUrlPatterns(List.of(endpoint, endpoint.endsWith("/") ? endpoint + "*" : endpoint + "/*"));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        registration.setName("mdalog-mcp-origin-guard");
        log.info("mdalog-mcp: origin guard on {} (extra allowed origins: {})", endpoint,
                properties.getAllowedOrigins());
        return registration;
    }

    /**
     * Turns off the SDK's own {@code tools/call} input validation. The advertised schema is the
     * contract's argument schema, which {@link com.mdalog.mcp.ops.EntriesOps} already validates, and
     * the SDK's plain-text error would replace the contract's {@code invalid_args} envelope.
     *
     * <p>This bean replaces Spring AI's {@code servletMcpSyncServerCustomizer} (hence
     * {@link Primary}), so it repeats its {@code immediateExecution(true)}, which {@code entries.ask}
     * needs because it parks a servlet thread.
     */
    @Bean
    @Primary
    McpSyncServerCustomizer entriesMcpServerCustomizer() {
        return (McpServer.SyncSpecification<?> spec) -> spec.immediateExecution(true).validateToolInputs(false);
    }

    @Bean
    EntriesContract entriesContract() {
        return EntriesContract.pinned();
    }

    @Bean
    GraphStore graphStore(McpProperties properties) {
        return new GraphStore(properties.getRepoRoot(), Optional.of(properties.getGraph()));
    }

    /**
     * The watcher is armed at startup, before any read, so a write right after start is not missed;
     * the first load waits for the first query.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "mdalog.mcp", name = "watcher-enabled", havingValue = "true", matchIfMissing = true)
    SourceWatcher sourceWatcher(GraphStore store, McpProperties properties) throws IOException {
        return new SourceWatcher(store, properties.getDebounceMs());
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "mdalog.mcp", name = "dump-enabled", havingValue = "true", matchIfMissing = true)
    IndexDump indexDump(GraphStore store, McpProperties properties) {
        return new IndexDump(store, properties.getDumpIntervalMs());
    }

    @Bean
    WriteQueue writeQueue() {
        return new WriteQueue();
    }

    @Bean
    IdempotencyCache idempotencyCache() {
        return new IdempotencyCache();
    }

    @Bean
    McpNotifications mcpNotifications(ObjectProvider<McpServerTransportProviderBase> transport) {
        return new McpNotifications(transport);
    }

    @Bean
    AskRequestSender askRequestSender(McpNotifications notifications) {
        return new AskRequestSender(notifications.askEmitter());
    }

    @Bean
    EntriesOps entriesOps(GraphStore store, EntriesContract contract, WriteQueue writeQueue, IdempotencyCache idempotency,
                    AskRequestSender askSender, McpProperties properties, McpNotifications notifications) {
        return new EntriesOps(store, contract, writeQueue, idempotency, askSender, properties,
                notifications.graphPublisher());
    }

    /**
     * The client {@code ClaudeReranker} uses. {@code fromEnv()} resolves credentials lazily, so the
     * bean can be created without them; only an {@code entries.ingest} call needs them.
     */
    @Bean
    AnthropicClient anthropicClient() {
        return AnthropicOkHttpClient.fromEnv();
    }

    @Bean
    Reranker claudeReranker(AnthropicClient client) {
        return new ClaudeReranker(client);
    }

    /**
     * The queue where {@link IngestOp} parks ambiguous segments. It is in-memory, so a restart
     * loses anything still pending.
     */
    @Bean
    ConfirmQueue<PendingIngest> ingestConfirmQueue() {
        return new ConfirmQueue<>();
    }

    @Bean
    IngestOp ingestOp(GraphStore store, Reranker reranker, ConfirmQueue<PendingIngest> confirmQueue) {
        return new IngestOp(store, reranker, new Random(), confirmQueue);
    }

    /**
     * One MCP tool per contract op, with the contract's input schema, plus {@code entries.ingest},
     * {@code entries.ingest_pending}, {@code entries.ingest_confirm} and
     * {@code entries.ingest_reject}. The ingest tools are outside the contract (see
     * {@link IngestOp}), so their schemas are written here.
     */
    @Bean
    List<McpServerFeatures.SyncToolSpecification> entriesTools(EntriesOps ops, IngestOp ingestOp) {
        List<McpServerFeatures.SyncToolSpecification> specs = new ArrayList<>();
        for (String name : ops.opNames()) {
            specs.add(toolFor(ops, name));
        }
        specs.add(ingestTool(ingestOp));
        specs.add(ingestPendingTool(ingestOp));
        specs.add(ingestConfirmTool(ingestOp));
        specs.add(ingestRejectTool(ingestOp));
        log.info("mdalog-mcp: {} entries.* tools registered ({}, plus entries.ingest and its confirm-queue siblings)",
                specs.size(), ops.opNames());
        return specs;
    }

    static McpServerFeatures.SyncToolSpecification ingestTool(IngestOp op) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("graph", Map.of("type", "string", "description", "Graph id (default: the registry's default)."));
        properties.put("corpus_id", Map.of("type", "string", "description", "A slug identifying the corpus; seeds the ingest-<corpus_id>-<suffix> workflow id."));
        properties.put("text", Map.of("type", "string", "description", "The corpus document to segment and ingest."));
        properties.put("samples", Map.of("type", "integer", "minimum", 1, "description", "Self-consistency samples per decision (default 3)."));
        properties.put("min_score", Map.of("type", "number", "description", "Confidence floor for auto-accept (default 0.5)."));
        properties.put("min_margin", Map.of("type", "number", "description", "Required margin over the runner-up for auto-accept (default 0.2)."));
        properties.put("top_k", Map.of("type", "integer", "minimum", 1, "description", "Anchor candidate shortlist size (default 5)."));
        McpSchema.JsonSchema schema = new McpSchema.JsonSchema("object", properties, List.of("corpus_id", "text"), false, null, null);
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("entries.ingest")
                .description("Segment a corpus document, type+anchor each segment, and write what's confident.")
                .inputSchema(schema)
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> callIngest(op, request))
                .build();
    }

    static McpSchema.CallToolResult callIngest(IngestOp op, McpSchema.CallToolRequest request) {
        Map<String, Object> args = request.arguments();
        try {
            String corpusId = stringArg(args, "corpus_id", "");
            String text = stringArg(args, "text", "");
            if (corpusId.isEmpty() || text.isEmpty()) {
                return textResult(json(Map.of("error", errorPayload("invalid_args", "corpus_id and text are required"))), true);
            }
            IngestOp.Request req = new IngestOp.Request(stringArg(args, "graph", ""), corpusId, text,
                    intArg(args, "samples", 3), numberArg(args, "min_score", 0.5), numberArg(args, "min_margin", 0.2),
                    intArg(args, "top_k", 5));
            return textResult(json(ingestResultTree(op.run(req))), false);
        } catch (IllegalArgumentException e) {
            return textResult(json(Map.of("error", errorPayload("invalid_args", e.getMessage()))), true);
        } catch (RuntimeException e) {
            log.error("[entries.ingest] failed", e);
            return textResult(json(Map.of("error", errorPayload("internal_error", e.getMessage() == null ? e.toString() : e.getMessage()))), true);
        }
    }

    static McpServerFeatures.SyncToolSpecification ingestPendingTool(IngestOp op) {
        McpSchema.JsonSchema schema = new McpSchema.JsonSchema("object", Map.of(), List.of(), false, null, null);
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("entries.ingest_pending")
                .description("List segments still awaiting entries.ingest_confirm or entries.ingest_reject, across every entries.ingest call.")
                .inputSchema(schema)
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> textResult(json(Map.of("pending", pendingTree(op.pendingReviews()))), false))
                .build();
    }

    static McpServerFeatures.SyncToolSpecification ingestConfirmTool(IngestOp op) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("queue_id", Map.of("type", "string", "description", "The queue_id from an entries.ingest or entries.ingest_pending pending entry."));
        properties.put("type", Map.of("type", "string", "description", "The declared type to write this segment as."));
        properties.put("anchor_entry_id", Map.of("type", "string", "description", "The entry id to anchor to, if any; omitted means standalone."));
        properties.put("note", Map.of("type", "string", "description", "Reviewer note recorded on the queue entry."));
        McpSchema.JsonSchema schema = new McpSchema.JsonSchema("object", properties, List.of("queue_id", "type"), false, null, null);
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("entries.ingest_confirm")
                .description("Write a pending entries.ingest segment with the given type/anchor and mark it approved.")
                .inputSchema(schema)
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> callIngestConfirm(op, request))
                .build();
    }

    static McpSchema.CallToolResult callIngestConfirm(IngestOp op, McpSchema.CallToolRequest request) {
        Map<String, Object> args = request.arguments();
        try {
            String queueId = stringArg(args, "queue_id", "");
            String type = stringArg(args, "type", "");
            if (queueId.isEmpty() || type.isEmpty()) {
                return textResult(json(Map.of("error", errorPayload("invalid_args", "queue_id and type are required"))), true);
            }
            Optional<String> anchorEntryId = Optional.ofNullable(args.get("anchor_entry_id")).map(String::valueOf).filter(s -> !s.isEmpty());
            String note = stringArg(args, "note", "");
            IngestOp.Written written = op.confirm(queueId, type, anchorEntryId, note);
            return textResult(json(writtenTree(written)), false);
        } catch (NoSuchElementException | IllegalStateException e) {
            return textResult(json(Map.of("error", errorPayload("invalid_args", e.getMessage()))), true);
        } catch (RuntimeException e) {
            log.error("[entries.ingest_confirm] failed", e);
            return textResult(json(Map.of("error", errorPayload("internal_error", e.getMessage() == null ? e.toString() : e.getMessage()))), true);
        }
    }

    static McpServerFeatures.SyncToolSpecification ingestRejectTool(IngestOp op) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("queue_id", Map.of("type", "string", "description", "The queue_id from an entries.ingest or entries.ingest_pending pending entry."));
        properties.put("note", Map.of("type", "string", "description", "Reviewer note recorded on the queue entry."));
        McpSchema.JsonSchema schema = new McpSchema.JsonSchema("object", properties, List.of("queue_id"), false, null, null);
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name("entries.ingest_reject")
                .description("Mark a pending entries.ingest segment rejected, without writing anything.")
                .inputSchema(schema)
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> callIngestReject(op, request))
                .build();
    }

    static McpSchema.CallToolResult callIngestReject(IngestOp op, McpSchema.CallToolRequest request) {
        Map<String, Object> args = request.arguments();
        try {
            String queueId = stringArg(args, "queue_id", "");
            if (queueId.isEmpty()) {
                return textResult(json(Map.of("error", errorPayload("invalid_args", "queue_id is required"))), true);
            }
            String note = stringArg(args, "note", "");
            ConfirmQueue.Entry<PendingIngest> entry = op.reject(queueId, note);
            return textResult(json(Map.of("queue_id", entry.id(), "status", entry.status().name())), false);
        } catch (NoSuchElementException | IllegalStateException e) {
            return textResult(json(Map.of("error", errorPayload("invalid_args", e.getMessage()))), true);
        } catch (RuntimeException e) {
            log.error("[entries.ingest_reject] failed", e);
            return textResult(json(Map.of("error", errorPayload("internal_error", e.getMessage() == null ? e.toString() : e.getMessage()))), true);
        }
    }

    static Map<String, Object> ingestResultTree(IngestOp.Result result) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workflow_id", result.workflowId());
        List<Object> written = new ArrayList<>();
        for (IngestOp.Written w : result.written()) {
            written.add(writtenTree(w));
        }
        out.put("written", written);
        out.put("pending", pendingTree(result.pending()));
        return out;
    }

    static Map<String, Object> writtenTree(IngestOp.Written w) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", w.id());
        m.put("identity", w.identity());
        m.put("type", w.type());
        w.anchorEntryId().ifPresent(id -> m.put("anchor_entry_id", id));
        return m;
    }

    static List<Object> pendingTree(List<IngestOp.Pending> pending) {
        List<Object> out = new ArrayList<>();
        for (IngestOp.Pending p : pending) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("queue_id", p.queueId());
            m.put("segment_text", p.segmentText());
            m.put("reason", p.reason());
            List<Object> types = new ArrayList<>();
            for (TypeCandidates.Candidate c : p.typeCandidates()) {
                types.add(Map.of("type", c.type(), "score", c.score()));
            }
            m.put("type_candidates", types);
            List<Object> anchors = new ArrayList<>();
            for (AnchorCandidates.Candidate c : p.anchorCandidates()) {
                anchors.add(Map.of("entry_id", c.entryId(), "score", c.score()));
            }
            m.put("anchor_candidates", anchors);
            out.add(m);
        }
        return out;
    }

    static Map<String, Object> errorPayload(String code, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        return error;
    }

    static String stringArg(Map<String, Object> args, String key, String fallback) {
        Object v = args.get(key);
        return v == null ? fallback : String.valueOf(v);
    }

    static int intArg(Map<String, Object> args, String key, int fallback) {
        Object v = args.get(key);
        return v instanceof Number n ? n.intValue() : fallback;
    }

    static double numberArg(Map<String, Object> args, String key, double fallback) {
        Object v = args.get(key);
        return v instanceof Number n ? n.doubleValue() : fallback;
    }

    static McpServerFeatures.SyncToolSpecification toolFor(EntriesOps ops, String name) {
        McpSchema.Tool tool = McpSchema.Tool.builder()
                .name(name)
                .description(name + " (contract v" + ops.version(name) + ")")
                .inputSchema(jsonSchema(ops.argsSchema(name)))
                .build();
        return McpServerFeatures.SyncToolSpecification.builder()
                .tool(tool)
                .callHandler((exchange, request) -> call(ops, name, request))
                .build();
    }

    static McpSchema.CallToolResult call(EntriesOps ops, String name, McpSchema.CallToolRequest request) {
        try {
            Object result = ops.call(name, request.arguments(), requestId(request));
            return textResult(json(result), false);
        } catch (EntriesOpException e) {
            return textResult(json(e.payload()), true);
        } catch (RuntimeException e) {
            log.error("[entries] {} failed", name, e);
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("code", "internal_error");
            error.put("message", e.getMessage() == null ? e.toString() : e.getMessage());
            return textResult(json(Map.of("error", error)), true);
        }
    }

    /** A result with one text content; {@code structuredContent} and {@code _meta} stay null. */
    static McpSchema.CallToolResult textResult(String text, boolean isError) {
        return McpSchema.CallToolResult.builder()
                .content(List.of(new McpSchema.TextContent(text)))
                .isError(isError)
                .build();
    }

    /** The idempotency key, from the request's {@code _meta.request_id}. */
    static Optional<String> requestId(McpSchema.CallToolRequest request) {
        Map<String, Object> meta = request.meta();
        if (meta == null) {
            return Optional.empty();
        }
        Object id = meta.get("request_id");
        return id == null ? Optional.empty() : Optional.of(String.valueOf(id));
    }

    @SuppressWarnings("unchecked")
    static McpSchema.JsonSchema jsonSchema(JsonNode schema) {
        Map<String, Object> tree = MAPPER.convertValue(schema, Map.class);
        return new McpSchema.JsonSchema(
                (String) tree.getOrDefault("type", "object"),
                (Map<String, Object>) tree.get("properties"),
                (List<String>) tree.get("required"),
                tree.get("additionalProperties") instanceof Boolean b ? b : null,
                null,
                null);
    }

    static String json(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return "{\"error\":{\"code\":\"internal_error\",\"message\":\"unserialisable result\"}}";
        }
    }
}
