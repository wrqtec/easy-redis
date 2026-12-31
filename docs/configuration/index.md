---
title: 配置参考
description: easy.redis 配置项、默认值、校验规则与热更新范围
---

# 配置参考

本文档是 `easy.redis.*` 配置全集的权威参考，与代码逐项核对：

- 绑定 DTO：`easy-redis-core` 的 `io.github.easyredis.core.config.spec`（`RedisSpec` / `EasyRedisSpec` 及子 Spec）。
- 不可变运行时模型与默认值：`io.github.easyredis.core.config` 的 `*Settings.defaults()` 与 `EasyRedisInstanceConfig`。
- Boot 绑定入口：`easy-redis-autoconfigure-boot2` / `easy-redis-autoconfigure-boot3` / `easy-redis-autoconfigure-boot4` 的 `EasyRedisProperties`（`@ConfigurationProperties("easy.redis")`，继承 `EasyRedisSpec`）。
- 配置元数据：三个 autoconfigure 模块的 `META-INF/additional-spring-configuration-metadata.json`（内容一致）。

约定：

- 所有字段都是 boxed 类型或 `String`，**`null`（未配置）不等于显式值**：未配置时由 `SpecConverter` 回落到下表列出的默认值；默认值永远不硬编码在绑定 DTO 里。
- 字符串枚举（`mode`、`read-preference`、`ttl-policy`、`big-key-policy`）大小写不敏感，非法值在启动时以 `EasyRedisConfigurationException` fail fast，不产生"静默生效"的配置。
- Duration 由 Spring Binder 原生解析（如 `2s`、`500ms`）；配置值必须经过 Spring 属性绑定，core 不解析原始字符串。
- 脱敏纪律：`password`、`sentinel-password`、`tls.keystore-password`、`tls.truststore-password` 永不进日志、指标标签或异常消息；失败分析与脱敏摘要不回显凭据。
- 顶层属性与 `easy.redis.instances.<name>.*` 接受**同一套实例属性**（下表"作用域"标注除外）。

## 1. 顶层属性（Boot 层）

| 属性 | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `easy.redis.enabled` | Boolean | `true` | 总开关。`false` 时整个 easy-redis 自动装配（含健康指示器）退出；命名实例不受独立开关控制。仅 Boot 层消费，core 转换忽略。 |
| `easy.redis.legacy-warn` | Boolean | `true` | 当类路径同时存在 `spring-boot-starter-data-redis`（`RedisOperations`）时启动告警，提示只用一套客户端。`false` 静默。仅 Boot 层消费。 |
| `easy.redis.instances` | `Map<String, RedisSpec>` | 空 | 命名实例。实例名必须匹配 `[a-z][a-z0-9-]*`；保留名 `default`、`manager` 被拒绝。**命名实例不继承顶层任何值**——每个实例完全由自己的键定义。 |
| `easy.redis.primary-instance` | String | 无（回退 `default`） | 未限定符注入时使用的实例名；必须指向 `default` 实例或某个已配置的命名实例，否则启动失败。 |
| `easy.redis.refresh.enabled` | Boolean | `true` | 是否装配配置刷新端口与触发器。Spring Cloud Context 存在时自动桥接 `EnvironmentChangeEvent`，也可调用 `EasyRedisRefreshTrigger.refresh()`。 |
| `easy.redis.refresh.generation-enabled` | Boolean | `false` | Boot 2/3/4 重建时是否使用稳定 `GenerationRoutingClient` 外观并发布新 client generation。默认保留原有直接替换 client 行为。 |
| `easy.redis.refresh.generation-max-retention` | Duration | `30s` | generation 模式下旧代最长保留时间，必须 `> 0`；到期使旧 Scope、SCAN、锁 admission 与 Pub/Sub 订阅按各自语义退出或重建。 |
| `easy.redis.ratelimit.enabled` | Boolean | `true` | 是否装配 `@RateLimiter` 切面；仅在 `easy-redis-ratelimit` 与 Spring AOP 存在时生效。 |
| `easy.redis.ratelimit.aspect-order` | Integer | `-400` | 限流切面顺序，默认位于 `@EasyLock (-300)`、幂等、缓存与事务外层。 |

### 1.1 全局共享资源

这些键只定义在顶层，由所有实例共享，不属于单个 `RedisSpec`。

