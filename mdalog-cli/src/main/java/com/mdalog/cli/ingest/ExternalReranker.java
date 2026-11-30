package com.mdalog.cli.ingest;

import com.mdalog.core.ingest.Reranker;
import com.mdalog.core.io.Json;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * A {@link Reranker} that hands each type/anchor decision to an external program, so the LLM call
 * is the caller's own script and mdalog-cli stays free of the Anthropic SDK. It runs
 * {@code sh -c <cmd>} once per decision, writes the request to stdin and reads the choice from
 * stdout; the command's stderr is inherited.
 *
 * <p>Request: {@code {"segment_text": "...", "candidates": [{"id": "...",
 * "description": "..."}, ...]}}. Response: {@code {"candidate_id": "..." | null,
 * "rationale": "..."}}. A nonzero exit, a timeout or malformed output counts as no choice, so the
 * segment lands in {@code pending} instead of aborting the run.
 */
public final class ExternalReranker implements Reranker {

    private final String command;
    private final long timeoutSeconds;

    public ExternalReranker(String command, long timeoutSeconds) {
        this.command = command;
        this.timeoutSeconds = timeoutSeconds;
    }

    @Override
    public Choice choose(String segmentText, List<Candidate> candidates) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("segment_text", segmentText);
        List<Object> candidateTree = new ArrayList<>();
        for (Candidate c : candidates) {
            candidateTree.add(Map.of("id", c.id(), "description", c.description()));
        }
        request.put("candidates", candidateTree);

        try {
            Process process = new ProcessBuilder("sh", "-c", command)
                    .redirectError(ProcessBuilder.Redirect.INHERIT)
                    .start();
            // Candidates are segment-sized (Segmenter splits on paragraphs), well under a pipe's buffer,
            // so writing before waiting cannot deadlock; a response too large for the buffer degrades to
            // the timeout below, since waitFor bounds the wait.
            try (OutputStream in = process.getOutputStream()) {
                in.write(Json.compact(request).getBytes(StandardCharsets.UTF_8));
            }
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return decline("--reranker-cmd timed out after " + timeoutSeconds + "s");
            }
            if (process.exitValue() != 0) {
                return decline("--reranker-cmd exited " + process.exitValue());
            }
            String stdout = readAll(process.getInputStream());
            Map<String, Object> response = Json.asObject(Json.parse(stdout), "--reranker-cmd output");
            Object id = response.get("candidate_id");
            String rationale = String.valueOf(response.getOrDefault("rationale", ""));
            return id == null ? new Choice(Optional.empty(), rationale) : new Choice(Optional.of(String.valueOf(id)), rationale);
        } catch (IOException e) {
            return decline("--reranker-cmd failed to run: " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return decline("--reranker-cmd interrupted");
        } catch (RuntimeException e) {
            return decline("--reranker-cmd produced invalid output: " + e.getMessage());
        }
    }

    private static Choice decline(String reason) {
        System.err.println("[mdalog ingest] " + reason);
        return new Choice(Optional.empty(), reason);
    }

    private static String readAll(InputStream in) throws IOException {
        return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
}
