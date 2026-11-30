package com.mdalog.cli;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.identity.Sha256Identity;
import com.mdalog.core.identity.SidecarSequence;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.FileSink;
import com.mdalog.core.io.GitFacade;
import com.mdalog.core.io.Json;
import com.mdalog.core.mint.LegacyNumberMinter;
import com.mdalog.core.mint.MintException;
import com.mdalog.core.mint.NumberMinter;
import com.mdalog.core.write.AddRequest;
import com.mdalog.core.write.EntryWriter;
import com.mdalog.core.write.Ulids;
import com.mdalog.core.write.WriteException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Function;
import java.util.regex.Pattern;
import picocli.CommandLine.Command;
import picocli.CommandLine.Unmatched;

/**
 * {@code mdalog bundle --workflow-id <id> [--workflow-dir <path>] [--graph <id>] [--scope <root>]}
 * with the JSON array of specs on stdin; exit codes 0 committed, 2 invocation, 3 infra.
 *
 * <p>The argv is parsed here rather than declared to picocli so that an unknown argument gets
 * {@code {"error":"unknown arg","details":{"arg":"…"}}}, exit 2.
 *
 * <p>Validation runs in two passes, which is observable when a bundle is wrong in two ways: every
 * spec's shape first, then every relationship token, each slot by slot. Only then does
 * {@link EntryWriter#writeBundle} take the mutex and write the bundle in one append, rolling back
 * to the pre-bundle bytes if anything fails midway.
 */
@Command(name = "bundle",
        description = "Append N entries to one workflow's shard atomically, from a JSON array of specs on stdin.")
public final class BundleCommand implements Callable<Integer> {

    /** The types a bundle spec may carry; the graph must declare the type as well. */
    static final List<String> BUNDLE_TYPES = List.of("decision", "principle", "question", "finding", "thesis", "observation");
    static final Pattern WORKFLOW_ID = Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*-[0-9A-HJKMNP-TV-Z]{6}$");
    static final Pattern EDGE_TYPE = Pattern.compile("^[a-z][a-z-]*$");
    static final Pattern SIBLING = Pattern.compile("^#[0-9]+$");
    /**
     * A relationship target: an unprefixed id such as {@code D-12} or a content-address. A
     * graph-prefixed id such as {@code PD-D-01} does not match.
     */
    static final Pattern TARGET = Pattern.compile("^([DPQTFO]-[0-9]+|entry_[0-9a-f]{12})$");

    /** The mid-bundle crash hook the rollback tests drive; production callers never set it. */
    static final String CRASH_HOOK = "BUNDLE_CRASH_AFTER_N";

    @Unmatched
    List<String> argv = new ArrayList<>();

    /** How the command reaches git; a test substitutes a scripted {@link GitFacade} here. */
    static Function<Path, GitFacade> gitFactory = GitFacade::new;

    /** The crash hook's value; a seam because an in-process test has no environment to set. */
    static java.util.function.Supplier<String> crashHookValue = () -> System.getenv(CRASH_HOOK);

    @Override
    public Integer call() {
        String workflowId = Optional.ofNullable(System.getenv("WORKFLOW_ID")).orElse("");
        String workflowDir = null;
        String graph = null;
        Path scope = null;
        for (int i = 0; i < argv.size(); i++) {
            String arg = argv.get(i);
            String value = i + 1 < argv.size() ? argv.get(i + 1) : "";
            switch (arg) {
                case "--workflow-id" -> {
                    workflowId = value;
                    i++;
                }
                case "--workflow-dir" -> {
                    workflowDir = value;
                    i++;
                }
                case "--graph" -> {
                    graph = value;
                    i++;
                }
                case "--scope" -> {
                    scope = Path.of(value);
                    i++;
                }
                default -> {
                    return fail(2, "unknown arg", details("arg", arg));
                }
            }
        }
        if (workflowId.isEmpty()) {
            return fail(2, "--workflow-id required (or WORKFLOW_ID env)");
        }
        if (!WORKFLOW_ID.matcher(workflowId).matches()) {
            return fail(2, "invalid workflow_id (expected compound <slug>-<6-char-ULID-suffix>)", details("got", workflowId));
        }
        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            return fail(2, "scope does not exist", details("scope", root.toString()));
        }
        if (System.console() != null) {
            // A bundle read from a terminal is a caller that forgot the envelope.
            return fail(2, "stdin envelope required: JSON array of entry specs");
        }

