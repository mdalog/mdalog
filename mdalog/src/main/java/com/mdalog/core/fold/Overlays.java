package com.mdalog.core.fold;

import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.inputs.WorkflowInputs;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.Occurrence;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The input overlays that follow the fold, in this order: author, then
 * identity, then occurrences. Each attaches a field derived from another substrate;
 * none touches content or edges.
 */
public final class Overlays {

    private Overlays() {
    }

    /**
     * The literal shard prefix the author overlay tests against. It is not derived from
     * {@code graph.shardDir()}, so shard entries of a graph with another shard dir get no
     * {@code author} block. Prefixed graphs skip the overlays entirely (see
     * {@link com.mdalog.core.index.IndexBuilder}), so this only affects an unprefixed configured
     * graph with another {@code shardDir}.
     */
    static final String AUTHOR_SHARD_PREFIX = "docs/log/";

    /**
     * The workflow id of a shard entry: {@code docs/log/<wf>.md}, never the aggregate
     * {@code docs/log.md}. See {@link #AUTHOR_SHARD_PREFIX}.
     */
    public static Optional<String> workflowIdOf(String sourceFile) {
        if (sourceFile.startsWith(AUTHOR_SHARD_PREFIX) && sourceFile.endsWith(".md")) {
            return Optional.of(sourceFile.substring(AUTHOR_SHARD_PREFIX.length(), sourceFile.length() - 3));
        }
        return Optional.empty();
    }

    /** An {@code author} block on every {@code docs/log/} shard entry; other entries get none. */
    public static List<Entry> author(List<Entry> entries, WorkflowInputs workflows) {
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            Optional<String> wf = workflowIdOf(b.source().file());
            out.add(wf.isPresent() ? b.withAuthor(workflows.authorFor(wf.get(), b.id())) : b);
        }
        return out;
    }

    /**
     * {@code identity} from the sidecar keyed (author.workflow_id or "", id); the empty workflow
     * is the key of an entry that has no author block.
     */
    public static List<Entry> identity(List<Entry> entries, IdentitySidecar sidecar) {
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            String wf = b.author().map(a -> a.workflowId()).orElse("");
            String hash = sidecar.identityFor(wf, b.id());
            out.add(hash != null ? b.withIdentity(hash) : b);
        }
        return out;
    }

    /** Code occurrences merged per id; absent rather than empty on entries with none. */
    public static List<Entry> occurrences(List<Entry> entries, Map<String, List<Occurrence>> byId) {
        if (byId.isEmpty()) {
            return entries;
        }
        List<Entry> out = new ArrayList<>(entries.size());
        for (Entry b : entries) {
            List<Occurrence> occ = byId.get(b.id());
            out.add(occ != null ? b.withOccurrences(occ) : b);
        }
        return out;
    }
}
