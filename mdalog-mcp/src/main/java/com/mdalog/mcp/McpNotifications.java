package com.mdalog.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpServerTransportProviderBase;
import java.util.Map;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Server-to-client broadcasts: {@code entries_ask_requested} (the {@code entries.ask} grounding
 * pack) and the {@code entries/graph} frames a write publishes.
 *
 * <p>The SDK's only general-purpose server notification is {@code notifications/message}, and its
 * {@code loggingNotification} is per session, so both frames go out through
 * {@link McpServerTransportProviderBase#notifyClients(String, Object)} as logging messages with the
 * frame name in the logger field and the params as JSON data. Delivery is fire-and-forget; a
 * failed broadcast is dropped.
 */
public class McpNotifications {

    private static final Logger log = LoggerFactory.getLogger(McpNotifications.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final ObjectProvider<McpServerTransportProviderBase> transport;

    public McpNotifications(ObjectProvider<McpServerTransportProviderBase> transport) {
        this.transport = transport;
    }

    /** The {@code entries.ask} handoff broadcast. */
    public Consumer<Map<String, Object>> askEmitter() {
        return params -> emit("entries_ask_requested", params);
    }

    /** The {@code entries/graph} publish channel of {@code entries.add} / {@code entries.commit_bundle}. */
    public Consumer<Map<String, Object>> graphPublisher() {
        return frame -> emit(String.valueOf(frame.getOrDefault("channel", "entries/graph")), frame);
    }

    private void emit(String logger, Map<String, Object> params) {
        McpServerTransportProviderBase provider = transport.getIfAvailable();
        if (provider == null) {
            log.debug("[entries] no MCP transport yet; dropped {} notification", logger);
            return;
        }
        try {
            provider.notifyClients(McpSchema.METHOD_NOTIFICATION_MESSAGE,
                            McpSchema.LoggingMessageNotification.builder()
                                    .level(McpSchema.LoggingLevel.INFO)
                                    .logger(logger)
                                    .data(MAPPER.writeValueAsString(params))
                                    .build())
                    .subscribe(null, e -> log.debug("[entries] {} notification dropped: {}", logger, e.toString()));
        } catch (Exception e) {
            log.debug("[entries] {} notification dropped: {}", logger, e.toString());
        }
    }
}
