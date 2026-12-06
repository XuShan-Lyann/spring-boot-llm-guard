package io.github.llmguard.core.token;

import io.github.llmguard.core.model.ChatMessage;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.TokenUsage;

/**
 * Conservative heuristic estimator (~1.5 tokens per CJK char, ~1 token per 4 ASCII non-space chars).
 */
public class SimpleTokenEstimator implements TokenEstimator {

    @Override
    public long estimateText(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        long cjkCount = 0;
        long otherCount = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                continue;
            }
            if (Character.isIdeographic(cp)) {
                cjkCount++;
            } else {
                otherCount++;
            }
        }
        long cjkTokens = (long) Math.ceil(cjkCount * 1.5d);
        long otherTokens = (otherCount + 3L) / 4L;
        return Math.max(1L, cjkTokens + otherTokens);
    }

    @Override
    public TokenUsage estimate(LlmRequest request, String responseContent) {
        long promptTokens = 0L;
        if (request != null && request.messages() != null) {
            for (ChatMessage msg : request.messages()) {
                promptTokens += estimateText(msg.content()) + 4L;
            }
        }
        long completionTokens = estimateText(responseContent);
        return new TokenUsage(promptTokens, completionTokens, promptTokens + completionTokens, true);
    }
}
