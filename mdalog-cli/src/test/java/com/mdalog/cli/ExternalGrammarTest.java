package com.mdalog.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.core.grammar.Grammar;
import com.mdalog.core.io.Corpus;
import com.mdalog.core.model.Entry;
import com.mdalog.core.model.SourceRef;
import com.mdalog.core.model.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A consumer registers a grammar from outside {@code mdalog} (this class lives in
 * {@code mdalog-cli}, a separate module that depends on {@code mdalog} like any consumer) and
 * builds a full index from a non-row source ({@code key: value} lines) through the real
 * {@code mdalog build} command tree.
 */
class ExternalGrammarTest {

    /**
     * A trivial grammar for a {@code key: value}-per-line source. Its domain has no lifecycle, so
     * every {@code Entry} it produces leaves {@code status} absent.
     */
    public static final class KeyValueGrammar implements Grammar {
        @Override
        public List<Entry> parse(Corpus corpus, List<String> files) {
            List<Entry> out = new ArrayList<>();
            for (String file : files) {
                List<String> lines = corpus.lines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    int colon = line.indexOf(':');
                    if (colon < 0) {
                        continue;
                    }
                    String id = line.substring(0, colon).trim();
                    String content = line.substring(colon + 1).trim();
                    out.add(Entry.parsed(id, "note", Optional.<Status>empty(), Optional.empty(), "", content,
                            new SourceRef(file, i + 1), List.of(), List.of()));
                }
            }
            return out;
        }
    }

    @Test
    void anExternallyRegisteredGrammarBuildsAnIndexFromANonRowSource(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("mdalog.config.json"), "{\"version\":1,\"graphs\":{"
                + "\"notes\":{\"idPrefix\":\"NX-\",\"types\":{\"note\":\"N\"},"
                + "\"extractor\":\"" + KeyValueGrammar.class.getName() + "\","
                + "\"sources\":[\"notes.txt\"],\"shardDir\":\"notes-log\",\"index\":\"index/notes.json\"}}}\n");
        Files.writeString(tmp.resolve("notes.txt"),
                "NX-N-01: first note, no lifecycle\nNX-N-02: second note, no lifecycle\n");
        Path out = tmp.resolve("out/notes.json");

        assertEquals(0, MdalogCli.run("build", "--graph", "notes", "--scope", tmp.toString(), "--out", out.toString()));

        String written = Files.readString(out);
        assertTrue(written.contains("\"notes.txt\""), written);
        assertTrue(written.contains("\"id\": \"NX-N-01\""), written);
        assertTrue(written.contains("\"first note, no lifecycle\""), written);
        assertTrue(written.contains("\"id\": \"NX-N-02\""), written);
        assertFalse(written.contains("\"status\""), "a lifecycle-less grammar's entries carry no status key: " + written);
        assertTrue(written.contains("\"note\": 2"), written);
    }
}
