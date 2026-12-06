# 技术设计文档 (TDD)：spring-boot-llm-guard

| 文档属性 | 内容 |
| --- | --- |
| **对应 PRD 版本** | v0.1.0（MVP） |
| **基础包路径** | `io.github.llmguard.core` / `io.github.llmguard.autoconfigure` |
| **运行环境** | Java 21 / Spring Boot 3.2+ |
| **核心底层依赖** | Spring `RestClient` + JDK `HttpClient`（零第三方 HTTP 依赖）、Jackson、SLF4J、Spring AOP |

---

## 1. 总体架构与请求生命周期

为保持 `llm-guard-core` 纯净且易于单测，核心层**不标注任何 Spring 扫描注解**（无 `@Component`、`@Service`），全部通过 `llm-guard-spring-boot-autoconfigure` 中的 `@Bean` 工厂方法装配，且所有核心组件均面向接口编程。

### 1.1 模块依赖方向

1. `llm-guard-core`：仅依赖 `spring-web`（`RestClient`）、`jackson-databind` 与 `slf4j-api`。包含客户端、故障转移、JSON 修复、限流存储接口与审计接口。
2. `llm-guard-spring-boot-autoconfigure`：依赖 `llm-guard-core`、`spring-boot-autoconfigure`、`spring-aop`。负责绑定 YAML 配置、解析 `@LlmRateLimit` 注解与装配默认 Bean。
3. `llm-guard-spring-boot-starter`：无 Java 代码，仅聚合上述模块依赖。

### 1.2 一次受保护调用的完整执行链路

当业务方法同时标注了 `@LlmRateLimit` 并调用 `LlmGuardClient.chatForObject(...)` 时，执行顺序如下：

1. **AOP 前置熔断**：`LlmRateLimitAspect` 解析 SpEL 生成限流 Key，调用 `TokenQuotaStore.check(...)`。若已超额，先通过 `AuditLogger` 记录 `QUOTA_EXCEEDED` 事件，再直接抛出 `QuotaExceededException`。
2. **上下文入栈**：切面调用 `TokenUsageContext.enter()` 在当前线程压入一个新的统计帧（支持嵌套调用重入）。
3. **故障转移执行**：`DefaultLlmGuardClient` 遍历有序的 Provider 列表，通过独立的 `RestClient` 发起 OpenAI 兼容协议请求；遇到超时、网络异常、HTTP 429 或 5xx 自动切换至下一节点并累加 `failoverCount`；遇到 400/401/403/404 立即抛出 `ProviderClientException`。
4. **首轮 Token 采集**：拿到首个成功响应后，提取 `usage`（若上游缺失则降级走 `TokenEstimator` 估算），写入当前逻辑调用的累加器并同步上报至 `TokenUsageContext`。
5. **结构化清洗与自修复**：若为强类型调用，移交 `JsonRepairEngine.parseOrRepair(...)`。先做零成本本地清洗与 Jackson 反序列化；若失败，则通过回调再次发起修复请求，每次修复请求的 Token 均实时累加。
6. **审计落盘**：无论成功或异常，在 `DefaultLlmGuardClient` 的 `finally` 块中汇总延迟、状态、降级次数、修复次数与累计 Token，组装 `AuditRecord` 交给 `AuditLogger.record(...)`。
7. **AOP 事后实扣与清理**：业务方法退出（无论正常返回或抛异常），切面在 `finally` 块中调用 `TokenUsageContext.exit()` 取出本帧消耗总量，若大于 0 则调用 `TokenQuotaStore.consume(...)` 原子扣减；若存在外层嵌套帧，则将消耗向上合并，彻底清空 `ThreadLocal`。

---

## 2. 核心数据结构与异常体系（Java 21）

### 2.1 对话请求、响应与 Token 统计

