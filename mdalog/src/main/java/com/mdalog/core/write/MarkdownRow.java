package com.mdalog.core.write;

import com.mdalog.core.model.Edge;
import com.mdalog.core.model.EdgeType;

/**
 * The markdown view of an {@link EntryRecord}: the table row, and the header a new
 * {@code <shardDir>/<workflow>.md} is seeded with. The row grammar is what parses it back.
 */
public final class MarkdownRow {

    private MarkdownRow() {
    }

    /**
     * {@code | <id> | <content> | <section> | <edges> |}, or three cells when there are no edges.
     * Pipes in content and section are escaped as {@code \|} so they cannot add a column.
     */
    public static String render(EntryRecord record) {
        String head = "| " + record.id() + " | " + escapePipes(record.content()) + " | " + escapePipes(record.section()) + " |";
        String edges = edgeCell(record);
        return edges.isEmpty() ? head : head + " " + edges + " |";
    }

    /**
     * The fourth cell without its pipes: {@code @type(target)} tokens in record order, a retracts
     * edge as {@code @retracts(entry,type,target)}; empty when there are no edges.
     */
    public static String edgeCell(EntryRecord record) {
        StringBuilder sb = new StringBuilder();
        for (Edge e : record.edges()) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('@').append(e.type()).append('(');
            if (e.is(EdgeType.RETRACTS) && e.entry().isPresent()) {
                sb.append(e.entry().get()).append(',').append(e.edgeType().orElse("")).append(',');
            }
            sb.append(e.target()).append(')');
        }
        return sb.toString();
    }

    /** Escapes every pipe as {@code \|}, including already escaped ones. */
    public static String escapePipes(String s) {
        return s.replace("|", "\\|");
    }

    /**
     * The header written into a shard on first use. It contains no literal entry id, so no scanner
     * counts it as a definition.
     */
    public static String shardHeader(String workflowId) {
        return "# Workflow " + workflowId + " — entry log\n"
                + "\n"
                + "Per-workflow log shard. Each row is one agent-authored entry emitted via\n"
                + "`mdalog add`. Do not hand-edit — append-only.\n"
                + "\n"
                + "See the lock in `docs/log.md` (multi-agent parallel-writer session).\n"
                + "\n"
                + "| ID | Content | Section | Edges |\n"
                + "|----|---------|---------|-------|\n";
    }
}
