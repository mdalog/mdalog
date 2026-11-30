package com.mdalog.mcp.ingest;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.Tool;
import com.fasterxml.jackson.core.type.TypeReference;
import com.mdalog.core.ingest.Reranker;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;

/**
 * {@link Reranker} over the Claude API, kept out of {@code mdalog} core so the core has no model
 * dependency. The tool call is forced and its {@code choice} argument is a strict enum of the
 * candidate ids plus {@code "none"}, so the model can only pick a real id or decline.
 *
 * <p>The model is fixed to {@code claude-opus-5}. This is a narrow, repeated classification call,
 * so effort is set to {@code LOW} for cost.
 */
public final class ClaudeReranker implements Reranker {

    private static final String NONE = "none";
    private static final String TOOL_NAME = "choose_candidate";

    private final AnthropicClient client;

    public ClaudeReranker(AnthropicClient client) {
        this.client = client;
    }

    @Override
    public Choice choose(String segmentText, List<Candidate> candidates) {
        if (candidates.isEmpty()) {
            return new Choice(Optional.empty(), "no candidates offered");
        }

        List<String> enumValues = new ArrayList<>(candidates.size() + 1);
        for (Candidate c : candidates) {
            enumValues.add(c.id());
        }
        enumValues.add(NONE);

        Tool.InputSchema.Properties properties = Tool.InputSchema.Properties.builder()
                .putAdditionalProperty("choice", JsonValue.from(Map.of(
                        "type", "string",
                        "enum", enumValues,
                        "description", "The chosen candidate id, or \"" + NONE + "\" if none fit.")))
                .putAdditionalProperty("rationale", JsonValue.from(Map.of(
                        "type", "string",
                        "description", "One short sentence explaining the choice.")))
                .build();

        Tool.InputSchema schema = Tool.InputSchema.builder()
                .type(JsonValue.from("object"))
                .properties(properties)
                .required(List.of("choice", "rationale"))
                .putAdditionalProperty("additionalProperties", JsonValue.from(false))
                .build();

        Tool tool = Tool.builder()
                .name(TOOL_NAME)
                .description("Pick the candidate that this segment belongs to, or \"" + NONE + "\" if none fit.")
                .inputSchema(schema)
                .strict(true)
                .build();

        MessageCreateParams params = MessageCreateParams.builder()
                .model("claude-opus-5")
                .maxTokens(1024L)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                .addTool(tool)
                .toolToolChoice(TOOL_NAME)
                .addUserMessage(prompt(segmentText, candidates))
                .build();

        Message response = client.messages().create(params);
        for (var block : response.content()) {
            if (block.isToolUse()) {
                Map<String, Object> input = block.asToolUse()._input().convert(new TypeReference<Map<String, Object>>() {
                });
                String choice = String.valueOf(input.get("choice"));
                String rationale = String.valueOf(input.get("rationale"));
                return NONE.equals(choice) ? new Choice(Optional.empty(), rationale) : new Choice(Optional.of(choice), rationale);
            }
        }
        // The tool call is forced, so no tool_use block means the model refused or was cut off.
        return new Choice(Optional.empty(), "model returned no tool call (stop_reason=" + response.stopReason() + ")");
    }

    private static String prompt(String segmentText, List<Candidate> candidates) {
        StringJoiner sj = new StringJoiner("\n");
        sj.add("A corpus segment needs to be matched to exactly one of the candidates below, or none.");
        sj.add("Segment:");
        sj.add(segmentText);
        sj.add("");
        sj.add("Candidates:");
        for (Candidate c : candidates) {
            sj.add("- " + c.id() + ": " + c.description());
        }
        return sj.toString();
    }
}