| 键 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `easy.redis.client-resources.io-threads` | Integer | `4` | Lettuce 共享 I/O 线程数，必须 `>= 1`。 |
| `easy.redis.client-resources.computation-threads` | Integer | `4` | Lettuce 共享计算线程数，必须 `>= 1`。 |
| `easy.redis.client-resources.shutdown-quiet-period` | Duration | `0s` | 关闭共享线程前的静默期，必须 `>= 0`。 |
| `easy.redis.client-resources.shutdown-timeout` | Duration | `5s` | 关闭共享线程的最长等待，必须 `> 0`。 |

## 2. 实例属性（顶层与 `instances.<name>` 共用）

下表"属性"列相对实例根书写：顶层即 `easy.redis.<属性>`，命名实例即 `easy.redis.instances.<name>.<属性>`。

### 2.1 拓扑与连接

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `mode` | String | `standalone` | `standalone` / `master-replica` / `sentinel` / `cluster`（大小写不敏感）。 |
| `database` | Integer | `0` | 逻辑库索引。非 cluster 模式 `0..15`；cluster 模式**必须为 0**，否则启动失败。 |
| `nodes` | `List<String>` | 空 | 数据节点地址 `host:port`，IPv6 用 `[host]:port`。sentinel 模式下必须为空（数据节点由 sentinel 发现）。 |
| `username` | String | 无 | ACL 用户名；**必须配套 `password`**，否则启动失败。 |
| `password` | String | 无 | 数据节点 ACL 密码。脱敏：永不进日志。 |
| `sentinel-password` | String | 无 | Sentinel 节点自身密码（仅 sentinel 模式），与业务数据面凭据相互独立。脱敏：永不进日志。 |
| `read-preference` | String | `master` | `master` / `replica` / `prefer-replica`（大小写不敏感）。standalone 模式拒绝非 `master` 值（启动失败）。组件内部维护连接不服从读偏好。 |
| `connect-timeout` | Duration | `2s` | 建立连接超时；必须为正。 |
| `command-timeout` | Duration | `3s` | 单命令超时；必须为正。 |
| `critical` | Boolean | `true` | 是否参与 readiness 门控。`true` 时该实例探活 `DOWN`/`UNKNOWN` 使 `easyRedis` 健康指示器报 `DOWN`（readiness 组 → 503）；`DEGRADED` 或非关键实例失败只降级（仍 200）。辅助实例可设 `false`。 |
| `key-prefix` | String | 空 | 全局 key 前缀，由 KeyCodec 统一编码；调用方与组件不可绕过。 |
| `channel-prefix` | String | 空 | 全局 Pub/Sub channel 前缀；与 `key-prefix` 独立。 |

### 2.2 数据安全策略

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `ttl-policy` | String | `off` | 无 TTL 写入的处置：`off` / `warn`（记日志放行）/ `reject`（拒绝）。对已带 TTL 的 key 保持原 TTL（`PRESERVE`）。 |
| `big-key-policy` | String | `warn` | Big-key 防护反应模式：`off` / `warn` / `reject`。默认 warn：记录告警不阻断。 |

### 2.3 TLS（`tls.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `tls.enabled` | Boolean | `false` | 是否使用 TLS 连接。 |
| `tls.verify-peer` | Boolean | `true` | 是否校验对端主机名。仅在受控测试环境可关闭。 |
| `tls.keystore-path` | String | 无 | **保留字段**，core 与 Boot 均不消费；当前没有通过该属性或公共 customizer 配置 mTLS 客户端证书的入口。 |
| `tls.keystore-password` | String | 无 | 保留字段，core 与 Boot 均不消费；即使配置也不会加载私钥，仍按敏感值脱敏。 |
| `tls.truststore-path` | String | 无 | 保留字段，core 与 Boot 均不消费；CA 证书必须导入运行 JVM 的信任库，不能依赖此属性。 |
| `tls.truststore-password` | String | 无 | 保留字段，core 与 Boot 均不消费；仍按敏感值脱敏。 |

### 2.4 连接池（`pool.*`）

阻塞/独占命令的**专用连接池**（`BlockingCommandPool`），与普通异步命令的共享连接相互独立。

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `pool.max-active` | Integer | `32` | 池上限（含借出与空闲）；必须 `>= 1`。 |
| `pool.max-idle` | Integer | `16` | 最大空闲连接；`0 ≤ max-idle ≤ max-active`。 |
| `pool.min-idle` | Integer | `4` | 最小空闲连接；`0 ≤ min-idle ≤ max-idle`。 |
| `pool.max-wait` | Duration | `1s` | 池耗尽时等待借出的最长时间；必须为正。超时即失败，不无限等待。 |

