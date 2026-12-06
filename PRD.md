# 产品需求文档 (PRD)：spring-boot-llm-guard

| 文档属性 | 内容 |
| --- | --- |
| **产品名称** | `spring-boot-llm-guard` |
| **文档版本** | v0.1.0（MVP 版本） |
| **技术基线** | Java 21 / Spring Boot 3.2+ / Spring `RestClient` / Jackson / Spring AOP |
| **开源协议** | Apache License 2.0 |
| **文档定位** | 个人开源项目研发基准、核心接口验收规范与对外文档蓝本 |

---

## 1. 产品背景与定位

### 1.1 核心痛点

Java/Spring Boot 后端团队将大模型能力接入业务系统时，面临三类高频工程隐患：

1. **单点稳定性差**：单一模型供应商频繁出现超时、HTTP 429 限流或 5xx 抖动，业务方需要手写大量重试与切换逻辑。
2. **输出格式不可控**：业务系统要求大模型返回严格 JSON 以映射为 Java 对象，但模型常夹带 Markdown 代码块、缺失字段或语法错误，直接导致 Jackson 反序列化异常。
3. **账单与配额失控**：传统接口限流仅按 QPS（请求次数）计数，无法按大模型实际消耗的 Token 数量拦截恶意刷量或死循环调用。

同时，现有重型 AI 编排框架依赖庞杂、入侵性强，多数业务只需要一个**像 Spring Cache 一样轻量、零重型依赖的调用治理层**。

### 1.2 产品定位

一款**轻量级、无侵入、开箱即用的 Spring Boot 3 大模型调用治理 Starter**。通过“多模型故障转移 + 结构化输出自修复 + 注解式 Token 限流”三项核心能力，以极低配置成本为 OpenAI 兼容协议的大模型调用提供生产级兜底保障。

### 1.3 目标用户

* **Java / Spring Boot 后端开发者**：希望快速在现有微服务或单体应用中安全接入 DeepSeek、智谱、通义千问、OpenAI 等兼容接口，不想引入重型框架。
* **AI 应用独立开发者**：需要控制个人 API 账单预算，并保证大模型输出稳定落库。

---

## 2. 版本范围与边界

### 2.1 本期范围（v0.1.0 In-Scope）

* 兼容 OpenAI Chat Completions 协议（`/chat/completions`）的同步调用客户端。
* 基于有序列表的多模型自动故障转移路由。
* 基于 Jackson 反序列化异常反馈的 JSON 清洗与自修复重试机制。
* 基于 Spring AOP + SpEL 表达式的注解式 Token 滑动/固定窗口限流与熔断（内置内存存储，预留 SPI 扩展接口）。
* 脱敏可控的结构化调用审计日志。
* 零 API Key 可一键启动验证全部特性的本地 Demo 工程。

### 2.2 明确不做（v0.1.0 Non-Goals）

为保证两周内高质量交付，以下特性明确排除在 v0.1.0 之外：

* **流式输出（SSE）自修复与分片降级**：留待后续版本评估。
* **内置 Redis / 数据库分布式限流实现**：v0.1.0 仅暴露 `TokenQuotaStore` 接口并提供内存默认实现。
* **复杂 Agent 编排、记忆管理、RAG 向量检索**：与“纯调用治理层”定位冲突，永久不做。
* **独立 Web 监控后台页面**：首版仅通过结构化日志输出观测数据。

---

## 3. 核心功能需求详细说明

### FR-01：多模型自动故障转移路由（优先级：P0）

**功能描述**
支持在配置文件中按优先级顺序配置多个兼容 OpenAI 协议的模型供应商（Provider）。主节点请求失败时，按顺序自动降级至下一个可用节点，对上游业务代码透明。

**详细规则**

1. **有序路由**：严格按照 `llm.guard.providers` 配置顺序依次尝试。
2. **错误分类策略**（避免无效重试与放大延迟）：
* **触发故障转移**：连接超时、读取超时、网络中断、HTTP `429`（限流）、HTTP `500 / 502 / 503 / 504`（服务端异常）。
* **立即失败（不转移）**：HTTP `400`（参数非法）、HTTP `401`（API Key 错误）、HTTP `403`（权限不足）、HTTP `404`（模型名或路径错误）——此类属于调用方配置问题，直接抛出异常便于快速排障。


3. **全节点失效处理**：若所有配置的 Provider 均尝试失败，抛出聚合异常 `AllProvidersFailedException`，异常内包含每个尝试节点的名称、状态码及失败原因摘要。
4. **独立超时控制**：每个 Provider 支持单独配置连接与读取超时时间（`timeout-ms`），防止慢节点拖死整个故障转移链路。

