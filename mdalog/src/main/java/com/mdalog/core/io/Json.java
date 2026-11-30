package com.mdalog.core.io;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.util.DefaultPrettyPrinter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * The only place in {@code mdalog} that uses Jackson. Values cross it as plain JDK trees:
 * insertion-ordered {@code Map<String,Object>}, {@code List<Object>}, {@code String}, numbers,
 * {@code Boolean} and {@code null}. The identity hash input is encoded separately by
 * {@link com.mdalog.core.identity.JqCompactJson}, since jq escapes differently.
 */
public final class Json {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** Float literals as {@link java.math.BigDecimal}, so a query can print them back the way jq 1.7 does. */
    private static final ObjectMapper EXACT = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private Json() {
    }

    /** Parses a JSON document into the plain-tree shape described above. */
    @SuppressWarnings("unchecked")
    public static Object parse(String text) {
        try {
            return MAPPER.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getOriginalMessage(), e);
        }
    }

    /**
     * {@link #parse(String)} with float literals kept as {@code BigDecimal} (integers stay
     * Integer/Long/BigInteger), for the query surface, which re-emits stored documents.
     */
    public static Object parseExact(String text) {
        try {
            return EXACT.readValue(text, Object.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getOriginalMessage(), e);
        }
    }

    public static Object parse(Path file) {
        try {
            return parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
    }

    /** Casts a parsed value to an object, or throws with a path-aware message. */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object value, String what) {
        if (value instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        throw new IllegalArgumentException(what + " must be a JSON object");
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object value, String what) {
        if (value instanceof List<?> l) {
            return (List<Object>) l;
        }
        throw new IllegalArgumentException(what + " must be a JSON array");
    }

    /**
     * The output of {@code jq .} with its trailing newline, the format of the index files on disk.
     * It goes through {@link JqPretty} because Jackson's {@link DefaultPrettyPrinter} spaces colons
     * and empty containers differently, which would make index diffs noisy.
     */
    public static String pretty(Object tree) {
        return JqPretty.pretty(tree) + "\n";
    }

    public static String compact(Object tree) {
        try {
            return MAPPER.writeValueAsString(tree);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot serialise tree", e);
        }
    }

    public static void write(Path file, Object tree) {
        try {
            if (file.getParent() != null) {
                Files.createDirectories(file.getParent());
            }
            Files.writeString(file, pretty(tree), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + file, e);
        }
    }
}