### 2.5 背压容量（`capacity.*`）

准入控制（admission control）有界容量，超出等待队列与超时预算时按背压规则快速失败。

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `capacity.max-in-flight` | Integer | `1024` | 同时在途命令许可上限；必须为正。 |
| `capacity.max-waiting-callers` | Integer | `1024` | 等待许可的调用方上限；必须为正。超限立即拒绝。 |
| `capacity.max-queued-bytes` | Long | `67108864`（64 MiB） | 排队命令预留字节上限；必须为正。 |
| `capacity.max-blocking-connections` | Integer | `4` | 阻塞命令专用连接并发上限；事务 direct master 连接池也使用该上限（两类池独立计算）；必须为正。 |
| `capacity.max-pipeline-commands` | Integer | `1000` | 单批 pipeline 命令数上限；必须为正。 |
| `capacity.max-pipeline-bytes` | Long | `8388608`（8 MiB） | 单批 pipeline 估算字节上限；必须为正。 |
| `capacity.max-pipeline-connections` | Integer | `8` | pipeline 独占连接并发上限；必须为正。 |
| `capacity.pipeline-deadline` | Duration | `10s` | 单批 pipeline 提交总时限；必须为正。 |
| `capacity.max-pub-sub-messages-per-listener` | Integer | `1024` | 单个监听器的消息积压上限；必须为正。超限触发监听器背压信号，不静默丢消息。 |
| `capacity.max-pub-sub-queued-bytes` | Long | `8388608`（8 MiB） | 全部订阅的排队字节上限；必须为正。 |
| `capacity.pub-sub-threads` | Integer | `4` | 消息分发线程数；必须为正。 |

### 2.6 Cluster（`cluster.*`，仅 `mode=cluster` 有效）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `cluster.max-redirects` | Integer | `5` | MOVED/ASK 重定向跟随上限；必须为正。 |
| `cluster.topology-refresh` | Duration | `30s` | 周期拓扑刷新间隔；必须为正。 |
| `cluster.adaptive-refresh-enabled` | Boolean | `true` | 是否开启自适应拓扑刷新（MOVED/ASK/重连触发）。 |
| `cluster.cross-slot-policy` | String | `strict` | 跨 slot 多键命令处置：`strict`（fail fast，抛 `CrossSlotException`）/ `auto`（仅允许全部目标 slot 由同一 master 服务时并行拆分）。 |

### 2.7 Sentinel（`sentinel.*`，仅 `mode=sentinel` 必填）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `sentinel.master` | String | 无 | Sentinel 监控的 master 名；sentinel 模式**必填**，缺失启动失败。 |
| `sentinel.nodes` | `List<String>` | 无 | Sentinel 节点地址列表；sentinel 模式**必填**。 |

### 2.8 脚本（`scripting.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `scripting.allow-arbitrary-eval` | Boolean | `false` | 是否允许任意 `eval`。默认关闭，只允许注册脚本经 SHA 执行，防止脚本注入。 |

### 2.9 指标（`metrics.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `metrics.enabled` | Boolean | `true` | 是否注册命令耗时/背压/慢命令等指标。 |
| `metrics.percentile-histogram` | Boolean | `true` | 是否为命令耗时 Timer 发布百分位直方图（供服务端计算 P99）。 |

### 2.10 慢日志（`slow-log.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `slow-log.enabled` | Boolean | `true` | 是否启用慢命令日志。 |
| `slow-log.threshold` | Duration | `50ms` | 慢命令判定阈值；必须为正。 |
| `slow-log.sample-rate` | Double | `1.0` | 采样率，开区间 `(0, 1]`。 |
| `slow-log.queue-capacity` | Integer | `1024` | 慢日志事件队列上限（有界）；必须为正。溢出丢弃最老事件并计数，不阻塞命令路径。 |
| `slow-log.min-interval-per-command` | Duration | `10s` | 同一命令标签的最小记录间隔（防日志风暴）；必须为正。 |

### 2.11 热 key 采样（`hot-key.*`，M3）

