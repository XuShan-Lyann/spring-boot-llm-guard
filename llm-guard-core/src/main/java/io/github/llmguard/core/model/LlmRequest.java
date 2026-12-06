package io.github.llmguard.core.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Unified LLM call request (OpenAI Chat Completions compatible subset).
 */
public record LlmRequest(
        List<ChatMessage> messages,
        Double temperature,
        Integer maxTokens,
        Map<String, Object> extraParams
) {
    public LlmRequest {
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("messages must not be empty");
        }
        messages = List.copyOf(messages);
        extraParams = extraParams == null ? Map.of() : Map.copyOf(extraParams);
    }

    public static LlmRequest ofUserPrompt(String userPrompt) {
        return new LlmRequest(List.of(ChatMessage.user(userPrompt)), null, null, Map.of());
    }

    public static LlmRequest of(String systemPrompt, String userPrompt) {
        return new LlmRequest(
                List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userPrompt)),
                null,
                null,
                Map.of()
        );
    }

    /**
     * Appends additional messages to produce a new immutable request (used for JSON self-repair context).
     */
    public LlmRequest appendMessages(List<ChatMessage> additional) {
        if (additional == null || additional.isEmpty()) {
            return this;
        }
        var merged = new ArrayList<ChatMessage>(this.messages.size() + additional.size());
        merged.addAll(this.messages);
        merged.addAll(additional);
        return new LlmRequest(merged, this.temperature, this.maxTokens, this.extraParams);
    }
}
