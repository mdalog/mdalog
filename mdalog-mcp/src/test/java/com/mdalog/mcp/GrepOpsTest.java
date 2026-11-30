package com.mdalog.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mdalog.mcp.ops.EntriesOpException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code entries.referenced_in} against a real checkout, with and without a {@code ref}. A ref git
 * cannot read must be an error, not an empty answer.
 */
class GrepOpsTest {

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }

    @Test
    @Timeout(120)
    @SuppressWarnings("unchecked")
    void referencedInReadsTheWorkTreeAndATreeIsh(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);

        Map<String, Object> live = map(w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("docs/log.md")), Optional.empty()));
        List<Map<String, Object>> refs = (List<Map<String, Object>>) live.get("refs");
        assertFalse(refs.isEmpty(), "the fixture's log.md mentions entry ids");
        assertTrue(refs.stream().allMatch(r -> "docs/log.md".equals(r.get("path"))), refs.toString());

        // The same read as of HEAD: git prefixes each row with "<ref>:" and the op strips it.
        Map<String, Object> atHead = map(w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("docs/log.md"), "ref", "HEAD"), Optional.empty()));
        List<Map<String, Object>> headRefs = (List<Map<String, Object>>) atHead.get("refs");
        assertEquals(refs.size(), headRefs.size(), "HEAD and the work tree agree on a clean checkout");
        assertTrue(headRefs.stream().allMatch(r -> "docs/log.md".equals(r.get("path"))), headRefs.toString());
        assertTrue(((Map<String, Object>) atHead.get("by_path")).containsKey("docs/log.md"));
        // `ts` is dropped for the contract; `resolves` is added by the op.
        assertTrue(headRefs.get(0).containsKey("resolves"));
        assertFalse(headRefs.get(0).containsKey("ts"));
    }

    /** git grep exits 128 on an unresolvable ref; only exit 1 (no match) is an empty answer. */
    @Test
    @Timeout(120)
    @SuppressWarnings("unchecked")
    void aRefGitCannotReadIsAnErrorAndNotAnEmptyAnswer(@TempDir Path tmp) throws Exception {
        Path repo = Fixture.repo(tmp);
        Fixture.Wiring w = Fixture.wiring(repo);
        EntriesOpException e = assertThrows(EntriesOpException.class, () -> w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("docs/log.md"), "ref", "no-such-branch"), Optional.empty()));
        assertEquals("invalid_args", e.code());
        assertTrue(e.getMessage().contains("unknown ref: no-such-branch"), e.getMessage());

        // A path that resolves but mentions no entry id is still the empty answer (git grep exits 1).
        java.nio.file.Files.writeString(repo.resolve("docs/plain.md"), "no identifiers here\n");
        Map<String, Object> none = map(w.ops().call("entries.referenced_in",
                Map.of("paths", List.of("docs/plain.md")), Optional.empty()));
        assertEquals(List.of(), none.get("refs"));
        assertEquals(Map.of(), none.get("by_path"));
    }
}