默认关闭。开启后，同步、异步与多 key 操作在 key 编码入口进行均匀采样；只有被选中的调用会额外解析带动态 namespace 的物理 key 并计算 HMAC-SHA-256。快照和指标只暴露 64 位十六进制字符表示的 HMAC，不保存或输出原始 key，也不把 HMAC 放进指标标签。

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `hot-key.enabled` | Boolean | `false` | 是否启用有界热 key 采样。 |
| `hot-key.sample-rate` | Double | `0.01` | 每个 key 编码事件的采样率，范围 `(0, 1]`。 |
| `hot-key.window` | Duration | `10s` | 滑动窗口；内部固定为十个时间桶，至少 `10ms`。 |
| `hot-key.max-tracked-keys-per-bucket` | Integer | `1024` | 每桶最多保留的不同 HMAC 数；满桶只丢弃新身份并增加 dropped，已跟踪 key 继续计数。 |
| `hot-key.top-n` | Integer | `20` | 快照返回的最大条目数，范围 `1..100`。 |
| `hot-key.min-sample-count` | Long | `5` | 进入 TopN 所需的最小窗口样本数。 |
| `hot-key.hmac-secret` | String | 空 | 启用时必填，至少 16 个字符；通过环境变量或密钥管理服务注入，不得写入日志或提交到仓库。 |

`client.hotKeys().snapshot()` 返回窗口 TopN、累计 commands/sampled/dropped、有效采样率与估算次数。估算是 `sampledCount / sampleRate`，不是精确 Redis QPS；采样或满桶丢弃意味着不能据此做计费或精确对账。应用可按 HMAC 建立受限映射，框架不保存反映射。

### 2.12 健康检查（`health-check.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `health-check.probe-timeout` | Duration | `500ms` | 单次探活超时；必须为正。 |
| `health-check.cache-ttl` | Duration | `2s` | 探活结果缓存 TTL；必须为正。TTL 内复用结果，避免高频健康端点打爆 Redis。 |

### 2.13 停机（`shutdown.*`）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `shutdown.drain-timeout` | Duration | `30s` | 优雅停机时等待已准入工作完成的最长时间；`0` 表示不等待，负值非法。超时未完成的工作被强制完成并释放资源。 |

### 2.14 幂等注解（`easy.redis.idempotency.*`，M3）

| 属性 | 类型 | 默认值 | 取值 / 约束 |
|---|---|---|---|
| `easy.redis.idempotency.enabled` | Boolean | `true` | 是否装配 `@Idempotent` 切面；需要 `easy-redis-idempotency`、Spring AOP 与 Spring TX。 |
| `easy.redis.idempotency.instance` | String | 空 | 注解未指定 `instance` 时使用的实例；空表示主实例。 |
| `easy.redis.idempotency.aspect-order` | Integer | `-200` | 幂等切面顺序，位于限流/锁之后、缓存与默认事务之前。 |

```java
@Idempotent(key = "'order:' + #id", operation = "submitOrder",
        tenant = "#tenant", subject = "#subject",
        processingTimeout = "30s", recordRetention = "24h",
        cacheResult = true, resultTtl = "5m", maxResultBytes = 1048576,
        serializer = "order-json")
public Order submit(String id, String tenant, String subject, OrderRequest request) {
    return doSubmit(id, request);
}
```

- `key`、`tenant`、`subject` 是显式 SpEL；支持 `method`、`target`、`args`、`pN`/`aN` 和参数名。常量字符串必须写成 SpEL 字符串字面量，例如 `"'fixed-key'"`。
- 密钥由业务提供 `IdempotencySecretProvider` Bean；不提供或使用到幂等切面时启动失败。框架不内置、不配置、不打印 HMAC 密钥，也不隐式读取认证上下文。
- `IdempotencyPayloadCanonicalizer` 默认产生空 payload；多字段或结构化参数必须提供规范化实现。HMAC 覆盖 operation、key、tenant、subject 和 canonical payload。
- `cacheResult=false` 默认不写结果。成功后重复调用抛 `AlreadyCompletedException`；处理中抛 `IdempotencyProcessingException`；UNKNOWN 抛 `IdempotencyUnknownException`。结果过期或 serializer 不匹配只按无结果失败，绝不重新执行业务。
- `maxResultBytes` 默认 1 MiB，只限制可选结果载荷；序列化后超限会在提交后暴露 UNKNOWN，不会静默改成“无结果成功”。记录总容量由 recordRetention、Redis 内存与 noeviction 运维约束，不维护第二个本地结果缓存。
- `failurePolicy=RETAIN` 默认在回滚后保留 PROCESSING 至 EXPIRED_UNKNOWN；`RELEASE` 仅用于业务确认无副作用的场景。提交后序列化/Redis 完成失败始终暴露 UNKNOWN 对账。

## 3. Readiness 接线（`management.*`，Spring Boot 原生属性）

