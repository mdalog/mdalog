package com.mdalog.core.inputs;

import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads the per-workflow identity sidecars {@code docs/entry-identity/*.jsonl}, one record per
 * entry: {@code {hash, id, workflow_id, seq[, type]}}. The directory is shared by all graphs, so
 * one load serves a whole build; {@code MDALOG_IDENTITY_DIR} overrides it.
 *
 * <p>{@code hash -> type} types a hash-keyed row during extraction; {@code (workflow_id, id) -> hash}
 * attaches {@code identity} after the author overlay. For the same key a later record wins.
 */
public final class IdentitySidecar {

    /** Separator in the (workflow_id, id) key: U+001F, the unit separator. */
    public static final String KEY_SEP = "\u001f";

    private final Map<String, String> addressTypes;
    private final Map<String, String> identities;

    private IdentitySidecar(Map<String, String> addressTypes, Map<String, String> identities) {
        this.addressTypes = Map.copyOf(addressTypes);
        this.identities = Map.copyOf(identities);
    }

    public static IdentitySidecar empty() {
        return new IdentitySidecar(Map.of(), Map.of());
    }

    public static final String DEFAULT_DIR = "docs/entry-identity";

    /** {@code MDALOG_IDENTITY_DIR} when set, else {@code docs/entry-identity}; repo-relative. */
    public static String dir() {
        String override = System.getenv("MDALOG_IDENTITY_DIR");
        return override != null && !override.isEmpty() ? override : DEFAULT_DIR;
    }

    public static IdentitySidecar load(Corpus corpus) {
        Map<String, String> types = new HashMap<>();
        Map<String, String> ids = new HashMap<>();
        for (String file : corpus.filesIn(dir(), ".jsonl")) {
            for (String line : corpus.lines(file)) {
                if (line.isBlank()) {
                    continue;
                }
                Object rec;
                try {
                    rec = Json.parse(line);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                if (!(rec instanceof Map<?, ?> m)) {
                    continue;
                }
                Object hash = m.get("hash");
                Object type = m.get("type");
                Object wf = m.get("workflow_id");
                Object id = m.get("id");
                if (hash instanceof String h && type instanceof String t) {
                    types.put(h, t);
                }
                String key = (wf instanceof String w ? w : "") + KEY_SEP + (id instanceof String i ? i : "");
                if (hash instanceof String h) {
                    ids.put(key, h);
                } else {
                    ids.remove(key); // a later record without a hash clears an earlier hash for the same key
                }
            }
        }
        return new IdentitySidecar(types, ids);
    }

    public Map<String, String> addressTypes() {
        return addressTypes;
    }

    /** The identity for (workflow_id, id), or null. */
    public String identityFor(String workflowId, String id) {
        return identities.get(workflowId + KEY_SEP + id);
    }
}