---

### FR-02：结构化输出校验与自修复引擎（优先级：P0）

**功能描述**
提供强类型调用方法，支持传入目标 Java Record 或 POJO 类型。客户端自动将模型文本响应清洗并反序列化为目标对象；若格式不合法，自动携带错误信息回传模型进行静默修复。

**详细规则**

1. **一级本地清洗（零额外 Token 消耗）**：
* 自动剥离首尾常见 Markdown 围栏标记（如反引号包裹的 `json` 代码块）。
* 自动截取第一个 `{` 到最后一个 `}`（或 `[` 到 `]`）之间的有效 JSON 子串，过滤模型附带的“好的，以下是结果：”等前后废话。


2. **二级反序列化校验**：
* 使用注入的 Jackson `ObjectMapper` 将清洗后的字符串反序列化为目标 Java 类型。
* 若开启必填字段/类型严格校验，确保目标对象字段合法。


3. **三级错误回传自修复**：
* 当 Jackson 抛出 `JsonProcessingException` 且重试次数未超过 `llm.guard.repair.max-retries`（默认 2 次）时，自动构造修复对话上下文：
* 保留原 System/User 请求意图；
* 附带上一轮模型输出的错误原始文本；
* 附加具体报错摘要（如缺失字段名、类型不匹配位置）及目标 JSON 结构约束提示词，要求模型“仅输出合法 JSON，不要包含解释文字”。
* 修复请求默认优先发往当前成功响应的 Provider（若该节点此时异常，同样受 FR-01 故障转移保护）。


4. **Token 累加**：所有自修复轮次消耗的 Token 均需计入本次业务调用的总 Token 统计。
5. **修复耗尽处理**：超过最大重试次数仍无法解析，抛出 `JsonRepairFailedException`，携带最后一次原始响应与解析错误详情。

---

### FR-03：注解式 Token 限流与预算熔断（优先级：P0）

**功能描述**
提供 `@LlmRateLimit` 方法级注解，通过 Spring AOP 拦截业务方法，按用户、租户或接口维度限制指定时间窗口内消耗的总 Token 数量，防止 API 账单异常飙升。

**注解参数定义**

* `key`：限流维度键，支持标准 Spring SpEL 表达式（默认 `"'global'"`，例如 `"#userId"` 或 `"'tenant:' + #req.tenantId"`）。
* `maxTokens`：当前时间窗口允许消耗的最大总 Token 数（必填，大于 0）。
* `windowSeconds`：时间窗口长度，单位秒（默认 `3600`）。
* `message`：触发限流熔断时的异常提示文案。

**执行流程（事前拦截 + ThreadLocal 采集 + 事后实扣）**

1. **前置检查**：AOP 拦截目标方法，解析 SpEL 生成最终限流键，查询 `TokenQuotaStore` 确认当前窗口已用额度是否已达到或超过 `maxTokens`。若超限，直接抛出 `QuotaExceededException`，不发起任何底层 HTTP 请求。
2. **上下文初始化**：在当前线程初始化 `TokenUsageContext`（基于 `ThreadLocal`）。支持方法嵌套调用场景（重入计数保护，避免内层清理破坏外层统计）。
3. **过程采集**：方法执行期间，每次 `LlmGuardClient` 完成一次有效模型响应（含故障转移后的成功请求、含 JSON 自修复的每一轮请求），将响应报文中的 `usage.total_tokens` 累加至 `TokenUsageContext`。
* *兜底策略*：若某些第三方兼容接口未返回 `usage` 字段，按字符长度做保守估算（例如中文字符约 1.5 Token、英文单词约 1.3 Token）并记录告警日志，避免限流被绕过。


4. **事后扣减与清理**：在 `finally` 块中读取本次累计消耗总量，原子写入 `TokenQuotaStore`；无论业务方法成功或抛异常，均强制清理 `ThreadLocal` 防止线程池复用导致内存泄漏与串号。

**可扩展存储接口（SPI）**

* 定义 `TokenQuotaStore` 接口，核心方法包含：查询剩余额度 / 检查是否超限、原子累加已用 Token 并设置过期窗口。
* 内置 `InMemoryTokenQuotaStore`（基于 `ConcurrentHashMap` + `AtomicLong` 实现线程安全的固定窗口计数，并带惰性过期清理），外部可通过自定义 Bean 自动覆盖（如后续接入 Redis Lua 脚本）。

---

### FR-04：结构化调用审计日志（优先级：P1）

**功能描述**
每次调用 `LlmGuardClient` 结束（无论成功或失败），统一输出一条结构化日志，方便开发者排查慢请求、统计成本与监控降级频率。