easy-redis **不会**把自己注册进任何 health group；是否参与 readiness 由部署方决定：

```yaml
management:
  endpoint:
    health:
      group:
        readiness:
          include: readinessState,easyRedis
```

- `easyRedis` 健康指示器仅在关键实例（`critical=true`）探活为 `DOWN` 或 `UNKNOWN` 时报 `DOWN`（readiness → 503）；`DEGRADED` 或非关键实例失败保持 200。
- easy-redis 永不加入 liveness 组。
- 探活失败语义与状态机见 [组件概览：生命周期](../introduction/overview.md)，告警处置见 [observability/runbook.md](../observability/runbook.md)。

## 4. 多实例示例

```yaml
easy:
  redis:
    instances:
      session:
        mode: standalone
        nodes: 127.0.0.1:6380
        critical: true
      analytics:
        mode: cluster
        database: 0
        nodes: 10.0.0.1:7001,10.0.0.2:7001
        critical: false              # 辅助实例故障不拖垮 readiness
        cluster:
          max-redirects: 3
    primary-instance: session        # sessionRedisClient + easyRedisClient 别名
```

实例名规则：`[a-z][a-z0-9-]*`；保留名 `default`、`manager` 被拒绝。命名实例不继承顶层值——`session` 不会拿到顶层的 `nodes`。本例没有顶层连接属性，因此没有 default，`session` 可以安全占用 `easyRedisClient` 别名。

若同时配置顶层 `nodes` 与 `primary-instance: session`，default 已占用 `easyRedisClient`，Boot 2/3/4 会抛出别名冲突并终止启动，不能依赖 bean overriding。需要 default Primary 时删除 `primary-instance`，其他实例通过 `@Qualifier("sessionRedisClient")` 注入；需要命名 Primary 时删除顶层连接属性。

## 5. 配置热更新

刷新会重新绑定并校验完整 `easy.redis` 配置；它不接受局部补丁。只有以下字段允许在运行中变化：

| 范围 | 可更新字段 |
| --- | --- |
| 每个既有实例 | `command-timeout`；`pool.max-active`、`pool.max-idle`、`pool.min-idle`、`pool.max-wait`；`slow-log.enabled`、`slow-log.threshold`、`slow-log.sample-rate`、`slow-log.min-interval-per-command` |
| 全局共享资源 | `client-resources.io-threads`、`client-resources.computation-threads`、`client-resources.shutdown-quiet-period`、`client-resources.shutdown-timeout` |

其他字段采用 default-deny，必须重启。不能新增或删除实例，也不能更改 `primary-instance`。URI、密码、拓扑、序列化器等不可热更新字段发生变化时，刷新返回 `FAILED`（配置错误码 `ER-CFG-014`）并保留当前快照。

刷新事务按实例串行执行，任一步失败都会逆序回滚；事件观察者异常不会回滚配置。共享资源先构造候选再原子切换，旧引用延迟到 lease 释放后关闭。

Boot2/Boot3/Boot4 在 `easy.redis.refresh.enabled=true` 时提供 `EasyRedisRefreshTrigger`；存在 Spring Cloud Context 时，`EnvironmentChangeEvent` 自动触发同样的完整重绑定流程。未启用时不能依赖热更新生效。

启用 `easy.redis.refresh.generation-enabled=true` 后，FactoryBean 暴露稳定的 `EasyRedisClient` 路由外观；重建先创建并关闭校验候选物理 client，readiness 默认要求 UP，成功才发布新 generation。候选失败保留当前代；其他 participant 失败会用 previous 配置创建新代完成回滚。旧代在引用归零或 `generation-max-retention` 到期后有界退出。默认 `false`，未启用时不能依赖 generation 路由。

## 6. 序列化器选择

序列化器**不是配置属性**，由类路径决定：`EasyRedisClientFactoryBean` 通过 `InstanceSpiResolver` 解析 `EasyRedisSerializer` bean，不存在时启动 fail fast 并提示添加序列化模块：

- `easy-redis-serializer-jackson`（Jackson）
- `easy-redis-serializer-fastjson2`（fastjson2）
- `easy-redis-serializer-kryo`（Kryo）

三选一（或声明自定义 `EasyRedisSerializer` bean）。key 永远按 UTF-8 字符串编码，不随序列化器变化；前缀由 `key-prefix`/`channel-prefix` 统一编码（`KeyCodec`）。

