package io.github.llmguard.core.client;

import io.github.llmguard.core.model.GuardedResult;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;

/**
 * Unified facade for governed LLM calls with failover, structured JSON self-repair, and auditing.
 */
public interface LlmGuardClient {

    /**
     * Simple single-turn text chat.
     */
    default String chat(String userPrompt) {
        return chat(LlmRequest.ofUserPrompt(userPrompt)).content();
    }

    /**
     * Full request chat protected by failover, audit logging, and active token rate-limit context.
     */
    LlmResponse chat(LlmRequest request);

    /**
     * Strongly-typed structured call with local sanitization, Jackson deserialization, and self-repair.
     */
    default <T> T chatForObject(LlmRequest request, Class<T> targetType) {
        return chatForObjectWithMeta(request, targetType).data();
    }

    /**
     * Simplified strongly-typed structured call from system and user prompts.
     */
    default <T> T chatForObject(String systemPrompt, String userPrompt, Class<T> targetType) {
        return chatForObject(LlmRequest.of(systemPrompt, userPrompt), targetType);
    }

    /**
     * Strongly-typed structured call returning the parsed object along with governance metadata.
     */
    <T> GuardedResult<T> chatForObjectWithMeta(LlmRequest request, Class<T> targetType);
}