**必选日志字段**

| 字段名 | 类型 | 说明 |
| --- | --- | --- |
| `traceId` | String | 本次调用唯一追踪 ID（优先复用 MDC 中的 traceId，缺失则自动生成短 UUID） |
| `provider` | String | 最终响应的 Provider 名称 |
| `model` | String | 实际使用的模型名 |
| `status` | Enum | `SUCCESS` / `FAILED` / `QUOTA_EXCEEDED` |
| `latencyMs` | Long | 本次逻辑调用总耗时（毫秒，含转移与修复重试） |
| `promptTokens` | Long | 累计输入 Token |
| `completionTokens` | Long | 累计输出 Token |
| `totalTokens` | Long | 累计总 Token |
| `failoverCount` | Int | 发生故障转移的次数（0 表示主节点一次成功） |
| `repairAttempts` | Int | 触发 JSON 自修复的次数（0 表示一次解析成功） |
| `errorCode` | String | 失败时的简要错误码或异常类型（成功时为空） |

**安全脱敏规则**

* `llm.guard.audit.log-payload` 默认值为 `false`，生产环境默认**严禁**打印完整 Prompt 内容、模型回复正文及 API Key。
* 仅在本地调试显式开启为 `true` 时，才以 `DEBUG` 级别打印截断后的请求与响应报文。

---

### FR-05：Spring Boot 3 自动装配（优先级：P0）

**详细规则**