Boot2/Boot3/Boot4 也按命名实例通过 `InstanceSpiResolver` 解析 `KeyPrefixStrategy`：实例限定 bean 优先，其次是全局用户 bean，未声明时使用固定 `key-prefix`。动态策略在命令调用线程同步执行，异步任务必须显式捕获并恢复租户上下文；配置变更仍按重启发布。完整 alpha/beta、动态前缀与独立命名实例示例见 `examples/multi-tenant/README.md`。前缀只防止误写，不是授权边界，也不会自动隔离 Pub/Sub channel。

### 6.1 配置兼容与废弃策略（1.0）

Boot2/Boot3/Boot4 以 annotation processor 合并后的 `META-INF/spring-configuration-metadata.json` 为机器可读基线；`ConfigurationMetadataCompatibilityTests` 将 groups/properties/hints 规范化后，与各自 `src/test/resources/compatibility/configuration-metadata-v1.json` 比较。属性名、类型、默认值、来源和 deprecation 元数据变化必须产生可审查的 fixture diff，description 和排版不作为二进制兼容变化。当前基线没有 deprecated 配置项。

1.x 只允许向后兼容扩展：新增可选属性必须提供保持既有行为的默认值；既有属性不得改名、删除、缩窄取值或悄悄改变类型、默认值与语义。确需演进时，先在代码和 additional metadata 中同步标记 `deprecated-since`、废弃原因和 `replacement`，更新本参考与 fixture；删除只进入新 major，并配套迁移说明。配置 fixture 不能自动更新，禁止用改快照代替兼容评审。在线 expand-contract 与混合版本配置演练属于 ER-512，不因静态元数据一致就宣称已经通过。

## 7. 多级缓存（M3）

`MultiLevelCache` 是显式 Java API，不依赖 Spring `@Cacheable`。创建时必须提供 loader、实例 serializer 和稳定的 key encoder：

```java
MultiLevelCache<String, String> cache = MultiLevelCaches
    .builder(client, "orders", key -> CacheLoadResult.of(loadOrder(key)))
    .serializer(serializer)
    .keyEncoder(CacheKeyEncoder.stringKeys())
    .valueType(String.class)
    .settings(CacheSettings.builder()
        .remoteTtl(Duration.ofSeconds(60))
        .ttlJitter(Duration.ofSeconds(5))
        .nullTtl(Duration.ofSeconds(5))
        .localTtl(Duration.ofSeconds(5))
        .localRefreshAfter(Duration.ofSeconds(1))
        .staleWindow(Duration.ofSeconds(30))
        .maxLocalEntries(10000)
        .loaderThreads(2)
        .build())
    .build();
```

默认值与上例相同；`ttlJitter` 只增加远端 TTL，避免同刻过期。`localRefreshAfter` 不得大于 `localTtl`。`CacheLoadResult.nullValue()` 表示权威 null，`notFound()` 不写负缓存；`put(key, null)` 和 `invalidate` 都写版本化 NULL/tombstone，不是删除版本键。

`CacheGetOptions` 默认不返回 stale。只有 `allowStale=true` 才允许读取 fresh TTL 外的本地值；Redis 出错时还需 `staleIfError=true`，此时会先尝试远端并在失败结果的 `getError()` 暴露原因。可用 `maxStale` 和 `minimumVersion` 收紧单次读取。`getVersion` 返回本地和远端的已知最大版本。缓存失效通过 Pub/Sub 按版本传播，overflow 清空本地；version key 必须配置 `noeviction`。

### 7.1 @EasyCacheable 与业务版本

Boot2/Boot3/Boot4 在 cache 模块和 Spring AOP 存在时装配 `@EasyCacheable`，默认 `easy.redis.cache.enabled=true`；`easy.redis.cache.instance` 设置默认实例，`easy.redis.cache.aspect-order` 默认 `-500`，位于限流、锁和幂等之外。

```java
@EasyCacheable(value = "'orders'", key = "#id", version = "#version")
public Order find(long id, long version) { ... }

@EasyCacheable(value = "'orders'", key = "#id", versionExtractor = "orderVersion")
public Order find(long id) { ... }
```

`version` 在方法参数上下文中求值，`versionExtractor` 是 `VersionExtractor` bean 名，作用于业务返回值；二者互斥。版本必须非负，0 表示普通最终一致模式。正版本写入时，Redis Lua 拒绝较旧的数据版本；tombstone 保留版本下限。`CacheLoadResult.of(value, dataVersion)` 也可用于程序化 loader。