```java
package io.github.llmguard.core.model;

import java.util.List;
import java.util.Map;

public enum MessageRole {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant");

    private final String value;

    MessageRole(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }
}

public record ChatMessage(MessageRole role, String content) {
    public ChatMessage {
        if (role == null) {
            throw new IllegalArgumentException("role must not be null");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("content must not be blank");
        }
    }

    public static ChatMessage system(String content) {
        return new ChatMessage(MessageRole.SYSTEM, content);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage(MessageRole.USER, content);
    }

    public static ChatMessage assistant(String content) {
        return new ChatMessage(MessageRole.ASSISTANT, content);
    }
}

/**
 * 统一大模型调用请求（OpenAI Chat Completions 兼容子集）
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

    /** 追加消息生成新请求（用于 JSON 自修复回传上下文） */
    public LlmRequest appendMessages(List<ChatMessage> additional) {
        var merged = new java.util.ArrayList<ChatMessage>(this.messages.size() + additional.size());
        merged.addAll(this.messages);
        merged.addAll(additional);
        return new LlmRequest(merged, this.temperature, this.maxTokens, this.extraParams);
    }
}

/**
 * 不可变 Token 消耗对象，支持多轮重试累加
 */
public record TokenUsage(long promptTokens, long completionTokens, long totalTokens, boolean estimated) {
    public static final TokenUsage ZERO = new TokenUsage(0, 0, 0, false);

    public TokenUsage plus(TokenUsage other) {
        if (other == null) {
            return this;
        }
        return new TokenUsage(
                this.promptTokens + other.promptTokens,
                this.completionTokens + other.completionTokens,
                this.totalTokens + other.totalTokens,
                this.estimated || other.estimated
        );
    }
}

/**
 * 单次底层模型响应与最终封装响应
 */
public record LlmResponse(
        String content,
        String providerName,
        String model,
        TokenUsage usage,
        int failoverCount,
        long latencyMs
) {}

/**
 * 强类型结构化调用的完整返回（包含反序列化结果与治理元数据）
 */
public record GuardedResult<T>(
        T data,
        String rawContent,
        String providerName,
        String model,
        TokenUsage totalUsage,
        int failoverCount,
        int repairAttempts,
        long latencyMs
) {}

```

### 2.2 不可变配置模型（核心层与 Spring 配置解耦）

```java
package io.github.llmguard.core.config;

public record ProviderConfig(
        String name,
        String baseUrl,
        String apiKey,
        String model,
        long timeoutMs
) {
    public ProviderConfig {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("provider name is required");
        if (baseUrl == null || baseUrl.isBlank()) throw new IllegalArgumentException("provider baseUrl is required");
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("provider apiKey is required");
        if (model == null || model.isBlank()) throw new IllegalArgumentException("provider model is required");
        if (timeoutMs <= 0) timeoutMs = 15_000L;
    }

    /** 防止日志或调试误打印密钥 */
    @Override
    public String toString() {
        return "ProviderConfig[name=%s, baseUrl=%s, model=%s, timeoutMs=%d, apiKey=***]"
                .formatted(name, baseUrl, model, timeoutMs);
    }
}

public record RepairConfig(boolean enabled, int maxRetries) {
    public static final RepairConfig DEFAULT = new RepairConfig(true, 2);

    public RepairConfig {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
    }
}

public record AuditConfig(boolean enabled, boolean logPayload, int maxPayloadLength) {
    public static final AuditConfig DEFAULT = new AuditConfig(true, false, 500);
}

```

### 2.3 异常体系定义

```java
package io.github.llmguard.core.exception;

import java.util.List;

public abstract class LlmGuardException extends RuntimeException {
    private final String errorCode;

    protected LlmGuardException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected LlmGuardException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}

public class QuotaExceededException extends LlmGuardException {
    private final String quotaKey;
    private final long usedTokens;
    private final long maxTokens;
    private final long resetAfterSeconds;

    public QuotaExceededException(String quotaKey, long usedTokens, long maxTokens,
                                  long resetAfterSeconds, String message) {
        super("QUOTA_EXCEEDED", message);
        this.quotaKey = quotaKey;
        this.usedTokens = usedTokens;
        this.maxTokens = maxTokens;
        this.resetAfterSeconds = resetAfterSeconds;
    }

    public String getQuotaKey() { return quotaKey; }
    public long getUsedTokens() { return usedTokens; }
    public long getMaxTokens() { return maxTokens; }
    public long getResetAfterSeconds() { return resetAfterSeconds; }
}

public class ProviderClientException extends LlmGuardException {
    private final String providerName;
    private final int httpStatus;

    public ProviderClientException(String providerName, int httpStatus, String message) {
        super("PROVIDER_CLIENT_ERROR_" + httpStatus, message);
        this.providerName = providerName;
        this.httpStatus = httpStatus;
    }

    public String getProviderName() { return providerName; }
    public int getHttpStatus() { return httpStatus; }
}

public record ProviderFailure(String providerName, Integer httpStatus, String reason) {}

public class AllProvidersFailedException extends LlmGuardException {
    private final List<ProviderFailure> failures;

    public AllProvidersFailedException(List<ProviderFailure> failures) {
        super("ALL_PROVIDERS_FAILED", "All configured LLM providers failed: " + failures);
        this.failures = List.copyOf(failures);
    }

    public List<ProviderFailure> getFailures() { return failures; }
}

public class JsonRepairFailedException extends LlmGuardException {
    private final String lastRawContent;
    private final int attempts;

    public JsonRepairFailedException(String lastRawContent, int attempts, String message, Throwable cause) {
        super("JSON_REPAIR_FAILED", message, cause);
        this.lastRawContent = lastRawContent;
        this.attempts = attempts;
    }

    public String getLastRawContent() { return lastRawContent; }
    public int getAttempts() { return attempts; }
}

```