1. 通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` 注册 `LlmGuardAutoConfiguration`。
2. 支持总开关 `llm.guard.enabled`（默认 `true`）；设为 `false` 时所有核心 Bean 与 AOP 切面均不加载。
3. 所有内置核心 Bean（`TokenQuotaStore`、`JsonRepairEngine`、`AuditLogger`、`LlmGuardClient`、`LlmRateLimitAspect`）均标注 `@ConditionalOnMissingBean`，保证接入方可按需无痛替换任意组件。
4. 启动参数校验：若 `enabled=true` 且 `providers` 列表为空，启动阶段给出明确告警或友好配置提示（避免运行时报模糊的空指针异常）。

---

### FR-06：零成本可运行演示工程 `llm-guard-demo`（优先级：P1）

**功能描述**
在仓库内提供独立可运行的 Spring Boot Demo 模块，内置一个本地模拟上游大模型的 Mock Controller，使任何克隆仓库的开发者在**不填写任何真实 API Key、不花一分钱**的情况下，30 秒内跑通并亲眼验证全部核心特性。

**内置演示场景接口**

1. `GET /demo/failover`：配置主节点指向本地模拟 429 接口、备节点指向本地正常接口，演示自动无感切换并返回审计轨迹。
2. `GET /demo/json-repair`：模拟模型第 1 次吐出带废话且缺逗号的脏 JSON、第 2 次收到错误回传后输出合法 JSON，最终成功反序列化为 Java Record。
3. `GET /demo/rate-limit?userId=u1`：配置 `maxTokens=100`，连续请求第 1 次成功扣减，第 2 次直接触发 `@LlmRateLimit` 熔断并返回友好错误提示。

---

## 4. 配置项与异常体系规范

### 4.1 全局配置项清单（`application.yml`）

| 配置键 | 类型 | 默认值 | 必填 | 说明 |
| --- | --- | --- | --- | --- |
| `llm.guard.enabled` | Boolean | `true` | 否 | Starter 总开关 |
| `llm.guard.providers[].name` | String | — | 是 | 供应商唯一标识名（用于日志与错误追踪） |
| `llm.guard.providers[].base-url` | String | — | 是 | OpenAI 兼容接口根路径（不含 `/chat/completions`） |
| `llm.guard.providers[].api-key` | String | — | 是 | 鉴权密钥（支持环境变量占位符） |
| `llm.guard.providers[].model` | String | — | 是 | 默认调用的模型名称 |
| `llm.guard.providers[].timeout-ms` | Long | `15000` | 否 | 单次请求读取超时毫秒数 |
| `llm.guard.repair.enabled` | Boolean | `true` | 否 | 是否启用 JSON 自修复机制 |
| `llm.guard.repair.max-retries` | Int | `2` | 否 | JSON 反序列化失败后的最大修复重试次数 |
| `llm.guard.audit.enabled` | Boolean | `true` | 否 | 是否启用结构化审计日志 |
| `llm.guard.audit.log-payload` | Boolean | `false` | 否 | 是否以 DEBUG 级别打印请求/响应正文 |

### 4.2 异常体系设计

所有自定义异常均继承自非受检异常基类 `LlmGuardException`（继承 `RuntimeException`），方便 Spring 事务与全局异常处理器（`@RestControllerAdvice`）统一捕获：

| 异常类 | 触发时机 | 建议业务处理方式 |
| --- | --- | --- |
| `QuotaExceededException` | `@LlmRateLimit` 预检发现当前窗口 Token 配额耗尽 | 返回 HTTP 429，提示用户配额已用尽 |
| `ProviderClientException` | 上游返回 400/401/403/404 等不可重试的客户端错误 | 排查 API Key、模型名或 Prompt 长度配置 |
| `AllProvidersFailedException` | 配置的全部 Provider 均发生超时/429/5xx 导致调用失败 | 返回服务降级兜底文案并触发告警 |
| `JsonRepairFailedException` | 经本地清洗与最大次数自修复后仍无法反序列化为目标类 | 记录坏样例用于优化 Prompt，返回兜底结果 |

---

## 5. 非功能性需求

1. **轻量与依赖纯净**：`llm-guard-core` 仅依赖 Spring Web (`RestClient`)、Jackson 与 SLF4J，严禁引入 OkHttp、Netty、LangChain4j 等重型传递依赖，避免与宿主 Spring Boot 项目冲突。
2. **并发与线程安全**：`InMemoryTokenQuotaStore` 必须支持高并发线程安全扣减；`TokenUsageContext` 必须在任何异常路径下 100% 执行 `remove()`，杜绝线程池环境下的内存泄漏。
3. **性能损耗**：框架自身在正常路径（无转移、无修复）下引入的额外耗时应小于 5 毫秒。
4. **脱敏与安全性**：任何日志、异常堆栈消息中均不得明文输出 `api-key`。
5. **自动化测试完备度**：所有核心场景均须基于本地 Mock HTTP Server 编写离线单元测试与 Spring Boot 集成测试；GitHub Actions 流水线在无任何外网密钥条件下可全量通过 `mvn test`。

---

## 6. MVP 验收标准（Acceptance Criteria）

当以下 6 项验收标准全部通过时，即可打标签发布 `v0.1.0`：

* **AC-01（故障转移）**：配置主备 2 个 Mock 节点，主节点返回 HTTP 429 或超时，客户端自动在单次调用内切换至备节点并返回成功；审计日志中 `failoverCount=1` 且 `provider` 为备节点名称。
* **AC-02（精准不重试）**：主节点返回 HTTP 401，客户端直接抛出 `ProviderClientException`，备节点收到请求次数为 0。
* **AC-03（JSON 清洗与自修复）**：Mock 节点第 1 次返回带 Markdown 围栏且缺少右括号的非法 JSON，客户端自动携带 Jackson 错误信息发起修复请求，第 2 次返回合法 JSON 后成功映射为目标 Java Record；审计日志中 `repairAttempts=1`，且总 Token 为两次请求之和。
* **AC-04（Token 限流熔断）**：方法标注 `@LlmRateLimit(key = "#userId", maxTokens = 100, windowSeconds = 60)`。用户 `u1` 第 1 次调用实际消耗 120 Token 并成功返回；紧接着用户 `u1` 第 2 次调用直接抛出 `QuotaExceededException` 且不发起 HTTP 请求；此时用户 `u2` 调用不受影响。
* **AC-05（零侵入自动装配与可替换性）**：新建外部测试上下文仅引入 `llm-guard-spring-boot-starter` 依赖并配置 YAML，即可直接 `@Autowired` 注入 `LlmGuardClient`；当测试上下文自定义了 `TokenQuotaStore` Bean 时，内置内存实现自动不生效。
* **AC-06（零密钥 Demo 体验）**：克隆仓库后仅执行一条 `mvn spring-boot:run` 命令启动 `llm-guard-demo`，调用 3 个演示接口均能按预期复现故障转移、JSON 修复与限流熔断。

---

## 7. 后续版本演进路线（Roadmap）

* **v0.1.0（MVP）**：核心三件套（故障转移 + JSON 自修复 + 内存 Token 限流）+ 审计日志 + 零密钥 Demo + GitHub Actions CI。
* **v0.2.0（生产增强）**：提供可选的 `llm-guard-redis` 分布式限流模块（Lua 原子脚本）；接入 Micrometer 暴露 Prometheus 监控指标（各模型成功率、TTFT/总耗时、Token 消耗曲线）。
* **v0.3.0（生态适配）**：支持按货币预算（元/美元）而非仅按 Token 数量限流；增加对 Spring AI `ChatClient` Advisor 的适配桥接层，进一步扩大 Java 开源社区受众面。