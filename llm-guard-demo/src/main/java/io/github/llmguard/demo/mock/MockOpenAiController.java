package io.github.llmguard.demo.mock;

import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local OpenAI-compatible mock server allowing zero-API-key verification of all governance features.
 */
@RestController
@RequestMapping("/mock/{node}/v1")
public class MockOpenAiController {

    @PostMapping("/chat/completions")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> chatCompletions(
            @PathVariable("node") String node,
            @RequestBody Map<String, Object> body
    ) {
        List<Map<String, Object>> messages = (List<Map<String, Object>>) body.getOrDefault("messages", List.of());
        String model = String.valueOf(body.getOrDefault("model", "mock-" + node));
        String joinedContent = joinContents(messages);

        if (joinedContent.contains("[DEMO:FAILOVER]")) {
            if ("primary".equalsIgnoreCase(node)) {
                return ResponseEntity.status(429).body(Map.of(
                        "error", Map.of(
                                "message", "Simulated 429 Too Many Requests on mock-primary",
                                "type", "rate_limit_error"
                        )
                ));
            }
            return ResponseEntity.ok(openAiResponse(
                    model,
                    "Served cleanly by " + node + " after primary failover.",
                    15, 20, 35
            ));
        }

        if (joinedContent.contains("[DEMO:JSON_REPAIR]")) {
            if (messages.size() <= 2) {
                String dirtyJson = """
                        Sure! Here is the review:
                        ```json
                        {"title": "Inception" "rating": 9, "summary": "A mind-bending heist inside layered dreams."}
                        ```
                        Hope this helps!""";
                return ResponseEntity.ok(openAiResponse(model, dirtyJson, 25, 30, 55));
            }
            String validJson = "{\"title\": \"Inception\", \"rating\": 9, \"summary\": \"A mind-bending heist inside layered dreams.\"}";
            return ResponseEntity.ok(openAiResponse(model, validJson, 55, 30, 85));
        }

        if (joinedContent.contains("[DEMO:RATE_LIMIT]")) {
            return ResponseEntity.ok(openAiResponse(
                    model,
                    "Rate-limited response consuming 120 tokens.",
                    40, 80, 120
            ));
        }

        return ResponseEntity.ok(openAiResponse(
                model,
                "Mock response from " + node,
                10, 10, 20
        ));
    }

    private static String joinContents(List<Map<String, Object>> messages) {
        StringBuilder sb = new StringBuilder();
        for (Map<String, Object> message : messages) {
            Object content = message.get("content");
            if (content != null) {
                sb.append(content).append('\n');
            }
        }
        return sb.toString();
    }

    private static Map<String, Object> openAiResponse(
            String model,
            String content,
            int promptTokens,
            int completionTokens,
            int totalTokens
    ) {
        return Map.of(
                "id", "chatcmpl-demo",
                "object", "chat.completion",
                "model", model,
                "choices", List.of(Map.of(
                        "index", 0,
                        "message", Map.of(
                                "role", "assistant",
                                "content", content
                        ),
                        "finish_reason", "stop"
                )),
                "usage", Map.of(
                        "prompt_tokens", promptTokens,
                        "completion_tokens", completionTokens,
                        "total_tokens", totalTokens
                )
        );
    }
}