---

## 3. 四大核心组件接口签名与设计规范

### 3.1 `LlmGuardClient`（统一调用门面）

对外提供文本对话与强类型对象映射两类入口，屏蔽故障转移、JSON 修复与审计上报细节。

```java
package io.github.llmguard.core.client;

import io.github.llmguard.core.model.GuardedResult;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;

public interface LlmGuardClient {

    /** 简单单轮文本对话 */
    default String chat(String userPrompt) {
        return chat(LlmRequest.ofUserPrompt(userPrompt)).content();
    }

    /** 完整请求对象对话（受故障转移、审计与限流上下文保护） */
    LlmResponse chat(LlmRequest request);

    /**
     * 强类型结构化调用：自动执行本地清洗 + Jackson 反序列化 + 异常回传自修复
     * 直接返回目标 Java Record / POJO
     */
    default <T> T chatForObject(LlmRequest request, Class<T> targetType) {
        return chatForObjectWithMeta(request, targetType).data();
    }

    /** 简化版强类型调用 */
    default <T> T chatForObject(String systemPrompt, String userPrompt, Class<T> targetType) {
        return chatForObject(LlmRequest.of(systemPrompt, userPrompt), targetType);
    }

    /** 强类型调用并返回完整治理元数据（耗时、降级次数、修复次数、累计 Token） */
    <T> GuardedResult<T> chatForObjectWithMeta(LlmRequest request, Class<T> targetType);
}

```

**底层 HTTP 与故障转移实现要点**：

* **零外部依赖超时控制**：启动时为每个 `ProviderConfig` 预先构建独立的 `RestClient`，底层绑定 `JdkClientHttpRequestFactory`（基于 Java 21 内置 `java.net.http.HttpClient`），独立设置 `connectTimeout` 与 `readTimeout`，避免每次请求重复创建客户端实例。
* **精确异常分流**：
* `HttpClientErrorException` 且状态码为 `429`：归类为**可转移异常**，记录 `ProviderFailure` 后切换下一节点。
* `HttpClientErrorException` 且状态码为 `400 / 401 / 403 / 404`：立即包装为 `ProviderClientException` 向上抛出，**终止故障转移**。
* `HttpServerErrorException`（5xx）或 `ResourceAccessException`（超时/断连）：归类为**可转移异常**，切换下一节点。


* **修复期定向路由**：结构化自修复触发第 2 轮请求时，默认从本轮刚刚成功的 Provider 索引开始发送（保持对话风格一致），若该节点恰好在此时异常，再顺延转移至后续备用节点。

---

### 3.2 `TokenQuotaStore`（限流配额存储 SPI）

面向接口设计，确保 v0.1.0 的单机内存实现与 v0.2.0 的 Redis Lua 分布式实现无缝切换。

```java
package io.github.llmguard.core.quota;

/**
 * 配额检查结果快照
 */
public record QuotaStatus(
        boolean allowed,
        long usedTokens,
        long maxTokens,
        long remainingTokens,
        long resetAfterSeconds
) {}

/**
 * Token 限流存储扩展接口（SPI）
 */
public interface TokenQuotaStore {

    /**
     * 事前检查：判断指定 key 在当前时间窗口内是否仍有剩余配额
     * 仅做只读检查，不扣减配额
     */
    QuotaStatus check(String key, long maxTokens, long windowSeconds);

    /**
     * 事后实扣：向当前时间窗口原子累加本次实际消耗的 Token 数量
     *
     * @param key           限流维度键（由 SpEL 解析得到）
     * @param tokens        本次实际消耗 Token 数（必须大于 0）
     * @param windowSeconds 时间窗口长度（秒）
     * @return 扣减后的当前窗口累计总消耗
     */
    long consume(String key, long tokens, long windowSeconds);

    /**
     * 重置指定 key 的配额（便于测试与运维手工解封）
     */
    void reset(String key);
}

```

