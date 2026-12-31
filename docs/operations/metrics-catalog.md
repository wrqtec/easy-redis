---
title: 指标目录
description: Micrometer 指标名称、标签白名单、Prometheus 导出格式与变更规则
---

# 指标目录

**目录版本：v5**（与 `EasyRedisMeters.CATALOG_VERSION` 保持同步，见

> **默认装配（ER-544）**：当类路径存在 `micrometer-core`、应用存在唯一 `MeterRegistry` Bean 且实例 `metrics.enabled=true`（默认）时，Boot 2/3/4 自动配置为每个实例默认绑定 `MicrometerEasyRedisMetrics`（`instance` 标签取实例名）；用户自定义 `EasyRedisMetrics` Bean 仍优先覆盖，多 `MeterRegistry` 未指定主 Bean 时不自动绑定。
`easy-redis-core/src/main/java/io/github/easyredis/core/metrics/EasyRedisMeters.java`）

> v5 变更：新增热 key 采样 commands/sampled/dropped 三个 FunctionCounter 与 tracked/topn 两个
> Gauge；全部只有 `instance` 标签，key 及其 HMAC 永不进入标签。既有指标名称、标签与语义不变。

> v4 变更：新增 generation 退役、retiring/lease 水位、资源到期和 Pub/Sub 重订阅六个指标；
> 新增有界 `resource` 标签键，并扩展 `outcome` 的固定取值域。既有指标名称、标签与语义不变。

> v3 变更：新增限流 `easyredis.ratelimit.rejected`、`easyredis.ratelimit.failures`、
> `easyredis.ratelimit.failopen`、`easyredis.ratelimit.clock.rollback` 四个 Counter（均仅
> `instance` 标签）；既有指标名称、标签与语义不变。

> v2 变更：新增资源水位指标 `easyredis.pool.active`、`easyredis.pool.idle`、
> `easyredis.pubsub.subscriptions`（均 Gauge、仅 `instance` 标签）；v1 指标的名称、标签与
> 语义不变。

