---
title: 组件与功能概览
description: 模块结构、EasyRedisClient、分布式组件与可观测性能力概览
---

# 组件与功能概览

本文介绍当前已交付的编程接口。公共 API、配置元数据和格式基线见 [API 兼容基线](../development/build.md#4-api-兼容基线)，跨版本迁移步骤与兼容性差异见 [迁移指南](../features/migration.md)。

## 1. 使用方式与模块

Boot Starter 自动装配核心 `EasyRedisClient`，**不会自动创建锁、限流、幂等、Bloom 或 Cache 组件 Bean**。业务通过各模块工厂显式创建组件，并按 `AutoCloseable` 契约关闭组件；关闭组件不等于关闭共享的核心客户端。

| 能力 | 模块 | 主要入口 |
| --- | --- | --- |
| String、JSON、Hash、Set、ZSet、Pipeline、Pub/Sub、受控 Lua | `easy-redis-core` | `EasyRedisClient` |
| Jackson / Fastjson2 / Kryo 序列化 | `easy-redis-serializer-*` | 对应 `EasyRedisSerializer` 实现 |
| 可重入分布式锁、租约、fencing token | `easy-redis-lock` | `EasyRedisLocks`、`EasyRedisLock` |
| 令牌桶、精确滑动窗口日志 | `easy-redis-ratelimit` | `EasyRedisRateLimiters` |
| 幂等声明、完成、取消、恢复与结果回放 | `easy-redis-idempotency` | `IdempotencyStores` |
| Redis 原生 Bitmap Bloom、在线重建 | `easy-redis-bloom` | `BloomFilters` |
| Redis + Caffeine 多级缓存 | `easy-redis-cache` | `MultiLevelCaches` |
| 指标、慢命令、健康状态与优雅退出 | `easy-redis-core`、Boot Starter | Micrometer / Actuator / 生命周期回调 |

[五组件完整示例](../../examples/components/README.md) 是编译和真实 Redis 集成测试门禁的一部分。文档中的短代码只展示关键调用，运行方式、异常处理和结果断言以示例源码为准。

## 2. 核心客户端

通过 `EasyRedisClient` 访问类型化操作：

```java
client.strings().set("customer:42", customer, Duration.ofMinutes(10));
Optional<Customer> cached = client.strings().get("customer:42", Customer.class);
```

核心约束：

- String/JSON 等业务值使用自描述 serializer envelope；`default` 模式带版本，注册表按 ID 和版本读取。
- Pipeline 收集每个命令结果；`fullyResolved=false` 时表示部分结果未知，不能整批盲目重放。
- Pub/Sub 是在线消息分发，不持久化，不保证重连期间消息补发，也不是消息队列。
- Lua 必须通过 `ScriptManager` 注册，普通 `execute` 使用业务值序列化；`executeRaw` 只接受原始标量/`byte[]` 参数并返回原始字节，供锁、限流等内部协议使用。
- Cluster 多 key 操作受同 slot 校验约束，需要稳定的 `{hash-tag}`；结果未知的命令不会自动重放。

可运行源码：[simplest](../../examples/simplest)、[pipeline](../../examples/pipeline)、[pubsub](../../examples/pubsub)。

## 3. 分布式锁

```java
try (EasyRedisLock locks = EasyRedisLocks.create(client);
        LockHandle handle = locks.tryAcquire("order:{42}", Duration.ofSeconds(2)).orElseThrow()) {
    // 临界区；handle 必须在获取线程按 LIFO 顺序关闭。
}
```

- 默认可重入并启用看门狗；重入属于同一线程的同一获取会话，嵌套 handle 必须 LIFO 释放。
- `Optional.empty()` 只表示服务器明确报告他人持有且等待窗口耗尽；连接故障和结果未知是异常，不等于未获得锁。
- `LOST` 会话禁止继续重入；业务必须停止旧临界区并重新获取全新会话。固定租约、看门狗失败和关闭都会进入终态。
- fencing token 可交给下游资源拒绝旧写者，但下游必须真正校验 token。本组件不是 RedLock，也不提供跨多个独立 Redis 的多数派安全证明。
- 等待者有界；获取失败、订阅失败和看门狗注销都有明确回滚/恢复契约。生产调参与故障排查见 [排障指南](../operations/troubleshooting.md)。

## 4. 限流

```java
RateLimitRule rule = RateLimitRule.tokenBucket(100, 10, Duration.ofSeconds(1))
    .withGeneration("checkout-v1");
try (EasyRedisRateLimiter limiter = EasyRedisRateLimiters.create(client)) {
    RateLimitDecision decision = limiter.tryAcquire("checkout:user:42", rule);
    if (!decision.isAllowed()) {
        // 正常限流拒绝；读取 remaining/retryAfter，不要当作 Redis 故障。
    }
}
```

- 令牌桶和精确滑动窗口日志通过 Redis Lua 原子执行；`generation` 标识规则代际，修改规则语义时应显式更换。
- 限流拒绝是正常业务结果；Redis 错误和结果未知是异常，不会被静默转换为允许。
- 这是限流组件，不是全局限流网关，也不替代入口鉴权和配额管理。

## 5. 幂等

```java
IdempotencyFingerprint fingerprint = IdempotencyFingerprint.of(
        "63b98cb2db898b7520d83e1c5b21126f63c38ea2f7eb00eebd4dc08d1494ee");
IdempotencyRequest request = IdempotencyRequest.newRequest("payment:request-42", fingerprint,
        Duration.ofSeconds(30), Duration.ofHours(24));
IdempotencyClaim claim = store.acquire(request);
```

- 请求指纹必须是 64 位小写 SHA-256 十六进制字符串；同一 key 的不同指纹不能混用。
- `acquire` 返回是否取得执行权；声明记录包含 owner token、generation、处理超时和保留时间。
- 获得执行权的请求完成业务后调用 `complete`，使用 `IdempotencyCompletion.withResult(...)` 保存可回放结果；结果使用自描述序列化。
- `CLAIMED`/`REJECTED`、处理超时、恢复与结果未知是不同状态，不能把“重复请求未获得执行权”解释为业务已成功。
- 组件不代替业务唯一约束、数据库事务或对下游副作用的幂等处理。
- Boot 2/3/4 声明式幂等加入已有 Spring 事务时，业务方法先取得原返回值，幂等记录保持 `PROCESSING`；最外层事务成功提交后才写 `SUCCESS`。外层回滚不写成功，底层提交或 afterCommit 完成失败必须暴露 `COMMIT_UNKNOWN` 并按原 key 对账；不得把业务已返回解释为事务已提交。返回 PROCESSING 前还会确认本次事务回调确实执行且 afterCommit 已注册；外围事务的线程状态本身不能证明业务已运行，自定义事务适配器跳过回调时仍 fail-closed。

完整 claim → complete → duplicate/result replay 见 [`ComponentsDemo`](../../examples/components/src/main/java/io/github/easyredis/example/components/ComponentsDemo.java)。

## 6. Bloom 过滤器

```java
try (BloomFilter filter = BloomFilters.open(client, "registered-users",
        BloomFilterSettings.of(1_000_000, 0.01))) {
    filter.add("user:42");
    boolean possiblyPresent = filter.mightContain("user:42");
}
```

- 使用 Redis 原生 Bitmap，不依赖 RedisBloom 服务端模块；`mightContain=true` 只表示可能存在，存在配置的误判率。
- `mightContain=false` 是组件语义下的确定不存在，但调用方仍需考虑数据来源是否完整以及重建代际。
- 重建通过状态持久化和 CAS 切换支持恢复；应结合 [监控指标](../operations/metrics-catalog.md) 观察容量和重建状态。

## 7. 多级缓存

```java
MultiLevelCache<String, Customer> cache = MultiLevelCaches.<String, Customer>builder(client,
        "customer", (key) -> CacheLoadResult.of(loadCustomer(key)))
    .keyEncoder(CacheKeyEncoder.stringKeys())
    .valueType(Customer.class)
    .build();
```

- Redis 是共享缓存，Caffeine 是可选 L1；put/get、null 缓存、加载、版本和失效协议由组件统一管理。
- L1 是本地副本，不同节点最终一致，不提供跨节点强一致读；Pub/Sub 失效消息可能因断线丢失，业务必须接受 TTL 和重建边界。
- 自定义 null 缓存标记只能放在组件控制的 payload 中，禁止业务直接写相同协议键。
- 可通过已存在的实例级配置启用防护；不要把 Cache 组件误认为 Spring Cache 注解实现。

可运行示例：[五组件 Cache 调用](../../examples/components/src/main/java/io/github/easyredis/example/components/ComponentsDemo.java)。

## 8. 可观测性与生命周期

- 核心命令指标、慢命令、连接状态、组件指标与错误码见 [指标参考](../operations/metrics-catalog.md)。
- Boot 3 提供 Micrometer 和 Actuator 接线；不要把“已注册客户端”解释为 Redis 已连通，客户端首次命令才建立实际连接。
- 优雅退出先拒绝新工作，再等待已接纳命令/锁会话等长生命周期工作收尾；超过 drain 窗口后作用域失效，后续命令 fail-fast。
- 压测、故障注入和 24h soak 的已执行结果见 [发布验收记录](../release/guide.md)；示例测试通过不等于生产容量或高可用验收。

下一步：[部署指南](../operations/deployment.md) · [安全指南](../security/index.md) · [排障指南](../operations/troubleshooting.md) · [FAQ](../operations/faq.md)。