## 8. 连接 generation 路由（M3）

`GenerationRoutingClient` 为直接注入的 client 提供稳定门面；Boot2/Boot3/Boot4 的自动轮换由 `easy.redis.refresh.generation-enabled` 显式开启。调用方先完整构造并验证新 client，再发布：

```java
GenerationRoutingClient client = new GenerationRoutingClient(initial, Duration.ofSeconds(30));
long generation = client.publish(rebuilt); // 默认要求新 client healthChecker() == UP
```

普通命令每次取得当前 generation；异步命令持有 lease 到 `CompletionStage` 完成，`openScope`、Pub/Sub、SCAN 等 `AutoCloseable` 资源持有到 close。旧 client 在引用归零或 `maxRetention` 到期时关闭，超时后不保证旧游标、锁或凭据继续有效。`publish` 接管新 client 生命周期：验证失败会关闭它并保留旧代，成功后调用方不应再单独关闭当前代。

需要组件级 `noeviction` 等校验时，通过 `GenerationRoutingClient` 的 `GenerationReadiness` 构造参数与 `requireUp()` 组合执行。Pub/Sub 重建期间仍可能丢消息；不能把旧代 SCAN 游标直接用于新代，超长业务应在预算内完成或显式重建。

## 9. 监控装配（M4）

`easy-redis-monitor` 是显式引入的独立模块，Boot2/Boot3/Boot4 Starter 不传递它。`easy.redis.monitor.enabled` 默认 `false`；只有存在监控模块、Servlet Web 应用和该开关时才装配监控配置。

开启时必须显式设置 `easy.redis.monitor.required-role`（例如 `EASY_REDIS_MONITOR_READ`），并同时提供 Spring MVC、Spring Security 与可构造的 `HttpSecurity`。角色为空或缺少必需类时启动失败，不允许无鉴权降级。启用后 `/easy-redis/monitor`、`/easy-redis/monitor/static/**` 和 `/easy-redis/monitor/api/**` 统一经过专用高优先级安全链；HTTP Basic 用户必须具备该角色，未认证返回401，角色不足返回403。只允许内网/管理网络暴露，禁止直接暴露公网。

### 9.1 服务端只读采集器（ER-401）

`ServerMonitor` 使用独立的 Lettuce `ClientResources`、client 和连接，不复用业务连接池。每次轮询只执行 `PING`、`INFO` 及白名单内的 `CLUSTER INFO/NODES` 或 `SENTINEL MASTER(S)/REPLICAS/SENTINELS`；原始 INFO、连接 URI、凭据和 key 不进入 DTO。

```java
Credentials monitor = Credentials.of("easy-monitor",
    System.getenv("EASY_REDIS_MONITOR_PASSWORD").toCharArray());
MonitorCollectionSettings collection = MonitorCollectionSettings.builder()
    .interval(Duration.ofSeconds(10)).timeout(Duration.ofSeconds(2))
    .maxConcurrent(2).critical(false).build();

// Standalone / master-replica / Cluster：仅列数据节点。
EasyRedisInstanceConfig config = EasyRedisInstanceConfig
    .builder("orders", RedisMode.STANDALONE)
    .nodes(Collections.singletonList(RedisNodeAddress.of("redis.internal", 6379)))
    .credentials(monitor).build();
ServerMonitorGroup group = ServerMonitorGroup.create(collection);
group.register("orders", config);
group.start();

// Sentinel：业务实例 data nodes 为空，Sentinel 凭据必须单独配置。
EasyRedisInstanceConfig sentinelConfig = EasyRedisInstanceConfig
    .builder("orders", RedisMode.SENTINEL).credentials(monitor)
    .sentinel(SentinelSettings.of("mymaster",
        Collections.singletonList(RedisNodeAddress.of("sentinel.internal", 26379)), monitor))
    .build();
ServerMonitor sentinel = ServerMonitor.create("orders", sentinelConfig, collection);
```

数据节点最小 ACL 为 `resetkeys resetchannels -@all +ping +info +cluster|info +cluster|nodes`；Sentinel 使用 `resetkeys resetchannels -@all +ping +info +sentinel|masters +sentinel|master +sentinel|replicas +sentinel|sentinels`，不要把 Sentinel 子命令授给不支持该命令类别的数据节点。`critical=true` 时首次采集失败会关闭资源并使监控启动失败；默认 `false` 时后台重试并保留 last-good/STALE。同一 `ServerMonitorGroup` 的实例独立调度但共享 `maxConcurrent` 全局预算；单实例 `ServerMonitor` 是独立预算的便捷入口。关闭 group 或单实例 monitor 后释放对应 worker、连接和 ClientResources。Web/API 装配由 ER-403 提供。

