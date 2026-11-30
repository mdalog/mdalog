package com.mdalog.cli;

import com.mdalog.core.config.ConfigException;
import com.mdalog.core.config.GraphDef;
import com.mdalog.core.config.GraphRegistry;
import com.mdalog.core.fold.FoldException;
import com.mdalog.core.index.IndexBuilder;
import com.mdalog.core.io.FileCorpus;
import com.mdalog.core.io.Json;
import com.mdalog.core.validate.LineageValidator;
import com.mdalog.core.validate.LineageValidator.Violation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

/**
 * {@code mdalog validate --graph <id> [--scope <root>]}: a read-only audit of the
 * {@code supersedes} lineage ({@link LineageValidator}). Neither the fold nor the write-time
 * pre-checks catch a cycle; this reports cycles and double-supersede conflicts without changing
 * {@code build} or the write path.
 */
@Command(name = "validate",
        mixinStandardHelpOptions = true,
        description = "Audit the supersedes lineage for cycles and double-supersede conflicts (read-only).")
public final class ValidateCommand implements Callable<Integer> {

    @Option(names = "--graph", paramLabel = "<id>",
            description = "Graph id from <scope>/mdalog.config.json (default: the single or default graph; "
                    + "'sdlc' works without a config).")
    String graph;

    @Option(names = "--scope", paramLabel = "<root>", description = "Repo root (default: current directory).")
    Path scope;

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
            IndexBuilder.Result result = IndexBuilder.build(def, corpus, Instant.now());
            List<Violation> violations = LineageValidator.validate(result.envelope().entries());

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("schema_version", 1);
            out.put("ok", violations.isEmpty());
            out.put("graph", def.id());
            out.put("violations", violations.stream().map(ValidateCommand::envelope).toList());
            System.out.println(Json.compact(out));
            return violations.isEmpty() ? 0 : 1;
        } catch (ConfigException e) {
            System.err.println(e.envelope());
            return 2;
        } catch (FoldException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage()) + "}");
            return 3;
        } catch (RuntimeException e) {
            System.err.println("{\"error\":" + Json.compact(e.getMessage() == null ? e.toString() : e.getMessage()) + "}");
            return 3;
        }
    }

    private static Map<String, Object> envelope(Violation v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", v.kind().name().toLowerCase(java.util.Locale.ROOT));
        m.put("entries", v.entries());
        return m;
    }
}
