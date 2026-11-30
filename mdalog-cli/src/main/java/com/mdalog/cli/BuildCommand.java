package com.mdalog.cli;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.fold.FoldException;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.index.IndexEnvelope;
import com.mdalog.core.index.IndexWriter;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.Json;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code mdalog build --graph <id> --scope <root> --out <file>}: builds a graph's index
 * envelope and writes it to {@code --out}.
 *
 * <p>{@code --annotations} defaults to {@code annotations.json} beside {@code --out}; it is only
 * ever merged for the sdlc graph, so a prefixed build next to a real {@code index/annotations.json}
 * is not tripped by it.
 */
@Command(name = "build",
        mixinStandardHelpOptions = true,
        description = "Build a graph's index envelope from its declared markdown sources and shards.")
public final class BuildCommand implements Callable<Integer> {

    @Option(names = "--graph", paramLabel = "<id>",
            description = "Graph id from <scope>/mdalog.config.json (default: the single or default graph; "
                    + "'sdlc' works without a config).")
    String graph;

    @Option(names = "--scope", paramLabel = "<root>", description = "Repo root (default: current directory).")
    Path scope;

    @Option(names = "--out", paramLabel = "<file>",
            description = "Output file (default: the graph's declared index path under <scope>).")
    Path out;

    @Option(names = "--annotations", paramLabel = "<file>",
            description = "annotations.json to merge as occurrences (default: annotations.json next to --out; sdlc only).")
    Path annotations;

    @Override
    public Integer call() {
        Path root = (scope == null ? Path.of("") : scope).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            System.err.println("{\"error\":\"scope does not exist\",\"details\":{\"scope\":" + Json.compact(root.toString()) + "}}");
            return 2;
        }
        try {
            FileCorpus corpus = new FileCorpus(root);
            GraphDef def = GraphRegistry.resolveBuild(corpus, Optional.ofNullable(graph));
            Path target = out != null ? out.toAbsolutePath() : root.resolve(def.index());
            Path ann = annotations != null ? annotations.toAbsolutePath() : target.resolveSibling("annotations.json");
            IndexBuilder.Result result = IndexBuilder.build(def, corpus, Instant.now(), Optional.of(ann));
            for (String w : result.warnings()) {
                System.err.println("[mdalog build] warning: " + w); // a stable tag: consumers grep stderr for it
            }
            IndexEnvelope env = result.envelope();
            for (Map<String, Object> fr : env.forwardReferences()) {
                System.err.println("WARN: forward entry reference: " + fr.get("id") + " (not in mdalog)");
            }
            IndexWriter.write(env, target);
            return 0;
        } catch (ConfigException e) {
            System.err.println(e.envelope());
            return 2;
        } catch (FoldException e) {
            System.err.println(e.envelope());
            return 3;
        } catch (RuntimeException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage() == null ? e.toString() : e.getMessage()) + "}");
            return 3;
        }
    }
}
