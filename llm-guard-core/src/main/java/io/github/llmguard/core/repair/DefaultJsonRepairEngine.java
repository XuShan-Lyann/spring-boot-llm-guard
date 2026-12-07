package io.github.llmguard.core.repair;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.BeanDescription;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.introspect.BeanPropertyDefinition;
import io.github.llmguard.core.config.RepairConfig;
import io.github.llmguard.core.exception.JsonRepairFailedException;
import io.github.llmguard.core.model.ChatMessage;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.model.TokenUsage;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * Default {@link JsonRepairEngine} backed by an isolated copy of Jackson {@link ObjectMapper}.
 */
public class DefaultJsonRepairEngine implements JsonRepairEngine {

    private static final int MAX_ERROR_SUMMARY_LENGTH = 300;

    private final ObjectMapper mapper;
    private final RepairConfig repairConfig;

    public DefaultJsonRepairEngine(ObjectMapper objectMapper, RepairConfig repairConfig) {
        Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        RepairConfig effectiveConfig = repairConfig == null ? RepairConfig.DEFAULT : repairConfig;
        this.mapper = objectMapper.copy()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, true)
                .configure(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES, effectiveConfig.strictRequiredFields());
        this.repairConfig = effectiveConfig;
    }

    @Override
    public String sanitize(String rawContent) {
        if (rawContent == null) {
            return "";
        }
        String trimmed = rawContent.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String stripped = stripMarkdownFences(trimmed);
        return extractOuterJson(stripped);
    }

    @Override
    public <T> RepairResult<T> parseOrRepair(
            LlmRequest originalRequest,
            LlmResponse initialResponse,
            Class<T> targetType,
            RepairInvoker invoker
    ) {
        Objects.requireNonNull(originalRequest, "originalRequest must not be null");
        Objects.requireNonNull(initialResponse, "initialResponse must not be null");
        Objects.requireNonNull(targetType, "targetType must not be null");
        Objects.requireNonNull(invoker, "invoker must not be null");

        String currentContent = initialResponse.content();
        String currentProvider = initialResponse.providerName();
        String currentModel = initialResponse.model();
        String currentCurrency = initialResponse.currency();
        TokenUsage extraUsage = TokenUsage.ZERO;
        long extraCostMicros = 0L;
        int extraFailoverCount = 0;
        int attempts = 0;

        String schemaHint = buildSchemaHint(targetType);

        while (true) {
            String sanitized = sanitize(currentContent);
            try {
                if (sanitized.isBlank()) {
                    throw new IllegalArgumentException("Model returned empty JSON content");
                }
                T parsed = mapper.readValue(sanitized, targetType);
                if (parsed == null) {
                    throw new IllegalArgumentException("Deserialized object is null");
                }
                return new RepairResult<>(
                        parsed,
                        currentContent,
                        attempts,
                        extraUsage,
                        extraFailoverCount,
                        currentProvider,
                        currentModel,
                        extraCostMicros,
                        currentCurrency
                );
            } catch (JsonProcessingException | IllegalArgumentException ex) {
                if (!repairConfig.enabled() || attempts >= repairConfig.maxRetries()) {
                    throw new JsonRepairFailedException(
                            currentContent,
                            attempts,
                            "Failed to parse response as " + targetType.getSimpleName()
                                    + " after " + attempts + " repair attempt(s): " + summarizeError(ex),
                            ex
                    );
                }
                attempts++;
                LlmRequest repairRequest = buildRepairRequest(originalRequest, currentContent, ex, schemaHint);
                LlmResponse repairResponse = invoker.invoke(repairRequest);
                extraUsage = extraUsage.plus(repairResponse.usage());
                extraCostMicros += repairResponse.costMicros();
                extraFailoverCount += repairResponse.failoverCount();
                currentContent = repairResponse.content();
                currentProvider = repairResponse.providerName();
                currentModel = repairResponse.model();
                currentCurrency = repairResponse.currency();
            }
        }
    }

    private LlmRequest buildRepairRequest(
            LlmRequest originalRequest,
            String badContent,
            Exception parseError,
            String schemaHint
    ) {
        String safeAssistantContent = (badContent == null || badContent.isBlank())
                ? "(empty response)"
                : badContent;
        String errorSummary = summarizeError(parseError);
        String instruction = """
                Your previous response could not be parsed as valid JSON.
                Parse error: %s
                Expected JSON fields: %s
                Output ONLY strict, valid JSON matching the expected structure. Do not include Markdown fences or any explanatory text."""
                .formatted(errorSummary, schemaHint);
        return originalRequest.appendMessages(List.of(
                ChatMessage.assistant(safeAssistantContent),
                ChatMessage.user(instruction)
        ));
    }

    private String buildSchemaHint(Class<?> targetType) {
        if (targetType.isRecord()) {
            RecordComponent[] components = targetType.getRecordComponents();
            if (components == null || components.length == 0) {
                return "{}";
            }
            StringJoiner joiner = new StringJoiner(", ", "{", "}");
            for (RecordComponent component : components) {
                joiner.add(component.getName() + ": " + component.getType().getSimpleName());
            }
            return joiner.toString();
        }
        JavaType javaType = mapper.constructType(targetType);
        BeanDescription description = mapper.getSerializationConfig().introspect(javaType);
        List<BeanPropertyDefinition> properties = description.findProperties();
        if (properties.isEmpty()) {
            return targetType.getSimpleName();
        }
        StringJoiner joiner = new StringJoiner(", ", "{", "}");
        for (BeanPropertyDefinition prop : properties) {
            String typeName = prop.getPrimaryType() != null
                    ? prop.getPrimaryType().getRawClass().getSimpleName()
                    : "Object";
            joiner.add(prop.getName() + ": " + typeName);
        }
        return joiner.toString();
    }

    private static String stripMarkdownFences(String text) {
        int fenceStart = findPreferredFenceStart(text);
        if (fenceStart < 0) {
            return text;
        }
        int contentStart = text.indexOf('\n', fenceStart);
        if (contentStart < 0) {
            // Single-line fence such as ```json {"a":1}```
            int afterTicks = fenceStart + 3;
            while (afterTicks < text.length() && (text.charAt(afterTicks) == ' ' || text.charAt(afterTicks) == '\t')) {
                afterTicks++;
            }
            if (text.regionMatches(true, afterTicks, "json", 0, 4)) {
                afterTicks += 4;
            }
            int endFence = text.indexOf("```", afterTicks);
            if (endFence > afterTicks) {
                return text.substring(afterTicks, endFence).trim();
            }
            return text.substring(afterTicks).trim();
        }
        int afterHeader = contentStart + 1;
        int endFence = findClosingFenceLine(text, afterHeader);
        if (endFence < 0) {
            endFence = text.indexOf("```", afterHeader);
        }
        if (endFence > afterHeader) {
            return text.substring(afterHeader, endFence).trim();
        }
        return text.substring(afterHeader).trim();
    }

    private static int findPreferredFenceStart(String text) {
        int firstFence = -1;
        int searchFrom = 0;
        while (searchFrom < text.length()) {
            int idx = text.indexOf("```", searchFrom);
            if (idx < 0) {
                break;
            }
            if (firstFence < 0) {
                firstFence = idx;
            }
            int pos = idx + 3;
            while (pos < text.length() && (text.charAt(pos) == ' ' || text.charAt(pos) == '\t')) {
                pos++;
            }
            if (text.regionMatches(true, pos, "json", 0, 4)) {
                int afterLang = pos + 4;
                if (afterLang >= text.length()
                        || Character.isWhitespace(text.charAt(afterLang))
                        || text.charAt(afterLang) == '{'
                        || text.charAt(afterLang) == '[') {
                    return idx;
                }
            }
            searchFrom = idx + 3;
        }
        return firstFence;
    }

    private static int findClosingFenceLine(String text, int fromIndex) {
        int searchFrom = fromIndex;
        while (searchFrom < text.length()) {
            int idx = text.indexOf("```", searchFrom);
            if (idx < 0) {
                return -1;
            }
            int lineStart = text.lastIndexOf('\n', idx - 1);
            int checkStart = lineStart < 0 ? 0 : lineStart + 1;
            boolean leadingWhitespaceOnly = true;
            for (int i = checkStart; i < idx; i++) {
                char ch = text.charAt(i);
                if (ch != ' ' && ch != '\t') {
                    leadingWhitespaceOnly = false;
                    break;
                }
            }
            if (leadingWhitespaceOnly && idx >= fromIndex) {
                int after = idx + 3;
                boolean trailingWhitespaceOnly = true;
                while (after < text.length()) {
                    char ch = text.charAt(after);
                    if (ch == '\n') {
                        break;
                    }
                    if (ch != ' ' && ch != '\t' && ch != '\r') {
                        trailingWhitespaceOnly = false;
                        break;
                    }
                    after++;
                }
                if (trailingWhitespaceOnly) {
                    return idx;
                }
            }
            searchFrom = idx + 3;
        }
        return -1;
    }

    private static String extractOuterJson(String text) {
        int objStart = text.indexOf('{');
        int arrStart = text.indexOf('[');
        if (objStart < 0 && arrStart < 0) {
            return text.trim();
        }
        boolean objectFirst = arrStart < 0 || (objStart >= 0 && objStart < arrStart);
        int start = objectFirst ? objStart : arrStart;
        char closeChar = objectFirst ? '}' : ']';
        int end = text.lastIndexOf(closeChar);
        if (end >= start) {
            return text.substring(start, end + 1).trim();
        }
        return text.substring(start).trim();
    }

    private static String summarizeError(Throwable ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        String singleLine = message.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.length() <= MAX_ERROR_SUMMARY_LENGTH) {
            return singleLine;
        }
        return singleLine.substring(0, MAX_ERROR_SUMMARY_LENGTH) + "...";
    }
}
