package com.mdalog.core.io;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The read side of the storage boundary: every file the build opens comes through here, so the
 * CLI, the tests and the MCP server run the same code over files or memory, and a test can assert
 * which files a build opens. Paths are repo-relative with forward slashes, as
 * {@code mdalog.config.json} declares them.
 *
 * <p>A build may open {@code mdalog.config.json}, the graph's {@code sources} and {@code shardDir},
 * the identity sidecars, {@code .workflow}, and the annotations file named on the command line.
 */
public interface Corpus {

    /**
     * The absolute scope root when backed by a directory, reported as {@code details.scope} in error
     * envelopes; empty for in-memory corpora.
     */
    default Optional<Path> scopeRoot() {
        return Optional.empty();
    }

    boolean isFile(String relPath);

    /**
     * The file's lines split on {@code \n} only, so a {@code \r} stays in the line. A trailing
     * newline does not produce an empty last line. Invalid UTF-8 decodes to U+FFFD.
     */
    List<String> lines(String relPath);

    /** The lines of a file at an absolute path (such as the annotations input), empty when absent. */
    Optional<List<String>> linesAt(Path absolute);

    /**
     * Like {@link #linesAt} but with the trailing newline kept, for {@code mdalog identity compute},
     * which hashes every byte. The default joins the lines and loses it; {@code FileCorpus} overrides.
     */
    default Optional<String> textAt(Path absolute) {
        return linesAt(absolute).map(lines -> String.join("\n", lines));
    }

    /**
     * {@code <relDir>/*.md}, shell glob semantics: no leading-dot names, no recursion, sorted under
     * C collation (byte order). Empty when the directory does not exist.
     */
    default List<String> markdownIn(String relDir) {
        return filesIn(relDir, ".md");
    }

    /** {@code <relDir>/*<suffix>} with the same glob semantics as {@link #markdownIn}. */
    List<String> filesIn(String relDir, String suffix);

    /** Immediate subdirectory names of {@code relDir}, C-sorted; empty when absent. */
    List<String> dirsIn(String relDir);

    /**
     * {@code git ls-files <pathspec>} at the corpus root, in git's order; empty when not a git work
     * tree, in which case callers walk the filesystem.
     */
    Optional<List<String>> gitTracked(String pathspec);

    /**
     * Every file named {@code fileName} under the root, recursively, C-sorted. Dot-directories,
     * {@code node_modules} and {@code target} are skipped.
     */
    List<String> findNamed(String fileName);
}