本文档是 easy-redis 对外发布的全部指标的权威目录。指标名与标签键属于公开、稳定的契约：
在补丁或次要版本中绝不重命名、绝不删除，只允许新增；语义变化必须 bump 目录版本（见
[变更规则](#变更规则)）。

## 标签白名单

所有指标的标签只允许取自以下固定白名单，**禁止新增任何无界标签**。

| 标签键 | 常量 | 取值域 | 基数纪律 |
| --- | --- | --- | --- |
| `instance` | `EasyRedisMeters.TAG_INSTANCE` | 配置的逻辑实例名 | 由部署方控制，一个进程内只有少数几个实例 |
| `command` | `EasyRedisMeters.TAG_COMMAND` | 短常量操作标签，如 `string.get`、`key.delete`、`script:evalsha`、`script:eval` | 取自代码中的固定常量集合，不随用户输入增长 |
| `outcome` | `EasyRedisMeters.TAG_OUTCOME` | 命令为 `success` / `failure` / `unknown`；generation 退役为 `drained` / `expired` / `closed`；Pub/Sub 重建为 `success` / `failure` | 每个来源只使用代码中的固定枚举值 |
| `resource` | `EasyRedisMeters.TAG_RESOURCE` | `scan` / `pubsub` / `scope` / `other` | 固定四值，不使用实现类名、key 或通道名 |

**纪律（必须遵守）**：

- `command` 标签只能来自执行器调用处写死的短常量。用户可控的输入（脚本名、Lua 源码、
  通道名等）一律不得拼入操作标签——它们会制造无界基数并击穿时序存储。脚本类操作统一使用
  `script:evalsha` 与 `script:eval` 两个常量。
- **Key、key 模式、异常消息、发布订阅通道名永远不得成为指标标签**。这些信息只允许进入慢
  日志事件，并且只能以静态模式或哈希指纹（`KeyMasker`）的形式出现。
- 新增指标前先确认标签组合基数有界：标签数 × 每标签取值数必须在数百量级以内。

## 指标一览

来源类指产生该指标的实现，位于 `easy-redis-core`：

- `io.github.easyredis.core.metrics.EasyRedisMeters` —— 名称与标签键常量
- `io.github.easyredis.core.metrics.MicrometerEasyRedisMetrics` —— Micrometer 绑定
- `io.github.easyredis.core.ops.LettuceCommandExecutor` —— 命令耗时与结果的记录点
- `io.github.easyredis.core.observability.SlowCommandLogger` —— 慢命令判定
- `io.github.easyredis.core.backpressure.BackpressureGuard` —— 背压指标的取值来源
- `io.github.easyredis.core.transport.BlockingCommandPool` —— 阻塞连接池水位的取值来源
- `io.github.easyredis.core.ops.LettucePubSubOps` —— 发布订阅活跃订阅数的取值来源
- `io.github.easyredis.core.generation.GenerationManager` 与 `GenerationRoutingClient` —— generation 退役、lease、资源到期和 Pub/Sub 重建指标的记录点
- `io.github.easyredis.core.hotkey.HotKeyDetector` —— 热 key 采样计数、容量水位和 TopN 的取值来源
- `io.github.easyredis.ratelimit.DefaultEasyRedisRateLimiter` 与 Boot 的 `RateLimiterInterceptor` —— 限流拒绝、运行失败、fail-open 和时钟回拨 Counter 的记录点（来源模块 `easy-redis-ratelimit`）

| 名称 | 类型 | 标签 | 单位 | 语义 |
| --- | --- | --- | --- | --- |
| `easyredis.command.duration` | Timer | `instance`, `command`, `outcome` | 秒（Micrometer 基础单位） | 单条命令的客户端侧耗时，含准入（admission）与排队等待。`MetricsSettings.percentileHistogram`（默认 `true`）开启时发布百分位直方图，P99 等分位数必须由服务端从真实桶计算，不做客户端侧聚合。`outcome=unknown` 表示派发后失败、结果未知且未重放。 |
| `easyredis.command.slow` | Counter | `instance`, `command` | 次 | 客户端侧耗时超过慢日志阈值（`SlowLogSettings.threshold`）并被采样的命令次数。与慢日志事件一一对应，用于慢命令告警。 |
| `easyredis.command.result.unknown` | Counter | `instance`, `command` | 次 | 派发后失败、结果未知且**未重放**的命令次数。这是一类一等运维信号：结果未知意味着需要人工对账，应配置独立告警规则。 |
| `easyredis.backpressure.inflight` | Gauge | `instance` | 个（许可数） | 当前持有的在途命令许可数（`maxInFlight - availablePermits`）。持续贴近上限说明实例已进入背压。 |
| `easyredis.backpressure.waiting` | Gauge | `instance` | 个（调用方数） | 正在等待在途许可的调用方数量。非零表示队列已饱和前的排队状态。 |
| `easyredis.backpressure.queued.bytes` | Gauge | `instance` | 字节 | 当前已预留的排队字节数（按命令估算字节计入）。用于观察内存侧的背压水位。 |
| `easyredis.pool.active`（v2 新增） | Gauge | `instance` | 个（连接数） | 阻塞命令专用连接池（`BlockingCommandPool`）当前被调用方借出的连接数（`maxConnections - availablePermits`）。持续贴近池上限说明阻塞命令正在耗尽独立小池。 |
| `easyredis.pool.idle`（v2 新增） | Gauge | `instance` | 个（连接数） | 阻塞命令专用连接池中已建立且空闲的连接数。`active + idle` 即池当前持有的物理连接总数。 |
| `easyredis.pubsub.subscriptions`（v2 新增） | Gauge | `instance` | 个（订阅数） | 当前活跃的发布订阅订阅数（通道与模式订阅合计，`LettucePubSubOps` 的活跃订阅表大小）。 |
| `easyredis.ratelimit.rejected`（v3 新增） | Counter | `instance` | 次 | 服务端明确返回不允许的限流请求数；不含 Redis/脚本运行失败。 |
| `easyredis.ratelimit.failures`（v3 新增） | Counter | `instance` | 次 | 限流 Redis/脚本/准入失败数，在应用 FAIL_OPEN/FAIL_CLOSED 之前记录；两种策略共享同一失败信号。 |
| `easyredis.ratelimit.failopen`（v3 新增） | Counter | `instance` | 次 | 运行故障后经显式 FAIL_OPEN 放行、但没有有效限流决策的业务调用数。该指标非零即表示存在未限流窗口。 |
| `easyredis.ratelimit.clock.rollback`（v3 新增） | Counter | `instance` | 次 | 限流脚本发现 Redis TIME 早于既有状态的次数；负 elapsed 按 0 处理。异步主从切换是否丢状态无法可靠识别，不单列伪精确计数。 |
| `easyredis.generation.retirements`（v4 新增） | Counter | `instance`, `outcome` | 次 | 旧 client generation 完成退出处理的次数。`drained` 表示引用归零，`expired` 表示达到 maxRetention，`closed` 表示 manager 关闭。 |
| `easyredis.generation.retiring`（v4 新增） | Gauge | `instance` | 个 | 当前已切出但尚未完成 drain/close 的 generation 数；持续非零说明仍有资源或退出调用未结束。 |
| `easyredis.generation.leases`（v4 新增） | Gauge | `instance` | 个 | 当前活跃 generation lease 数，包含普通命令、异步完成前和资源持有期引用。 |
| `easyredis.generation.resource.expired`（v4 新增） | Counter | `instance`, `resource` | 次 | maxRetention 到期时处理的资源数；SCAN 随后必须重扫，锁 admission 失效，Pub/Sub/scope 尝试重建。 |
| `easyredis.pubsub.resubscribe`（v4 新增） | Counter | `instance`, `outcome` | 次 | generation 退出触发 Pub/Sub 重建的结果；`failure` 非零表示监听可能持续中断，必须告警并人工重建订阅。 |
| `easyredis.pubsub.resubscribe.gap`（v4 新增） | Timer | `instance`, `outcome` | 秒（Micrometer 基础单位） | 单次重建尝试耗时。`success` 样本近似本次已确认的中断窗口；`failure` 样本不是完整丢失窗口，窗口可能仍在扩大。不记录通道名，也不能据此推断具体丢消息条数。 |
| `easyredis.hotkey.commands`（v5 新增） | FunctionCounter | `instance` | 次 | 启用后经过 key 编码入口的 key 访问尝试累计数；多 key 命令逐 key 计数，包含之后可能被本地策略拒绝的尝试，不等同成功 Redis 命令数。 |
| `easyredis.hotkey.sampled`（v5 新增） | FunctionCounter | `instance` | 次 | 被抽样并完成 HMAC 计算的 key 访问尝试累计数。与 commands 的比值是实际采样率。 |
| `easyredis.hotkey.dropped`（v5 新增） | FunctionCounter | `instance` | 次 | 时间桶达到 `max-tracked-keys-per-bucket` 后，因新 HMAC 身份无法保留而丢弃的样本数；已跟踪身份不丢弃。 |
| `easyredis.hotkey.tracked`（v5 新增） | Gauge | `instance` | 个 | 当前滑动窗口十个桶内保留的不同 HMAC 数，上限为桶容量十倍。 |
| `easyredis.hotkey.topn`（v5 新增） | Gauge | `instance` | 个 | 当前快照达到 `min-sample-count` 后实际返回的 TopN 条目数，不是 key 基数标签。 |

热 key 的 HMAC、估算次数和窗口时间只通过 `HotKeyView.snapshot()` 暴露，以上指标均没有 key/HMAC 标签。

## Prometheus 导出形态

经 Micrometer Prometheus registry 导出时，名称按惯例把 `.` 变为 `_`：

- Timer `easyredis.command.duration` 导出为
  `easyredis_command_duration_seconds_bucket{instance,command,outcome,le="…"}`、
  `easyredis_command_duration_seconds_count`、
  `easyredis_command_duration_seconds_sum`。
  分位数用 `histogram_quantile(0.99, rate(..._bucket[5m]))` 之类的查询从 `_bucket` 计算。
- Counter 导出为带 `_total` 后缀的计数器：
  `easyredis_command_slow_total`、`easyredis_command_result_unknown_total`。
- Gauge 不加后缀：`easyredis_backpressure_inflight`、
  `easyredis_backpressure_waiting`、`easyredis_backpressure_queued_bytes`、
  `easyredis_pool_active`、`easyredis_pool_idle`、`easyredis_pubsub_subscriptions`。
- v3 限流 Counter 导出为 `easyredis_ratelimit_rejected_total`、
  `easyredis_ratelimit_failures_total`、`easyredis_ratelimit_failopen_total`、
  `easyredis_ratelimit_clock_rollback_total`。
- v4 generation Counter 导出为 `easyredis_generation_retirements_total`、
  `easyredis_generation_resource_expired_total`、`easyredis_pubsub_resubscribe_total`；Gauge 为
  `easyredis_generation_retiring`、`easyredis_generation_leases`；重建耗时 Timer 导出为
  `easyredis_pubsub_resubscribe_gap_seconds_count/sum`（及启用直方图时的 `_bucket`）。
- v5 热 key Counter 导出为 `easyredis_hotkey_commands_total`、`easyredis_hotkey_sampled_total`、
  `easyredis_hotkey_dropped_total`；Gauge 为 `easyredis_hotkey_tracked`、`easyredis_hotkey_topn`。

## 变更规则

目录版本号存于 `EasyRedisMeters.CATALOG_VERSION`，与本文件标题中的版本一一对应。

- **新增指标**（不改动既有指标的名称、标签或语义）：bump 目录版本（如 v1 → v2），在本
  文件追加条目，并同 PR 更新 `CATALOG_VERSION`。
- **改变既有指标语义**（含义、单位、标签取值域）：视为破坏性变更，必须 bump 目录版本并在
  本文件记录变更说明；需要主版本或明确的迁移说明支撑。
- **重命名或删除指标**：不允许在补丁/次要版本进行；只能随主版本并 bump 目录版本。
- **仅扩展 `command` 常量的取值集合**（为新操作新增短常量标签）：不改变指标结构，不
  bump 目录版本，但新常量必须满足白名单纪律（短、固定、无界输入不得混入）。
- **新增标签键**：视为改变指标结构，必须 bump 目录版本，且新标签必须有界并通过评审。
