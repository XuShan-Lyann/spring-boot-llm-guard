# Changelog

All notable changes to `spring-boot-llm-guard` are documented in this file.

## [0.2.0] - 2026-12-07

### Added
- `llm-guard-redis`: Distributed fixed-window `TokenQuotaStore` backed by atomic Redis Lua scripts (`llm_guard_token_consume.lua`, `llm_guard_token_check.lua`).
- Micrometer / Prometheus observability (`MicrometerLlmGuardMetrics`, `LlmGuardMetricsAutoConfiguration`) exporting request, duration, token, failover, repair, cost, and block metrics.
- Monetary budget foundation (`PricingConfig`, `@LlmBudgetLimit`, `BudgetQuotaStore`, `DefaultBudgetQuotaStore`, `LlmBudgetLimitAspect`, `BudgetExceededException`).
- Strict required-field validation toggle (`strictRequiredFields`) in `RepairConfig` / `DefaultJsonRepairEngine`.

## [0.1.0] - 2026-12-06

### Added
- Initial MVP release: `llm-guard-core`, `llm-guard-spring-boot-autoconfigure`, `llm-guard-spring-boot-starter`, `llm-guard-demo`.
- Multi-provider failover routing, zero-token JSON sanitization + error-feedback self-repair, `@LlmRateLimit` SpEL token quotas, structured SLF4J audit logging, and zero-API-key local demo.
