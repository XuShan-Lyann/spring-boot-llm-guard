# spring-boot-llm-guard

Lightweight, non-intrusive LLM call governance starter for **Java 21** and **Spring Boot 3.2+**.

Provides three production-grade guardrails for OpenAI-compatible Chat Completions APIs without heavy AI framework dependencies:

1. **Multi-Provider Failover Routing** — Ordered provider failover on timeouts, network errors, HTTP `429`, and `5xx`, while fast-failing on configuration errors (`400`/`401`/`403`/`404`).
2. **Structured Output Sanitization & Self-Repair** — Local zero-token Markdown/JSON extraction paired with Jackson deserialization and automatic error-feedback repair retries.
3. **Annotation-Driven Token Rate Limiting (`@LlmRateLimit`)** — SpEL-keyed fixed-window token quotas backed by an extensible `TokenQuotaStore` SPI and thread-safe `TokenUsageContext`.
4. **Structured Audit Logging** — Single-line key-value logs (`llm_guard_audit`) with payload masking enabled by default.

---

## Modules

- `llm-guard-core`: Pure governance interfaces and default implementations (`spring-web`, `jackson-databind`, `slf4j-api` only).
- `llm-guard-spring-boot-autoconfigure`: `LlmGuardProperties`, `LlmRateLimitAspect`, and `@ConditionalOnMissingBean` auto-configuration.
- `llm-guard-spring-boot-starter`: Starter dependency aggregator.
- `llm-guard-demo`: Zero-API-key runnable Spring Boot demo with built-in mock OpenAI endpoints.

---

## Quick Start

### 1. Add Maven Dependency

```xml
<dependency>
    <groupId>io.github.llmguard</groupId>
    <artifactId>llm-guard-spring-boot-starter</artifactId>
    <version>0.1.0</version>
</dependency>
```

### 2. Configure `application.yml`

```yaml
llm:
  guard:
    enabled: true
    providers:
      - name: primary-openai
        base-url: https://api.openai.com/v1
        api-key: ${OPENAI_API_KEY}
        model: gpt-4o-mini
        timeout-ms: 15000
      - name: backup-deepseek
        base-url: https://api.deepseek.com/v1
        api-key: ${DEEPSEEK_API_KEY}
        model: deepseek-chat
        timeout-ms: 15000
    repair:
      enabled: true
      max-retries: 2
    audit:
      enabled: true
      log-payload: false
```

### 3. Use `LlmGuardClient` and `@LlmRateLimit`

```java
@Service
public class ReviewService {

    public record MovieReview(String title, int rating, String summary) {}

    private final LlmGuardClient llmGuardClient;

    public ReviewService(LlmGuardClient llmGuardClient) {
        this.llmGuardClient = llmGuardClient;
    }

    @LlmRateLimit(key = "#userId", maxTokens = 10_000, windowSeconds = 3600)
    public MovieReview generateReview(String userId, String movieName) {
        return llmGuardClient.chatForObject(
                "Return strict JSON matching MovieReview.",
                "Review the movie: " + movieName,
                MovieReview.class
        );
    }
}
```

---

## Run the Zero-API-Key Demo

No external API keys are required. Start `llm-guard-demo` locally:

```bash
mvn -pl llm-guard-demo spring-boot:run
```

Then test all three governance capabilities:

1. **Automatic Failover** (`mock-primary` returns HTTP 429 -> fails over to `mock-backup`):
   ```bash
   curl http://localhost:8080/demo/failover
   ```
2. **Structured JSON Self-Repair** (dirty Markdown + missing comma -> repaired on 2nd round into `MovieReview`):
   ```bash
   curl http://localhost:8080/demo/json-repair
   ```
3. **Token Rate Limiting** (`maxTokens = 100`, each call consumes 120 tokens -> 1st succeeds, 2nd returns HTTP 429 `QUOTA_EXCEEDED`, `u2` remains unaffected):
   ```bash
   curl "http://localhost:8080/demo/rate-limit?userId=u1"
   curl "http://localhost:8080/demo/rate-limit?userId=u1"
   curl "http://localhost:8080/demo/rate-limit?userId=u2"
   ```

---

## Build & Test

```bash
mvn -B test
```

## License

Apache License 2.0
