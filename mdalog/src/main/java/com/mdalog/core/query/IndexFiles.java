package com.mdalog.core.query;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Optional;

/**
 * Every file the query commands open ({@code mdalog.config.json} and index files) is read through
 * here, so a test can install a recording implementation. The default is the filesystem;
 * {@link #current} is process-wide because {@link IndexStore} and {@link QueryRegistry} are static.
 */
public interface IndexFiles {

    /** What identifies a file's content for the caches: a rebuilt index changes its mtime or size. */
    record Stat(Path path, long mtimeNanos, long size) {
    }

    IndexFiles FILESYSTEM = new IndexFiles() {
        @Override
        public Optional<Stat> stat(Path file) {
            try {
                BasicFileAttributes a = Files.readAttributes(file, BasicFileAttributes.class);
                if (!a.isRegularFile()) {
                    return Optional.empty();
                }
                return Optional.of(new Stat(file, a.lastModifiedTime().to(java.util.concurrent.TimeUnit.NANOSECONDS), a.size()));
            } catch (IOException e) {
                return Optional.empty();
            }
        }

        @Override
        public byte[] read(Path file) throws IOException {
            return Files.readAllBytes(file);
        }
    };

    /** The implementation in use; a test swaps in a recording one and restores this afterwards. */
    Holder HOLDER = new Holder();

    /** A mutable slot (an interface field is final). */
    final class Holder {
        private volatile IndexFiles files = FILESYSTEM;

        private Holder() {
        }
    }

    static IndexFiles current() {
        return HOLDER.files;
    }

    static void install(IndexFiles files) {
        HOLDER.files = files;
    }

    /** One {@code stat}: empty when the path is not an existing regular file. */
    Optional<Stat> stat(Path file);

    /** The file's bytes; decoding is the caller's (jq reads UTF-8 with U+FFFD for malformed input). */
    byte[] read(Path file) throws IOException;

    /** True when the path is an existing regular file. */
    default boolean isFile(Path file) {
        return stat(file).isPresent();
    }
}
