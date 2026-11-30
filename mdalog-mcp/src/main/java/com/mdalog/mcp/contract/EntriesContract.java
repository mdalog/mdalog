package com.mdalog.mcp.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code entries.*} contract, read from {@code entries-api-spec.json}: each op's version,
 * {@code idempotencyMs}, argument schema and result schema.
 *
 * <p>The spec lives in {@code src/main/resources} because the server validates every request and
 * every result against it at runtime. The conformance test reads the same file.
 */
public final class EntriesContract {

    /** The pinned spec, on the classpath. */
    public static final String RESOURCE = "/com/mdalog/mcp/entries-api-spec.json";

    /** One op as the spec declares it. */
    public record Op(String name, int version, long idempotencyMs, List<String> publishes,
                     JsonNode argsSchema, JsonNode resultSchema) {
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The validator's mapper. {@code json-schema-validator} 3.x (required by the MCP Java SDK)
     * works on Jackson 3 nodes, while the rest of mdalog uses Jackson 2, so trees are converted
     * here by JSON text.
     */
    private static final JsonMapper J3 = JsonMapper.builder().build();

    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7);

    private final com.fasterxml.jackson.databind.node.ObjectNode document;
    /** The same document as a Jackson 3 tree; compiled schemas are cut out of this one. */
    private final tools.jackson.databind.node.ObjectNode document3;
    private final Map<String, Op> ops;
    private final Map<String, Schema> argsValidators = new LinkedHashMap<>();
    private final Map<String, Schema> resultValidators = new LinkedHashMap<>();

    private EntriesContract(JsonNode document) {
        this.document = (com.fasterxml.jackson.databind.node.ObjectNode) document;
        this.document3 = (tools.jackson.databind.node.ObjectNode) toJackson3(document);
        Map<String, Op> parsed = new TreeMap<>();
        JsonNode opsNode = document.path("ops");
        opsNode.fieldNames().forEachRemaining(name -> {
            JsonNode o = opsNode.get(name);
            List<String> publishes = new ArrayList<>();
            o.path("publishes").forEach(p -> publishes.add(p.asText()));
            parsed.put(name, new Op(name, o.path("version").asInt(), o.path("idempotencyMs").asLong(),
                    List.copyOf(publishes), o.get("args"), o.get("result")));
        });
        this.ops = Map.copyOf(parsed);
        for (Op op : this.ops.values()) {
            argsValidators.put(op.name(), schemaAt("/ops/" + op.name() + "/args"));
            resultValidators.put(op.name(), schemaAt("/ops/" + op.name() + "/result"));
        }
    }

    /**
     * A schema for one JSON pointer into the document. The spec uses intra-document {@code $ref}s,
     * so a subtree alone would not resolve them; instead the whole document is compiled with a root
     * {@code $ref}, which in draft-07 overrides sibling keywords.
     */
    private Schema schemaAt(String pointer) {
        tools.jackson.databind.node.ObjectNode wrapper = document3.deepCopy();
        wrapper.put("$ref", "#" + pointer);
        return SCHEMAS.getSchema(wrapper);
    }

    /** Jackson 2 tree to Jackson 3 tree, by JSON text. */
    private static tools.jackson.databind.JsonNode toJackson3(JsonNode node) {
        try {
            return J3.readTree(MAPPER.writeValueAsString(node));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("unserialisable JSON handed to the contract validator", e);
        }
    }

    /** The pinned contract. */
    public static EntriesContract pinned() {
        try (InputStream in = EntriesContract.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing contract resource " + RESOURCE);
            }
            return new EntriesContract(MAPPER.readTree(in));
        } catch (IOException e) {
            throw new IllegalStateException("unreadable contract resource " + RESOURCE, e);
        }
    }

    /** A contract over a spec document other than the pinned one. */
    public static EntriesContract of(JsonNode capabilityNode) {
        return new EntriesContract(capabilityNode);
    }

    public JsonNode document() {
        return document;
    }

    public Map<String, Op> ops() {
        return ops;
    }

    public Op op(String name) {
        Op op = ops.get(name);
        if (op == null) {
            throw new IllegalArgumentException("no such op in the contract: " + name);
        }
        return op;
    }

    /** Validation failures against the op's argument schema, empty when it validates. */
    public List<String> validateArgs(String op, JsonNode args) {
        return messages(argsValidators.get(op).validate(toJackson3(args)));
    }

    /** Validation failures against the op's result schema, empty when it validates. */
    public List<String> validateResult(String op, JsonNode result) {
        return messages(resultValidators.get(op).validate(toJackson3(result)));
    }

    private static List<String> messages(List<Error> raw) {
        List<String> out = new ArrayList<>(raw.size());
        for (Error m : raw) {
            out.add(m.getMessage());
        }
        out.sort(String::compareTo);
        return List.copyOf(out);
    }

    public static ObjectMapper mapper() {
        return MAPPER;
    }
}
