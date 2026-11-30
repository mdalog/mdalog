package com.mdalog.core.io;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** {@link Corpus} over a directory on disk, rooted at the scope. */
public final class FileCorpus implements Corpus {

    /** LC_ALL=C order: compares UTF-8 bytes. */
    public static final Comparator<String> C_ORDER = (a, b) -> Arrays.compareUnsigned(
            a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));

    /** Directories the recursive glob fallback never descends into. */
    static final Set<String> SKIPPED_DIRS = Set.of("node_modules", "target");

    private final Path root;

    public FileCorpus(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    @Override
    public Optional<Path> scopeRoot() {
        return Optional.of(root);
    }

    @Override
    public boolean isFile(String relPath) {
        return Files.isRegularFile(root.resolve(relPath));
    }

    @Override
    public List<String> lines(String relPath) {
        return readLines(root.resolve(relPath), relPath);
    }

    @Override
    public Optional<List<String>> linesAt(Path absolute) {
        if (!Files.isRegularFile(absolute)) {
            return Optional.empty();
        }
        return Optional.of(readLines(absolute, absolute.toString()));
    }

    @Override
    public Optional<String> textAt(Path absolute) {
        if (!Files.isRegularFile(absolute)) {
            return Optional.empty();
        }
        try {
            return Optional.of(decode(Files.readAllBytes(absolute)));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + absolute + ": " + e.getMessage(), e);
        }
    }

    private static List<String> readLines(Path file, String label) {
        try {
            return splitLines(decode(Files.readAllBytes(file)));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + label + ": " + e.getMessage(), e);
        }
    }

    /** UTF-8 with U+FFFD for malformed input. */
    static String decode(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalStateException("REPLACE decoder cannot fail", e);
        }
    }

    /** Splits on LF only; a final LF closes the last line instead of opening an empty one. */
    static List<String> splitLines(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        String[] parts = text.split("\n", -1);
        int n = parts.length;
        if (n > 0 && parts[n - 1].isEmpty()) {
            n--;
        }
        return Arrays.asList(parts).subList(0, n);
    }

    @Override
    public List<String> filesIn(String relDir, String suffix) {
        Path dir = root.resolve(relDir);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String name = p.getFileName().toString();
                if (name.endsWith(suffix) && !name.startsWith(".") && Files.isRegularFile(p)) {
                    out.add(relDir + "/" + name);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + relDir + ": " + e.getMessage(), e);
        }
        out.sort(C_ORDER);
        return out;
    }

    @Override
    public List<String> dirsIn(String relDir) {
        Path dir = root.resolve(relDir);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String name = p.getFileName().toString();
                if (!name.startsWith(".") && Files.isDirectory(p)) {
                    out.add(name);
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("cannot list " + relDir + ": " + e.getMessage(), e);
        }
        out.sort(C_ORDER);
        return out;
    }

    @Override
    public Optional<List<String>> gitTracked(String pathspec) {
        try {
            String probe = run("git", "rev-parse", "--is-inside-work-tree");
            if (probe == null) {
                return Optional.empty();
            }
            String out = run("git", "ls-files", pathspec);
            if (out == null) {
                return Optional.of(List.of());
            }
            List<String> files = new ArrayList<>();
            for (String line : splitLines(out)) {
                if (!line.isEmpty()) {
                    files.add(line);
                }
            }
            return Optional.of(files);
        } catch (IOException e) {
            return Optional.empty(); // no git binary
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /** Runs a command at the root; stdout on exit 0, null on non-zero exit or timeout. */
    private String run(String... cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).directory(root.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try {
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(60, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            return p.exitValue() == 0 ? new String(out, StandardCharsets.UTF_8) : null;
        } finally {
            if (p.isAlive()) {
                p.destroyForcibly();
            }
        }
    }

    @Override
    public List<String> findNamed(String fileName) {
        List<String> out = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    String name = dir.getFileName() == null ? "" : dir.getFileName().toString();
                    if (!dir.equals(root) && (name.startsWith(".") || SKIPPED_DIRS.contains(name))) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (attrs.isRegularFile() && file.getFileName().toString().equals(fileName)) {
                        out.add(root.relativize(file).toString().replace('\\', '/'));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("cannot walk " + root + ": " + e.getMessage(), e);
        }
        out.sort(C_ORDER);
        return out;
    }
}
