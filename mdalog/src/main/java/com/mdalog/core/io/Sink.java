package com.mdalog.core.io;

import java.util.List;
import java.util.Optional;

/**
 * The write side of the storage boundary: every file the write path touches goes through here, so
 * the CLI, the tests and the MCP server run the same code over files or memory. Paths are
 * repo-relative with forward slashes, like {@link Corpus}'s; an absolute path
 * ({@code --workflow-dir}) is used as is.
 *
 * <p>{@link #appendRow} and {@link #appendRows} copy to a sibling tmp, append and rename, so readers
 * never see a torn row; {@link #appendLine} is a single {@code O_APPEND} write; {@link #write}
 * replaces a small file through tmp and rename. {@link #truncate} undoes appends on rollback.
 * {@link #read} is for the writer's own journal state; graph reads go through {@link Corpus}.
 */
public interface Sink {

    boolean exists(String path);

    /** The whole file as a string, empty when it does not exist. */
    Optional<String> read(String path);

    /** Creates the directory and any missing parents. */
    void mkdirs(String dir);

    /** Replaces the file atomically (tmp sibling + rename); creates parent directories. */
    void write(String path, String content);

    /** One {@code O_APPEND} write of {@code line + "\n"}; creates the file (and parents) when absent. */
    void appendLine(String path, String line);

    /**
     * Appends one row atomically, adding a newline first if the file does not end in one.
     */
    void appendRow(String path, String row);

    /** {@link #appendRow} for many rows with one staged copy and one rename: all land or none. */
    void appendRows(String path, List<String> rows);

    /** The file's size in bytes, 0 when it does not exist. */
    long size(String path);

    /**
     * Cuts the file back to {@code bytes} through tmp and rename, so readers never see a partial
     * truncate. A no-op when the file is absent or already that short.
     */
    void truncate(String path, long bytes);

    /** Deletes the file; a no-op when it does not exist. */
    void delete(String path);

    /** The absolute form of {@code path}, as the intent envelope's {@code targets} record it. */
    String absolute(String path);
}
