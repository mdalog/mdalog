package com.mdalog.cli;

import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.inputs.IdentitySidecar;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Unmatched;

/**
 * {@code mdalog identity <compute|seq-for|record>}; exit codes 0 ok, 2 invocation, 3 infra.
 *
 * <pre>
 * mdalog identity compute --workflow &lt;id&gt; --seq &lt;n&gt; --content-file &lt;path&gt;
 * mdalog identity seq-for --workflow &lt;id&gt;
 * mdalog identity record  --workflow &lt;id&gt; --seq &lt;n&gt; --content-file &lt;path&gt; --id &lt;entry-id&gt; [--type &lt;t&gt;]
 * </pre>
 *
 * <p>An empty {@code --workflow} is a valid hash input for {@code compute} but an error for
 * {@code record}, which turns it into a filename, so {@code compute} tests the flag's presence.
 * The sequence is hashed as the string the caller spelled; only {@code record} parses it, because
 * the sidecar stores {@code seq} as a number. {@code --content-file} is hashed raw, trailing
 * newline included, so it is read through {@link com.mdalog.core.io.Corpus#textAt} rather than
 * the line split.
 *
 * <p>{@code --scope} is the repo root that a relative {@code MDALOG_IDENTITY_DIR} (or the
 * {@code docs/entry-identity} default) resolves against; a {@code --content-file} path resolves
 * against the working directory.
 */
@Command(name = "identity",
        description = "Content-address an entry: compute, seq-for, record.")
public final class IdentityCommand implements Callable<Integer> {

    @Unmatched
    List<String> argv = new ArrayList<>();

    @Override
    public Integer call() {
        List<String> args = new ArrayList<>(argv);
        String command = args.isEmpty() ? "" : args.remove(0);

        String workflow = "";
        boolean workflowSet = false;
        String seq = "";
        String contentFile = "";
        String entryId = "";
        String entryType = "";
        Path scope = null;
        for (int i = 0; i < args.size(); i++) {
            String arg = args.get(i);
            String value = i + 1 < args.size() ? args.get(i + 1) : "";
            switch (arg) {
                case "--workflow" -> {
                    workflow = value;
                    workflowSet = true;
                    i++;
                }
                case "--seq" -> {
                    seq = value;
                    i++;
                }
                case "--content-file" -> {
                    contentFile = value;
                    i++;
                }
                case "--id" -> {
                    entryId = value;
                    i++;
                }
                case "--type" -> {
                    entryType = value;
                    i++;
                }
                case "--scope" -> {
                    scope = Path.of(value);
                    i++;
                }
                default -> {
                    return fail(2, "unknown argument '" + arg + "'");
                }
            }
        }

        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        FileCorpus corpus = new FileCorpus(root);
        try {
            switch (command) {
                case "compute" -> {
                    System.out.println(compute(corpus, workflowSet, workflow, seq, contentFile));
                    return 0;
                }
                case "seq-for" -> {
                    if (workflow.isEmpty()) {
                        throw new Refusal(2, "--workflow is required");
                    }
                    System.out.println(new SidecarSequence(corpus, IdentitySidecar.dir()).nextSeq(workflow));
                    return 0;
                }
                case "record" -> {
                    return record(corpus, root, workflowSet, workflow, seq, contentFile, entryId, entryType);
                }
                case "", "-h", "--help" -> {
                    System.out.print(HELP);
                    return command.isEmpty() ? 2 : 0;
                }
                default -> {
                    return fail(2, "unknown command '" + command + "'");
                }
            }
        } catch (Refusal e) {
            return fail(e.code, e.getMessage());
        }
    }

    /** {@code compute}: the argument checks in order, then the digest over the raw bytes. */
    private String compute(FileCorpus corpus, boolean workflowSet, String workflow, String seq, String contentFile) {
        if (!workflowSet) {
            throw new Refusal(2, "--workflow is required");
        }
        if (seq.isEmpty()) {
            throw new Refusal(2, "--seq is required");
        }
        Path file = contentFile.isEmpty() ? null : Path.of(contentFile).toAbsolutePath().normalize();
        if (file == null || !Files.isReadable(file)) {
            throw new Refusal(2, "--content-file must be readable");
        }
        String content = corpus.textAt(file).orElseThrow(() -> new Refusal(2, "--content-file must be readable"));
        return new Sha256Identity().address(workflow, seq, content);
    }

    /** {@code record}: the sidecar line, appended, then the address on stdout. */
    private int record(FileCorpus corpus, Path root, boolean workflowSet, String workflow, String seq,
                       String contentFile, String entryId, String entryType) {
        if (entryId.isEmpty()) {
            throw new Refusal(2, "--id is required");
        }
        if (workflow.isEmpty()) {
            throw new Refusal(2, "--workflow must be non-empty to record");
        }
        String address = compute(corpus, workflowSet, workflow, seq, contentFile);
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("hash", address);
        line.put("id", entryId);
        line.put("workflow_id", workflow);
        try {
            line.put("seq", Long.parseLong(seq.trim()));
        } catch (NumberFormatException e) {
            // A sequence that is not a number is reported as the append failing.
            throw new Refusal(3, "could not append to identity sidecar");
        }
        if (!entryType.isEmpty()) {
            // Omitted rather than written empty, so a reader can tell "not declared" (fall back to
            // the id's letter) from "declared as nothing".
            line.put("type", entryType);
        }
        String dir = IdentitySidecar.dir();
        FileSink sink = new FileSink(root);
        try {
            sink.mkdirs(dir);
        } catch (RuntimeException e) {
            throw new Refusal(3, "cannot create identity dir");
        }
        try {
            sink.appendLine(dir + "/" + workflow + ".jsonl", Json.compact(line));
        } catch (RuntimeException e) {
            throw new Refusal(3, "could not append to identity sidecar");
        }
        System.out.println(address);
        return 0;
    }

    /** A refusal: a one-key error envelope on stderr and the exit code. */
    static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final int code;

        Refusal(int code, String message) {
            super(message, null, false, false);
            this.code = code;
        }
    }

    /** The usage text: printed for {@code --help} and for a missing verb. */
    static final String HELP = """
            mdalog identity

            Content-address for an entry.

            sha256 over the JSON object {w, s, c} = (workflow_id, sequence, content),
            truncated to 12 hex characters and prefixed `entry_`. Salted, not content-only:
            the salt makes uniqueness structural rather than probabilistic, so two agents
            on two clones cannot collide by construction, with no coordination and no
            shared counter.

            Usage:
              mdalog identity compute --workflow <id> --seq <n> --content-file <path>
              mdalog identity seq-for --workflow <id>          # next sequence number
              mdalog identity record  --workflow <id> --seq <n> --content-file <path> --id <entry-id> [--type <t>]

            Exit: 0 ok - 2 invocation error - 3 infra error
            """;

    private static int fail(int code, String error) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", error);
        System.err.println(Json.compact(out));
        return code;
    }
}