### 9.2 本地客户端指标与趋势（ER-402）

```java
ClientMetricsSettings settings = ClientMetricsSettings.builder()
    .collection(MonitorCollectionSettings.builder().interval(Duration.ofSeconds(5)).build())
    .retention(Duration.ofMinutes(30)).maxSeries(512).maxPoints(200000).build();
ClientMetricsMonitor monitor = ClientMetricsMonitor.create(settings);
monitor.register(new MicrometerClientMetricsSource(meterRegistry, "orders", client.hotKeys()));
monitor.start();
```

只读取当前 `MeterRegistry` 中 instance 精确匹配的 `easyredis.*` Counter/Gauge/Timer，标签仅保留 instance/command/outcome/resource；慢命令来自既有 slow counter 与 command timer，热 key 仅使用带密钥 HMAC 快照。趋势固定为 `PROCESS_INSTANCE` 单进程语义，默认保留30分钟；全局 series/总点数分别受 `maxSeries`/`maxPoints` 限制，溢出计入 droppedSamples。Counter/Timer 输出相邻样本 delta，计数回退标记 reset。当前没有独立 BigKey Counter，因此快照不会伪造 BigKey 指标；长周期/跨进程聚合仍使用 Prometheus。关闭 `ClientMetricsMonitor` 会停止调度并释放线程。

### 9.3 只读 API 与 SPA（ER-403）

启用后打开 `/easy-redis/monitor`，页面与接口使用同一个安全角色；应用须自行提供具有该角色的用户。示例：

```yaml
easy:
  redis:
    monitor:
      enabled: true
      required-role: EASY_REDIS_MONITOR_READ
      application-name: orders
      pod-name: ${HOSTNAME:local}
      collection-interval: 5s
      collection-timeout: 2s
      max-concurrent: 2
      retention: 30m
      max-series: 512
      max-points: 200000
```

只读接口为 `GET /easy-redis/monitor/api/overview`、`servers/{instance}`、`servers/{instance}/nodes`、`servers/{instance}/cluster`、`servers/{instance}/sentinel`、`clients/{instance}` 和 `clients/{instance}/trends`。未知实例或没有对应采集数据返回404；没有 POST/PUT/DELETE 或任意命令执行接口。SPA 每5秒轮询，不加载 CDN 或第三方脚本，响应 CSP 为 `default-src 'self'`。所有动态内容只作为文本展示，页面明确标识 `PROCESS_INSTANCE`、application、pod 和 scrapeTime；它不是跨副本全局聚合。

### 9.4 v0.4 验收与浏览器冒烟

Boot 2/3/4 的 MVC、安全、静态资源和默认关闭回归通过 reactor quality 执行；真实浏览器使用实际随机端口 Tomcat、Spring Security、DefaultClientMetricsMonitor 和 SPA，不以 MockMvc 冒充浏览器：

```bash
./mvnw -Pquality -pl easy-redis-monitor,easy-redis-autoconfigure-boot2,easy-redis-autoconfigure-boot3 -am verify -DskipITs
./mvnw -pl easy-redis-autoconfigure-boot3 -am -Dtest=EasyRedisMonitorBrowserSmokeTests -Dsurefire.failIfNoSpecifiedTests=false -Deasyredis.monitor.browser=true test
./mvnw -pl easy-redis-monitor -Dtest=MonitorOverheadBenchmark -Deasyredis.monitor.benchmark=true test
```

浏览器命令要求 Node.js 22+ 和 Chrome/Chromium，可用 `CHROME_BIN` 指定浏览器；未设置 opt-in 属性时测试跳过，但发布验收设置后，Node/浏览器缺失或页面异常必须失败。截图写入 `easy-redis-autoconfigure-boot3/target/monitor-browser-smoke.png`。测试关闭业务 EasyRedis client，只验证监控页面的真实鉴权、API 和渲染；真实 Standalone/Cluster/Sentinel 采集由 ER-401 Docker IT 覆盖。

采集基准只测单线程 INFO 解析和从200个Micrometer meter读取本地快照的CPU/分配，不是Redis端到端SLA；禁用监控不会创建采集器或定时任务，开销为零。实际数值和环境记录在 `docs/release/guide.md`，不能以单次微基准推导生产容量。
