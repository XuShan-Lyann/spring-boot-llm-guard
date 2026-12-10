# Changelog

All notable changes to `spring-boot-llm-guard` are documented in this file.

## [0.2.0] - 2026-12-10

### Added
- `llm-guard-redis`: Distributed fixed-window `TokenQuotaStore` backed by atomic Redis Lua scripts (`llm_guard_token_consume.lua`, `llm_guard_token_check.lua`).
- Micrometer / Prometheus observability (`MicrometerLlmGuardMetrics`, `LlmGuardMetricsAutoConfiguration`) exporting request, duration, token, failover, repair, cost, and block metrics.
- Monetary budget foundation (`PricingConfig`, `@LlmBudgetLimit`, `BudgetQuotaStore`, `DefaultBudgetQuotaStore`, `LlmBudgetLimitAspect`, `BudgetExceededException`).
- Strict required-field validation toggle (`strictRequiredFields`) in `RepairConfig` / `DefaultJsonRepairEngine`.

### Hardened & Fixed
- Fault-tolerant post-call consumption in `LlmRateLimitAspect` and `LlmBudgetLimitAspect` so store/Redis failures in `finally` never drop LLM responses or mask business exceptions, plus deterministic AOP `@Order` (`HIGHEST_PRECEDENCE + 100` / `+ 110`).
- Currency-tagged `TokenUsageContext` (`costMicrosByCurrency` / `costMicrosForCurrency`) and cross-currency mismatch warnings in `DefaultLlmGuardClient` and `LlmBudgetLimitAspect`.
- Conservative `total_tokens`-only pricing fallback in `PricingConfig` using `max(inputCostPerMillion, outputCostPerMillion)`.
- Excluded `0ms` pre-execution `QUOTA_EXCEEDED` and `BUDGET_EXCEEDED` blocks from `llm.guard.request.duration` timer in `MicrometerLlmGuardMetrics`.
- Read-only SpEL evaluation sandbox (`SimpleEvaluationContext.forReadOnlyDataBinding()`) with contextual error wrapping in `SpelKeyResolver`.
- `AutoCloseable` JDK 21 `HttpClient` lifecycle cleanup and URL query-parameter secret redaction in `DefaultLlmGuardClient`.
- Aligned `InMemoryTokenQuotaStore` fixed-window expiration with bucket `windowSeconds` and eliminated post-lock read race on `consume(...)`.
- Multi-block Markdown fence extraction preferring ` ```json ` blocks in `DefaultJsonRepairEngine` and `.gitattributes` LF normalization.

## [0.1.0] - 2026-12-06

### Added
- Initial MVP release: `llm-guard-core`, `llm-guard-spring-boot-autoconfigure`, `llm-guard-spring-boot-starter`, `llm-guard-demo`.
- Multi-provider failover routing, zero-token JSON sanitization + error-feedback self-repair, `@LlmRateLimit` SpEL token quotas, structured SLF4J audit logging, and zero-API-key local demo.
