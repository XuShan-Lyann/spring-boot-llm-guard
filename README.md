# spring-boot-llm-guard (`v0.2.0`)

Lightweight, non-intrusive LLM call governance starter for **Java 21** and **Spring Boot 3.2+**.

Provides production-grade guardrails for OpenAI-compatible Chat Completions APIs without heavy AI framework lock-in:

1. **Multi-Provider Failover Routing** — Ordered provider failover on timeouts, network errors, HTTP `429`, and `5xx`, while fast-failing on configuration errors (`400`/`401`/`403`/`404`).
2. **Structured Output Sanitization & Self-Repair** — Local zero-token Markdown/JSON extraction paired with Jackson deserialization (including strict required Record fields) and automatic error-feedback repair retries.
3. **Annotation-Driven Token & Monetary Budget Limiting** — `@LlmRateLimit` (tokens) and `@LlmBudgetLimit` (single-currency micro-unit exact spend via `PricingConfig`).
4. **Distributed Redis Lua Rate Limiting (`llm-guard-redis`)** — Atomic Lua script fixed-window counters replacing the default in-memory store automatically when `StringRedisTemplate` is present.
5. **Micrometer / Prometheus Observability (`llm-guard-spring-boot-autoconfigure`)** — Automatic request, latency, token, failover, repair, monetary cost, and block metrics when a `MeterRegistry` is available.
6. **Structured Audit Logging** — Single-line key-value logs (`llm_guard_audit`) with payload masking enabled by default.

---

## Modules

| Module | Description |
| --- | --- |
| `llm-guard-core` | Pure governance interfaces, client, JSON repair engine, cost & quota abstractions (`spring-web`, `jackson-databind`, `slf4j-api` only). |
| `llm-guard-spring-boot-autoconfigure` | `LlmGuardProperties`, `@LlmRateLimit` & `@LlmBudgetLimit` AOP aspects, Micrometer metrics, and `@ConditionalOnMissingBean` auto-configuration. |
| `llm-guard-spring-boot-starter` | Core starter dependency aggregator. |
| `llm-guard-redis` | Optional distributed Redis `TokenQuotaStore` backed by atomic Lua scripts. |
| `llm-guard-demo` | Zero-API-key runnable Spring Boot demo with built-in mock OpenAI endpoints and `/actuator/prometheus`. |

---

## Quick Start

### 1. Add Maven Dependency

```xml
<dependency>
    <groupId>io.github.llmguard</groupId>
    <artifactId>llm-guard-spring-boot-starter</artifactId>
    <version>0.2.0</version>
</dependency>
```

Optional Redis extension:

```xml
<!-- Distributed Redis quota store -->
<dependency>
    <groupId>io.github.llmguard</groupId>
    <artifactId>llm-guard-redis</artifactId>
    <version>0.2.0</version>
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
        pricing:
          input-cost-per-million: 0.15
          output-cost-per-million: 0.60
          currency: USD
      - name: backup-deepseek
        base-url: https://api.deepseek.com/v1
        api-key: ${DEEPSEEK_API_KEY}
        model: deepseek-chat
        timeout-ms: 15000
    repair:
      enabled: true
      max-retries: 2
      strict-required-fields: true
    audit:
      enabled: true
      log-payload: false
    metrics:
      enabled: true
    redis:
      enabled: true
      key-prefix: "llm:guard:quota:"
```

### 3. Use `LlmGuardClient`, `@LlmRateLimit`, and `@LlmBudgetLimit`

```java
@Service
public class ReviewService {

    public record MovieReview(String title, int rating, String summary) {}

    private final LlmGuardClient llmGuardClient;

    public ReviewService(LlmGuardClient llmGuardClient) {
        this.llmGuardClient = llmGuardClient;
    }

    @LlmRateLimit(key = "#userId", maxTokens = 10_000, windowSeconds = 3600)
    @LlmBudgetLimit(key = "'budget:' + #userId", maxBudget = 1.50, currency = "USD", windowSeconds = 86400)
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

## Prometheus Metrics

When Micrometer / Actuator is present, the following metrics are exported automatically (under `/actuator/prometheus`):

- `llm_guard_requests_total` (`provider`, `model`, `status`, `error_code`)
- `llm_guard_request_duration_seconds` (`provider`, `model`, `status`)
- `llm_guard_tokens_total` (`provider`, `model`, `type=prompt|completion|total`)
- `llm_guard_failovers_total` (`provider`, `model`)
- `llm_guard_repairs_total` (`provider`, `model`, `outcome=success|failed`)
- `llm_guard_cost_micros_total` (`provider`, `model`, `currency`)
- `llm_guard_blocks_total` (`reason=quota_exceeded|budget_exceeded`)

---

## Run the Zero-API-Key Demo

No external API keys are required. Start `llm-guard-demo` locally:

```bash
mvn -pl llm-guard-demo spring-boot:run
```

Then verify every governance feature:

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
4. **USD Monetary Budget Limiting** (`maxBudget = $0.08`, each call costs `$0.10` -> 1st succeeds, 2nd returns HTTP 429 `BUDGET_EXCEEDED`):
   ```bash
   curl "http://localhost:8080/demo/budget-limit?userId=u1"
   curl "http://localhost:8080/demo/budget-limit?userId=u1"
   ```
5. **Prometheus Metrics**:
   ```bash
   curl http://localhost:8080/actuator/prometheus
   ```

---

## Build & Test

```bash
mvn -B test
```

## License

Apache License 2.0
