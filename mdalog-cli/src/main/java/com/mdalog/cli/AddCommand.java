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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.function.Function;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code mdalog add --type <t> --content <text> --workflow-id <id> [--section <s>]
 * [--relationships type:target,...] [--supersede <X> --justification <why>] [--amends <T>]
 * [--retracts <B>,<T>,<X>] [--standalone] [--native] [--graph <id>] [--workflow-dir <path>]
 * [--scope <root>]}.
 *
 * <p>Identity comes from {@link Sha256Identity} and {@link SidecarSequence}; on a numbered graph
 * the legacy number comes from {@link LegacyNumberMinter}. The mutex and the high-water marks live
 * in {@code <git common dir>/mdalog}, or {@code docs} outside a checkout. On a shallow clone an
 * address-keyed graph warns and a numbered graph refuses unless {@code MDALOG_ALLOW_STALE=1}.
 */
@Command(name = "add",
        mixinStandardHelpOptions = true,
        description = "Append one entry to the workflow's shard, with its identity sidecar record, intent and event.")
public final class AddCommand implements Callable<Integer> {

    @Option(names = "--type", paramLabel = "<type>", description = "Type name the graph declares (decision, question, ...).")
    String type;

    @Option(names = "--content", paramLabel = "<text>", description = "The entry's content, one row (no newlines).")
    String content;

    @Option(names = "--section", paramLabel = "<text>", description = "Section cell (default: —).")
    String section;

    @Option(names = "--relationships", paramLabel = "<type:target,...>", description = "Typed edges in cell order.")
    String relationships;

    @Option(names = "--workflow-id", paramLabel = "<id>", defaultValue = "${env:WORKFLOW_ID}",
            description = "Workflow id <slug>-<suffix>, e.g. pricing-7K2M9Q: lowercase words joined by hyphens, "
                    + "then six Crockford base-32 characters (0-9, A-Z without I, L, O, U), one per writer. "
                    + "Default: WORKFLOW_ID env.")
    String workflowId;

    @Option(names = "--workflow-dir", paramLabel = "<path>", description = "Intent journal dir (default: <scope>/.workflow/<id>).")
    Path workflowDir;

    @Option(names = "--graph", paramLabel = "<id>", description = "Graph id from <scope>/mdalog.config.json (default: sdlc / the single or default graph).")
    String graph;

    @Option(names = "--supersede", paramLabel = "<id>", description = "Emit @supersedes(<id>); requires --justification.")
    String supersede;

    @Option(names = "--justification", paramLabel = "<text>", description = "Prefixed onto the content as 'supersedes <id>: <text>. '.")
    String justification;

    @Option(names = "--amends", paramLabel = "<id>", description = "Emit @amends(<id>).")
    String amends;

    @Option(names = "--retracts", paramLabel = "<entry>,<type>,<target>", description = "Emit the @retracts tombstone.")
    String retracts;

    @Option(names = "--standalone", description = "Silence the typed-edge warning for an entry with no edges.")
    boolean standalone;

    @Option(names = "--native", description = "Also append the native JSONL record to <shardDir>/<workflow>.jsonl (off by default).")
    boolean nativeRecord;

    @Option(names = "--scope", paramLabel = "<root>", description = "Repo root (default: current directory).")
    Path scope;

    /** How the command reaches git; a test substitutes a scripted {@link GitFacade} here. */
    static Function<Path, GitFacade> gitFactory = GitFacade::new;

    @Override
    public Integer call() {
        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("{\"error\":\"scope does not exist\",\"details\":{\"scope\":" + Json.compact(root.toString()) + "}}");
            return 2;
        }
        try {
            FileCorpus corpus = new FileCorpus(root);
            FileSink sink = new FileSink(root);
            GitFacade git = gitFactory.apply(root);
            boolean fromConfig = corpus.isFile(GraphRegistry.CONFIG_FILE);
            GraphDef def = GraphRegistry.load(corpus).resolve(Optional.ofNullable(graph));
            Path coordDir = LegacyNumberMinter.coordDirFor(git);

            LegacyNumberMinter legacy = new LegacyNumberMinter(corpus, git, System.getenv(), System.err::println, coordDir);
            // The staleness guard; it runs after the flag checks, before the type resolves.
            Runnable stalenessGuard = () -> {
                if (!git.isShallow()) {
                    return;
                }
                if (EntryWriter.keyedByAddress(def)) {
                    String baseRef = Optional.ofNullable(System.getenv(LegacyNumberMinter.ENV_BASE_REF))
                            .filter(s -> !s.isEmpty()).orElse(LegacyNumberMinter.DEFAULT_BASE_REF);
                    System.err.println("mdalog add: emitting from a SHALLOW clone. The id is a content-address and is unaffected, "
                            + "but the register is not visible from here, so this decision may already have been recorded on "
                            + baseRef + ". Run 'git fetch --unshallow' to check.");
                } else {
                    legacy.refuseIfShallow();
                }
            };
            NumberMinter minter = (g, letter) -> {
                String id = legacy.nextId(g, letter);
                legacy.reserve(g, letter, Integer.parseInt(id.substring(id.lastIndexOf('-') + 1)));
                return id;
            };
            EntryWriter writer = new EntryWriter(corpus, sink, new Sha256Identity(), new SidecarSequence(corpus), minter,
                    Ulids.system(), Clock.systemUTC(), Optional.of(coordDir));

            AddRequest req = new AddRequest(type, content, section, relationships, workflowId,
                    Optional.ofNullable(workflowDir).map(p -> p.toAbsolutePath().normalize().toString()),
                    supersede, justification, amends, retracts, standalone, nativeRecord);
            EntryWriter.Result result = writer.write(def, fromConfig, req, stalenessGuard);
            for (String w : result.warnings()) {
                System.err.println(w);
            }
            System.out.println(result.stdoutJson());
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
}
