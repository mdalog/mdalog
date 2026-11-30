package com.mdalog.core.inputs;

import com.mdalog.core.config.GraphDef;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.io.Json;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Reads the alias register {@code <dirname(shardDir)>/entry-aliases-<graphId>.jsonl}, one
 * append-only line per entry:
 * {@code {"identity":"entry_…","alias":"D-12","type":"decision","source":"mirrored"|"assigned"}}.
 *
 * <p>The first record in file order that claims an alias keeps it, and the first record naming an
 * identity gives its alias; later duplicates are ignored so they cannot re-point a citation.
 * A missing register is empty; a line that is not JSON throws {@link IllegalArgumentException}.
 */
public final class AliasRegister {

    private final String path;
    private final Map<String, String> aliasByAddress;
    private final Map<String, String> addressByAlias;
    private final List<Object> records;

    private AliasRegister(String path, Map<String, String> aliasByAddress, Map<String, String> addressByAlias,
                          List<Object> records) {
        this.path = path;
        this.aliasByAddress = Map.copyOf(aliasByAddress);
        this.addressByAlias = Map.copyOf(addressByAlias);
        this.records = List.copyOf(records);
    }

    /**
     * The repo-relative register path beside the shard dir, named by graph id because two graphs
     * can share a parent directory.
     */
    public static String pathFor(GraphDef graph) {
        String shardDir = graph.shardDir();
        int slash = shardDir.lastIndexOf('/');
        String parent = slash < 0 ? "" : shardDir.substring(0, slash) + "/";
        return parent + "entry-aliases-" + graph.id() + ".jsonl";
    }

    public static AliasRegister empty(GraphDef graph) {
        return new AliasRegister(pathFor(graph), Map.of(), Map.of(), List.of());
    }

    public static AliasRegister load(Corpus corpus, GraphDef graph) {
        return load(corpus, pathFor(graph));
    }

    /** The register at an explicit path, for a caller that keeps it somewhere else. */
    public static AliasRegister load(Corpus corpus, String file) {
        if (!corpus.isFile(file)) {
            return new AliasRegister(file, Map.of(), Map.of(), List.of());
        }
        Map<String, String> byAddress = new HashMap<>();
        Map<String, String> byAlias = new HashMap<>();
        List<Object> records = new ArrayList<>();
        List<String> lines = corpus.lines(file);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isBlank()) {
                continue;
            }
            Object rec;
            try {
                rec = Json.parse(line);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("register is not valid JSONL: " + file + ":" + (i + 1), e);
            }
            records.add(rec);
            if (!(rec instanceof Map<?, ?> m)) {
                continue;
            }
            if (m.get("identity") instanceof String identity && m.get("alias") instanceof String alias) {
                byAddress.putIfAbsent(identity, alias);
                byAlias.putIfAbsent(alias, identity);
            }
        }
        return new AliasRegister(file, byAddress, byAlias, records);
    }

    /**
     * Every value in the file, in order, blank lines skipped. {@link AliasRegisterAudit} uses these
     * to report records that are not objects or miss a field.
     */
    public List<Object> records() {
        return records;
    }

    public String path() {
        return path;
    }

    /** The number a content address was assigned at landing, e.g. {@code D-12}. */
    public Optional<String> aliasOf(String address) {
        return Optional.ofNullable(aliasByAddress.get(address));
    }

    /** The content address an alias names (its first claimant). */
    public Optional<String> addressOf(String alias) {
        return Optional.ofNullable(addressByAlias.get(alias));
    }

    /** Number of distinct identities with an alias. */
    public int size() {
        return aliasByAddress.size();
    }
}