**内置实现 `InMemoryTokenQuotaStore` 线程安全设计**：

* 数据结构：`ConcurrentHashMap` 映射 `key` 到 `WindowBucket`。
* `WindowBucket` 保存 `volatile long windowStartEpochSec` 与 `AtomicLong consumedTokens`。
* 使用 `map.compute(key, ...)` 进行窗口过期的原子重置与累加，确保高并发下不会出现“旧窗口归零覆盖新写入”的竞态问题。
* 为防止大量临时用户 Key 撑爆内存，在 `consume` 中按固定间隔（例如每累计 1024 次写入）触发一次轻量级过期 Key 清理。

**配套组件 `TokenUsageContext`（支持嵌套调用的 ThreadLocal 栈）**：

```java
package io.github.llmguard.core.context;

import io.github.llmguard.core.model.TokenUsage;

public final class TokenUsageContext {
    // 内部维护 Deque<MutableUsage>，避免嵌套 @LlmRateLimit 相互覆盖
    public static void enter() { /* 压入新统计帧 */ }

    public static void record(TokenUsage usage) { /* 向栈顶帧累加 Token；若栈空则静默忽略 */ }

    public static TokenUsage exit() {
        /* 弹出栈顶帧；若栈中仍有外层帧，将本帧消耗向上累加；若栈为空则调用 ThreadLocal.remove() */
        return TokenUsage.ZERO;
    }
}

```

---

### 3.3 `JsonRepairEngine`（结构化输出清洗与自修复引擎）

核心设计点是**通过函数式回调 `RepairInvoker` 解除循环依赖**——`JsonRepairEngine` 不直接持有 `LlmGuardClient`，只负责“清洗、校验、构造修复 Prompt、驱动重试”。

```java
package io.github.llmguard.core.repair;

import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.model.TokenUsage;

/**
 * 修复重试回调，由客户端注入（复用故障转移能力）
 */
@FunctionalInterface
public interface RepairInvoker {
    LlmResponse invoke(LlmRequest repairRequest);
}

/**
 * 解析与修复执行结果
 */
public record RepairResult<T>(
        T data,
        String finalRawContent,
        int repairAttempts,
        TokenUsage extraUsage,
        int extraFailoverCount,
        String finalProvider,
        String finalModel
) {}

public interface JsonRepairEngine {

    /**
     * 一级本地清洗（纯本地字符串处理，零 Token 消耗）：
     * 1. 剥离 Markdown 代码块围栏
     * 2. 提取最外层有效 JSON 对象或数组子串
     */
    String sanitize(String rawContent);

    /**
     * 校验目标类型，失败时按策略构造错误上下文回调模型自修复
     *
     * @param originalRequest 原始请求（用于保留任务意图）
     * @param initialResponse 首轮模型响应
     * @param targetType      目标 Java Record / POJO 类型
     * @param invoker         底层重发回调
     * @throws io.github.llmguard.core.exception.JsonRepairFailedException 超过最大重试次数仍无法解析
     */
    <T> RepairResult<T> parseOrRepair(
            LlmRequest originalRequest,
            LlmResponse initialResponse,
            Class<T> targetType,
            RepairInvoker invoker
    );
}

```

**自修复 Prompt 构造细节**：

1. **字段结构提取**：针对 Java 21 `record`，直接通过 `targetType.getRecordComponents()` 提取每个字段的名称与简单类型名；针对普通 POJO，通过 Jackson `ObjectMapper.getSerializationConfig().introspect(...)` 提取属性列表，拼装成极简的字段骨架提示，大幅提高第 1 次修复成功率。
2. **上下文防膨胀**：每轮修复仅保留 `originalRequest` + **最近一次**错误响应与解析异常摘要（不无限拼接所有历史错误轮次），既节省 Token 又防止模型陷入重复错误。
3. **修复指令模板**：
* `assistant` 角色：填入上一轮模型输出的错误文本。
* `user` 角色：填入固定约束提示，包含 Jackson 报错摘要（截断至 300 字符内）、目标字段骨架，并强调“只输出严格合法的 JSON，不要附加任何解释或 Markdown 标记”。



---

### 3.4 `AuditLogger`（结构化审计日志接口）

