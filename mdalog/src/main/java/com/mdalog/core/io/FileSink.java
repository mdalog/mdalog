package com.mdalog.core.io;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Optional;

/** {@link Sink} over a directory on disk, rooted at the scope. */
public final class FileSink implements Sink {

    private final Path root;

    public FileSink(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    private Path at(String path) {
        return root.resolve(path);
    }

    @Override
    public boolean exists(String path) {
        return Files.exists(at(path));
    }

    @Override
    public Optional<String> read(String path) {
        Path p = at(path);
        if (!Files.isRegularFile(p)) {
            return Optional.empty();
        }
        try {
            return Optional.of(FileCorpus.decode(Files.readAllBytes(p)));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void mkdirs(String dir) {
        try {
            Files.createDirectories(at(dir));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot create " + dir + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void write(String path, String content) {
        Path target = at(path);
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp." + ProcessHandle.current().pid());
        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            rename(tmp, target);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException("cannot write " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void appendLine(String path, String line) {
        Path target = at(path);
        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            Files.write(target, (line + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot append to " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void appendRow(String path, String row) {
        appendRows(path, List.of(row));
    }

    @Override
    public void appendRows(String path, List<String> rows) {
        Path target = at(path);
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp." + ProcessHandle.current().pid());
        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            byte[] staged = Files.isRegularFile(target) ? Files.readAllBytes(target) : new byte[0];
            boolean needsNewline = staged.length > 0 && staged[staged.length - 1] != '\n';
            try (var out = Files.newOutputStream(tmp)) {
                out.write(staged);
                if (needsNewline) {
                    out.write('\n');
                }
                // One staged copy and one rename, so all rows land or none do.
                for (String row : rows) {
                    out.write((row + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            rename(tmp, target);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException("cannot append rows to " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public long size(String path) {
        Path p = at(path);
        if (!Files.isRegularFile(p)) {
            return 0;
        }
        try {
            return Files.size(p);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot size " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void truncate(String path, long bytes) {
        Path target = at(path);
        if (!Files.isRegularFile(target)) {
            return;
        }
        Path tmp = target.resolveSibling(target.getFileName() + ".rollback." + ProcessHandle.current().pid());
        try {
            if (Files.size(target) <= bytes) {
                return;
            }
            byte[] keep = new byte[(int) bytes];
            try (var in = Files.newInputStream(target)) {
                int read = 0;
                while (read < keep.length) {
                    int n = in.read(keep, read, keep.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
            }
            Files.write(tmp, keep);
            rename(tmp, target);
        } catch (IOException e) {
            deleteQuietly(tmp);
            throw new UncheckedIOException("cannot truncate " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public void delete(String path) {
        deleteQuietly(at(path));
    }

    @Override
    public String absolute(String path) {
        return at(path).toAbsolutePath().normalize().toString();
    }

    /** Renames over the target, atomically where the filesystem supports it. */
    private static void rename(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteQuietly(Path p) {
        try {
            Files.deleteIfExists(p);
        } catch (IOException ignored) {
            // a file that cannot be deleted is left in place
        }
    }
}
