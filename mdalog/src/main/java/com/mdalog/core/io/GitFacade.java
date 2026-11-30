package com.mdalog.core.io;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * The git reads outside the index build (the staleness guards, the MCP greps), kept in one class
 * so a boundary test can see them. Each call runs git at the root with a 60 s timeout; a missing
 * git binary or a non-zero exit reads as no answer, except in {@link #grepLinesExtended}, which
 * needs the exit code. Methods are overridable so tests can script a facade without a checkout.
 *
 * <p>Stdout is drained on a helper thread while the parent waits, so a full pipe cannot block
 * either side, and output beyond {@link #MAX_STDOUT_BYTES} counts as a failed read.
 */
public class GitFacade {

    /** Cap on one git read's stdout, so a pathological read fails instead of exhausting the heap. */
    static final int MAX_STDOUT_BYTES = 64 * 1024 * 1024;

    /** How long the child may run before {@code destroyForcibly}. */
    private static final long TIMEOUT_SECONDS = 60;

    /** How long the drain may take to finish copying after the child exited. */
    private static final long DRAIN_GRACE_SECONDS = 10;

    private final Path root;

    public GitFacade(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    /** {@code git rev-parse --is-shallow-repository} prints {@code true}. */
    public boolean isShallow() {
        return run("rev-parse", "--is-shallow-repository").map(String::strip).filter("true"::equals).isPresent();
    }

    /**
     * {@code git rev-parse --verify -q --end-of-options <ref>} succeeds. {@code --end-of-options}
     * keeps a ref starting with a dash from being read as an option; {@code git grep} does not
     * accept it before a revision, so {@link #grepAtRef} omits it.
     */
    public boolean refExists(String ref) {
        return run("rev-parse", "--verify", "-q", "--end-of-options", ref).isPresent();
    }

    /**
     * {@code git grep -h -E <pattern> <ref> -- <pathspec>}: the matching lines on that ref, without
     * file names. Empty when nothing matches or the ref cannot be read.
     */
    public List<String> grepAtRef(String ref, String extendedRegex, String pathspec) {
        return run("grep", "-h", "-E", extendedRegex, ref, "--", pathspec)
                .map(GitFacade::lines).orElse(List.of());
    }

    /** {@code git grep -q --untracked -E <pattern> -- <pathspec>} against the work tree. */
    public boolean grepWorkTree(String extendedRegex, String pathspec) {
        return run("grep", "-q", "--untracked", "-E", extendedRegex, "--", pathspec).isPresent();
    }

    /**
     * {@code git grep -n -F --untracked -- <literal>}: {@code <path>:<line>:<text>} for every hit in
     * the work tree, untracked files included; empty when nothing matches.
     */
    public List<String> grepLinesFixed(String literal) {
        return run("grep", "-n", "-F", "--untracked", "--", literal).map(GitFacade::lines).orElse(List.of());
    }

    /**
     * {@code git grep -n -E [--untracked] <pattern> [<ref>] -- <pathspec>...}: {@code <path>:<line>:<text>}
     * per hit, prefixed by git with {@code <ref>:} when a tree-ish is given.
     *
     * <p>Exit 1 is "no match", but other non-zero exits throw: an empty list for a mistyped ref
     * would wrongly say nothing references the entry.
     *
     * @param ref a tree-ish to read the files as of, or empty for the work tree ({@code --untracked})
     * @throws GitReadException on any exit code other than 0 and 1, and on a read that never happened
     */
    public List<String> grepLinesExtended(Optional<String> ref, String extendedRegex, List<String> pathspecs) {
        List<String> args = new ArrayList<>();
        args.add("grep");
        args.add("-n");
        args.add("-E");
        if (ref.isEmpty()) {
            args.add("--untracked");
        }
        args.add(extendedRegex);
        ref.ifPresent(args::add);
        args.add("--");
        args.addAll(pathspecs);
        Exec r = exec(args.toArray(String[]::new));
        if (r.exitCode() == 0) {
            return lines(r.stdout());
        }
        if (r.exitCode() == 1) {
            return List.of();
        }
        throw new GitReadException("git " + String.join(" ", args) + " failed"
                + (r.exitCode() == Exec.FAILED ? " (no answer: git missing, timed out, or output over the cap)"
                        : " with exit " + r.exitCode()), r.exitCode());
    }

    /** {@code git rev-parse --git-common-dir}, resolved against the root; empty outside a checkout. */
    public Optional<Path> commonDir() {
        return run("rev-parse", "--git-common-dir").map(String::strip).filter(s -> !s.isEmpty())
                .map(s -> root.resolve(s).normalize());
    }

    /** Runs {@code git <args>} at the root: stdout on exit 0, empty on non-zero exit, timeout or no git. */
    protected Optional<String> run(String... args) {
        Exec r = exec(args);
        return r.exitCode() == 0 ? Optional.of(r.stdout()) : Optional.empty();
    }

    /**
     * One git invocation's exit code and stdout. {@link #FAILED} means there was no answer: git did
     * not start, timed out, or exceeded {@link GitFacade#MAX_STDOUT_BYTES}.
     */
    public record Exec(int exitCode, String stdout) {

        /** Not a code git returns; the read did not happen. */
        public static final int FAILED = -1;

        static Exec failed() {
            return new Exec(FAILED, "");
        }
    }

    /** A git call with no trustworthy answer, for callers that must not read it as "none". */
    public static class GitReadException extends RuntimeException {

        private final int exitCode;

        public GitReadException(String message, int exitCode) {
            super(message);
            this.exitCode = exitCode;
        }

        /** git's exit code, or {@link Exec#FAILED}. */
        public int exitCode() {
            return exitCode;
        }
    }

    /** Runs {@code git <args>} at the root; {@link #run} delegates here, so tests can override it. */
    protected Exec exec(String... args) {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "git";
        System.arraycopy(args, 0, cmd, 1, args.length);
        Process p;
        try {
            p = new ProcessBuilder(cmd).directory(root.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            return Exec.failed();
        }
        // Drain on another thread: reading first would block for as long as the child runs, and
        // waiting first would wedge a child that filled the pipe buffer.
        Drain drain = Drain.start(p.getInputStream());
        try {
            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return Exec.failed();
            }
            // The child is gone, so the drain has at most a pipe buffer left to copy.
            if (!drain.finish(DRAIN_GRACE_SECONDS)) {
                return Exec.failed();
            }
            return new Exec(p.exitValue(), drain.text());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Exec.failed();
        } finally {
            if (p.isAlive()) {
                p.destroyForcibly();
            }
        }
    }

    /**
     * Copies a child's stdout to a capped buffer on a daemon thread. Past the cap it keeps reading
     * and discarding, so the child can still exit; the call then reports a failed read.
     */
    private static final class Drain implements Runnable {

        private final InputStream in;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private final Thread thread;
        private volatile boolean overflowed;
        private volatile boolean broken;

        private Drain(InputStream in) {
            this.in = in;
            this.thread = new Thread(this, "git-stdout-drain");
            this.thread.setDaemon(true);
        }

        static Drain start(InputStream in) {
            Drain d = new Drain(in);
            d.thread.start();
            return d;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try (InputStream stream = in) {
                int n;
                while ((n = stream.read(chunk)) >= 0) {
                    if (overflowed) {
                        continue;
                    }
                    if (buffer.size() + n > MAX_STDOUT_BYTES) {
                        overflowed = true;
                        buffer.reset();
                        continue;
                    }
                    buffer.write(chunk, 0, n);
                }
            } catch (IOException e) {
                broken = true;
            }
        }

        /** Joins the drain; false when it did not finish in time, broke, or overran the cap. */
        boolean finish(long seconds) throws InterruptedException {
            thread.join(TimeUnit.SECONDS.toMillis(seconds));
            if (thread.isAlive()) {
                thread.interrupt();
                return false;
            }
            return !overflowed && !broken;
        }

        String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    private static List<String> lines(String out) {
        List<String> result = new ArrayList<>();
        for (String line : out.split("\n", -1)) {
            if (!line.isEmpty()) {
                result.add(line);
            }
        }
        return result;
    }
}