```java
package io.github.llmguard.core.audit;

import java.time.Instant;

public enum CallStatus {
    SUCCESS,
    FAILED,
    QUOTA_EXCEEDED
}

public record AuditRecord(
        String traceId,
        Instant timestamp,
        String provider,
        String model,
        CallStatus status,
        long latencyMs,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        boolean tokenEstimated,
        int failoverCount,
        int repairAttempts,
        String errorCode,
        String errorMessage,
        String requestPayloadPreview,   // logPayload=false 时恒为 null
        String responsePayloadPreview   // logPayload=false 时恒为 null
) {}

public interface AuditLogger {

    /**
     * 输出单次调用的审计记录
     * 实现类不得抛出异常影响主业务流程
     */
    void record(AuditRecord record);
}

```

**默认实现 `Slf4jAuditLogger` 规范**：

* **TraceId 获取**：优先读取 `MDC.get("traceId")`，为空则生成 12 位短随机字符串，方便接入方串联微服务链路。
* **日志级别分级**：`SUCCESS` 输出 `INFO`；`QUOTA_EXCEEDED` 输出 `WARN`；`FAILED` 输出 `ERROR`。仅当 `auditConfig.logPayload()` 为 `true` 且 `logger.isDebugEnabled()` 时，额外打印截断后的预览正文。
* **单行结构化格式**：统一输出 `key=value` 键值对格式，天然兼容 ELK、Loki 与人工肉眼扫读：
`llm_guard_audit traceId=a1b2c3d4 provider=zhipu-backup model=glm-4-flash status=SUCCESS latencyMs=842 promptTokens=120 completionTokens=64 totalTokens=184 failoverCount=1 repairAttempts=1 errorCode=-`

---

## 4. 自动装配、AOP 与 SpEL 关键实现设计

### 4.1 `LlmGuardProperties` 绑定与转换

```java
package io.github.llmguard.autoconfigure.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;
import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "llm.guard")
public class LlmGuardProperties {
    private boolean enabled = true;
    private List<ProviderProperties> providers = new ArrayList<>();
    private RepairProperties repair = new RepairProperties();
    private AuditProperties audit = new AuditProperties();
    // 标准 getter/setter 及 toCoreConfigs() 转换方法
}

```

### 4.2 `LlmRateLimitAspect` 性能优化点

为确保满足 PRD 中“框架自身额外耗时小于 5 毫秒”的非功能指标，AOP 切面必须做两处缓存优化：

1. **SpEL 表达式编译缓存**：使用 `ConcurrentHashMap` 缓存 `String expressionString` 到已编译的 `org.springframework.expression.Expression` 对象，避免每次接口调用重复词法解析。
2. **参数名发现器复用**：全局复用单例 `DefaultParameterNameDiscoverer`，结合 `MethodBasedEvaluationContext` 提取 `#userId` 等入参；若解析结果为 `null` 或空白字符串，降级使用 `"anonymous"` 并打印 `WARN` 日志，防止切面因空键抛出 `NullPointerException`。

---

## 5. 关键边界场景处理规范

| 边界场景 | 处理策略 |
| --- | --- |
| **上游兼容接口不返回 `usage` 字段** | 启用内置 `SimpleTokenEstimator`：统计输入与输出文本，按中文/CJK 字符 1.5 Token、ASCII 词段按长度除 4 向上取整保守估算，并在 `TokenUsage` 中标记 `estimated=true`。 |
| **模型返回 JSON 包含多余未知字段** | `JsonRepairEngine` 内部基于注入的 `ObjectMapper` 执行 `copy()` 派生独立副本，默认关闭 `FAIL_ON_UNKNOWN_PROPERTIES`（避免模型多输出一个无关字段就触发无谓重试），同时保留对缺字段与类型错误的严格校验。 |
| **同一请求内嵌套调用多个标注 `@LlmRateLimit` 的方法** | 依赖 `TokenUsageContext` 的栈式帧设计：内层方法扣减自身 Key 配额的同时，将消耗合并到外层帧，外层方法退出时也能准确计入总账，避免漏扣或串号。 |
| **单次调用消耗超过剩余配额** | 本次已放行的调用正常返回（不中途丢弃已花钱生成的结果），并将完整消耗写入 `TokenQuotaStore`；紧随其后的下一次请求将在 AOP 前置阶段直接被拦截。 |
| **应用启动时 `providers` 配置为空** | 在 `LlmGuardAutoConfiguration` 构造 `DefaultLlmGuardClient` 时若检测到列表为空，打印醒目 `WARN` 提示；首次发起调用时直接抛出明确的 `IllegalStateException("No LLM providers configured under llm.guard.providers")`。 |