        List<Object> specs;
        try {
            Object parsed = Json.parse(new String(System.in.readAllBytes(), StandardCharsets.UTF_8));
            if (!(parsed instanceof List<?>)) {
                return fail(2, "stdin must be a JSON array of entry specs");
            }
            specs = Json.asArray(parsed, "stdin");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (IllegalArgumentException e) {
            return fail(2, "stdin must be a JSON array of entry specs");
        }
        if (specs.isEmpty()) {
            return fail(2, "bundle must contain at least one spec");
        }

        try {
            FileCorpus corpus = new FileCorpus(root);
            FileSink sink = new FileSink(root);
            GitFacade git = gitFactory.apply(root);
            boolean fromConfig = corpus.isFile(GraphRegistry.CONFIG_FILE);
            GraphDef def = GraphRegistry.load(corpus).resolve(Optional.ofNullable(graph));

            // Pass 1: the per-spec shape, slot by slot, before anything is resolved.
            List<Spec> parsedSpecs = new ArrayList<>();
            for (int i = 0; i < specs.size(); i++) {
                Object value = specs.get(i);
                Map<String, Object> spec = value instanceof Map<?, ?> ? Json.asObject(value, "spec") : Map.of();
                String type = string(spec.get("type"));
                String content = string(spec.get("content"));
                String section = spec.get("section") instanceof String s ? s : AddRequest.DEFAULT_SECTION;
                if (!def.types().containsKey(type) || !BUNDLE_TYPES.contains(type)) {
                    return fail(2, "invalid type at slot " + (i + 1), details("got", type));
                }
                if (content.isEmpty()) {
                    return fail(2, "content required at slot " + (i + 1));
                }
                if (content.contains("\n")) {
                    return fail(2, "content must not contain newlines at slot " + (i + 1));
                }
                if (section.contains("\n")) {
                    return fail(2, "section must not contain newlines at slot " + (i + 1));
                }
                Object rels = spec.get("relationships");
                if (rels != null && !(rels instanceof List<?>)) {
                    return fail(2, "relationships must be an array at slot " + (i + 1));
                }
                parsedSpecs.add(new Spec(type, content, section,
                        rels == null ? List.of() : Json.asArray(rels, "relationships")));
            }

            // Pass 2: every relationship token, slot by slot. `#N` stays a placeholder here (the ids do
            // not exist yet), but its range is already checkable, so an out-of-range sibling fails with
            // nothing on disk.
            List<List<String>> tokens = new ArrayList<>();
            for (Spec spec : parsedSpecs) {
                List<String> resolved = new ArrayList<>();
                for (Object rel : spec.relationships()) {
                    String token = token(rel).strip();
                    if (token.isEmpty()) {
                        continue;
                    }
                    // The type is what precedes the first colon, the target what follows the last. With no colon
                    // both are the whole token, so a bare `supports` is a malformed target, not a malformed type.
                    String type = token.contains(":") ? token.substring(0, token.indexOf(':')) : token;
                    String target = token.substring(token.lastIndexOf(':') + 1);
                    if (!EDGE_TYPE.matcher(type).matches()) {
                        return fail(2, "malformed relationship type", details("got", token));
                    }
                    if (SIBLING.matcher(target).matches()) {
                        int idx = Integer.parseInt(target.substring(1));
                        if (idx < 1 || idx > parsedSpecs.size()) {
                            Map<String, Object> d = new LinkedHashMap<>();
                            d.put("ref", target);
                            d.put("bundle_size", parsedSpecs.size());
                            return fail(2, "sibling reference out of range", d);
                        }
                    } else if (!TARGET.matcher(target).matches()) {
                        return fail(2, "malformed relationship target", details("got", token));
                    }
                    resolved.add(type + ":" + target);
                }
                tokens.add(resolved);
            }

            String dir = workflowDir == null ? null : Path.of(workflowDir).toAbsolutePath().normalize().toString();
            List<AddRequest> authored = new ArrayList<>();
            for (int i = 0; i < parsedSpecs.size(); i++) {
                authored.add(request(parsedSpecs.get(i), tokens.get(i), workflowId, dir));
            }

            Path coordDir = LegacyNumberMinter.coordDirFor(git);
            LegacyNumberMinter legacy = new LegacyNumberMinter(corpus, git, System.getenv(), System.err::println, coordDir);
            NumberMinter minter = (g, letter) -> {
                String id = legacy.nextId(g, letter);
                legacy.reserve(g, letter, Integer.parseInt(id.substring(id.lastIndexOf('-') + 1)));
                return id;
            };
            EntryWriter writer = new EntryWriter(corpus, sink, new Sha256Identity(), new SidecarSequence(corpus), minter,
                    Ulids.system(), Clock.systemUTC(), Optional.of(coordDir));
            Runnable stalenessGuard = () -> {
                if (git.isShallow() && !EntryWriter.keyedByAddress(def)) {
                    legacy.refuseIfShallow();
                }
            };
            final String wf = workflowId;
            final String wdir = dir;
            EntryWriter.SiblingBinder binder = ids -> {
                crashHook(ids);
                List<AddRequest> bound = new ArrayList<>();
                for (int i = 0; i < parsedSpecs.size(); i++) {
                    List<String> edges = new ArrayList<>();
                    for (String token : tokens.get(i)) {
                        String type = token.substring(0, token.indexOf(':'));
                        String target = token.substring(token.indexOf(':') + 1);
                        edges.add(type + ":" + (target.startsWith("#") ? ids.get(Integer.parseInt(target.substring(1)) - 1) : target));
                    }
                    bound.add(request(parsedSpecs.get(i), edges, wf, wdir));
                }
                return bound;
            };

            List<EntryWriter.Result> results = writer.writeBundle(def, fromConfig, authored, stalenessGuard, binder);
            List<Map<String, Object>> entries = new ArrayList<>();
            for (EntryWriter.Result result : results) {
                for (String warning : result.warnings()) {
                    System.err.println(warning);
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", result.id());
                row.put("intent_id", result.intentId());
                entries.add(row);
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("status", "committed");
            out.put("entries", entries);
            System.out.println(Json.compact(out));
            return 0;
        } catch (WriteException e) {
            for (String line : e.stderrLines()) {
                System.err.println(line);
            }
            return e.exitCode();
        } catch (ConfigException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage()) + "}");
            return 2;
        } catch (MintException e) {
            System.err.println(e.stderrLine());
            return 3;
        } catch (RuntimeException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage() == null ? e.toString() : e.getMessage()) + "}");
            return 3;
        }
    }

    /** One validated spec, before its siblings are known. */
    private record Spec(String type, String content, String section, List<Object> relationships) {
    }

    private static AddRequest request(Spec spec, List<String> edges, String workflowId, String workflowDir) {
        AddRequest req = new AddRequest(spec.type(), spec.content(), spec.section(), String.join(",", edges),
                workflowId, Optional.ofNullable(workflowDir), "", "", "", "", true, false);
        return req;
    }

    /**
     * {@code BUNDLE_CRASH_AFTER_N}, the test-only hook: fails the bundle at the first slot whose
     * 1-based index exceeds N, from inside the binder (before the genesis event).
     */
    private static void crashHook(List<String> ids) {
        String after = crashHookValue.get();
        if (after == null || after.isEmpty()) {
            return;
        }
        int n;
        try {
            n = Integer.parseInt(after);
        } catch (NumberFormatException e) {
            return;
        }
        if (ids.size() > n && n >= 0) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("slot", n + 1);
            d.put("entry_id", ids.get(n));
            throw new WriteException(3, List.of("{\"error\":\"simulated crash hook\",\"details\":" + Json.compact(d) + "}"));
        }
    }

    /** A relationship as the CLI accepts it: the bare {@code type:target} string or the MCP object. */
    private static String token(Object rel) {
        if (rel instanceof Map<?, ?> m) {
            return string(m.get("type")) + ":" + string(m.get("target"));
        }
        return rel == null ? "" : String.valueOf(rel);
    }

    private static String string(Object value) {
        return value instanceof String s ? s : "";
    }

    private static Map<String, Object> details(String key, Object value) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put(key, value);
        return d;
    }

    private static int fail(int code, String error) {
        return fail(code, error, null);
    }

    private static int fail(int code, String error, Map<String, Object> details) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error", error);
        if (details != null) {
            out.put("details", details);
        }
        System.err.println(Json.compact(out));
        return code;
    }
}
