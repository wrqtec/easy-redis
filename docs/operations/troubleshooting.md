---
title: 故障排查
description: 连接、健康、锁、限流、幂等、缓存、序列化、Cluster 与超时故障排查
---

# 故障排查

本文面向已经接入 easy-redis 的应用。先保存异常码、完整 cause chain、实例名、命令名、发生时间和业务流水号，再对照下文定位。日志只记录 key 的安全摘要，不记录密码、完整业务 key 或序列化正文。

错误码以 [v1 错误码基线](../../easy-redis-build-tests/src/test/resources/compatibility/error-codes-v1.txt) 为准；配置层级和默认值见[配置参考](../configuration/index.md)，指标解释见[可观测性 runbook](../observability/runbook.md)。

## 1. 先判断“失败”还是“结果未知”

1. 从最外层异常一直查看到根因，记录 `ER-*` 错误码；缓存、序列化等场景的关键原因可能在 cause chain 内层。
2. 将应用日志与 `easyredis.command.duration`、`easyredis.command.result.unknown`、Redis `INFO`、Redis 慢日志及主从切换时间对齐。
3. 对每次调用保留业务请求号、实例名和命令名。连接恢复或指标恢复，都不能反向证明某次业务写入没有执行。
4. `ER-CMD-002 RESULT_UNKNOWN`、锁续期/释放结果未知、幂等提交 `ER-IDEM-006 COMMIT_UNKNOWN` 都表示**结果无法由当前响应确定**。先查询权威业务记录并对账，不能盲目重放整个操作，也不能把 UNKNOWN 当作成功。

普通拒绝、超时和 UNKNOWN 不是同一种结果。只有能够证明业务副作用未发生，或业务自身具有可验证的去重/幂等约束时，才按该业务规则重试。

## 2. 可复制的诊断配置

下面是 Spring Boot 的本地 standalone 定位样例，只使用现有配置键。使用时替换 `nodes`；容量数字只是样例，不是生产推荐值，应按压测结果调整。不要为了排障关闭背压、脚本审核或其他安全门禁。

```yaml
easy:
  redis:
    mode: standalone
    nodes: 127.0.0.1:6379
    connect-timeout: 500ms
    command-timeout: 2s
    pool:
      max-active: 16
      max-idle: 8
      min-idle: 0
      max-wait: 100ms
    capacity:
      max-in-flight: 200
      max-waiting-callers: 64
      max-queued-bytes: 8388608
      max-blocking-connections: 4
    shutdown:
      drain-timeout: 30s
    health-check:
      probe-timeout: 500ms
      cache-ttl: 2s
    slow-log:
      enabled: true
      threshold: 100ms
      sample-rate: 1.0
      queue-capacity: 1024
      min-interval-per-command: 1s
    metrics:
      enabled: true
      percentile-histogram: true

management:
  endpoints:
    web:
      exposure:
        include: health,info,metrics
  endpoint:
    health:
      show-details: always
      probes:
        enabled: true
      group:
        readiness:
          include: readinessState,easyRedis
```

`show-details: always` 的 easyRedis 健康详情只包含 safe summary，不应包含密码。诊断重点实例保持默认 `critical: true`；`health-check.cache-ttl` 只缓存探活结果，不会修复网络或 Redis 故障。命名实例使用 `easy.redis.instances.<name>.*` 完整配置，不继承顶层实例属性。

常用 Actuator 查询：

```text
/actuator/health/easyRedis
/actuator/health/readiness
/actuator/metrics/easyredis.command.duration
/actuator/metrics/easyredis.command.result.unknown
/actuator/metrics/easyredis.pool.active
/actuator/metrics/easyredis.pool.idle
```

## 3. 连接失败与拓扑未就绪

| 现象 | 错误码 | 定位与处理 |
|---|---|---|
| 连接建立或获取失败 | `ER-CONN-001 CONNECTION_FAILED` | 核对 `mode`、`nodes`、端口、TLS、ACL、数据库和防火墙；再从应用所在网络做连接检查。 |
| 已建立连接后断开 | `ER-CONN-002 CONNECTION_DISCONNECTED` | 对齐断线时间、代理/LB 超时、Redis 重启和主从切换；观察重连是否真实成功。 |
| 启动期配置失败 | `ER-CFG-003`、`ER-CFG-005`、`ER-CFG-006` 等 | 分别检查节点列表、Sentinel `sentinel.master`、非法 timeout；不要绕过启动校验。 |
| Cluster 尚未获得可用拓扑 | `ER-CMD-015 TOPOLOGY_NOT_LOADED` | 检查 seed 节点、Cluster 状态、MOVED/ASK 传播和节点可达性；恢复拓扑后再验证业务。 |

定位步骤：

1. 确认客户端配置的实际模式与 Redis 部署一致。Sentinel 必须配置 `sentinel.master`；Cluster 的 `database` 只能为 `0`，非零会得到 `ER-CFG-004`。
2. ACL 用户需要 Redis 6+，分别核对 `username`、`password`、`tls.enabled`。不要把认证失败误当作网络超时。
3. 区分 `connect-timeout`、`pool.max-wait`、容量准入等待和 `command-timeout`：建连等待、专用连接借出等待、背压排队和命令 deadline 是不同问题。不要添加不存在的 `connect-retry`、`reconnect-backoff` 或 `retry.*` 公共配置键。
4. 查看健康详情中的连接摘要、连接池 active/idle、命令失败延迟以及 Redis 服务端连接数。只看应用进程“已启动”不足以证明 Redis 可用。
5. 客户端 bean 是 lazy 的，不可达 Redis 不一定阻止 Spring 上下文启动；应使用真实读写探针和 readiness，而不是以启动日志代替连通性验证。

## 4. readiness 一直 DOWN 或 UNKNOWN

1. 请求 `/actuator/health/readiness`。若返回 404，先确认 probes 已启用，并且 readiness group 显式包含 `readinessState,easyRedis`；只有 `/actuator/health/easyRedis` 可访问并不代表 group 已配置。
2. 请求 `/actuator/health/easyRedis`，逐实例查看 `UP`、`DEGRADED`、`DOWN`、`UNKNOWN` 和 safe summary。同时检查应用自身 readinessState，区分“Redis 不就绪”和“应用尚未标记就绪”。
3. `critical=false` 的实例失败不会把整体 easyRedis 状态直接降为 DOWN。需要该实例参与强制就绪门控时设 `critical: true`，再处理暴露出的真实连接问题；当前没有 `readiness.require-connected` 配置键。
4. critical 组件为 DOWN 或 UNKNOWN 时 readiness 返回 503；DEGRADED 或非 critical 组件不必然改变 200 响应。不要把 HTTP 200 扩展解释成“每个命令都已验证成功”。
5. 若健康端点正常而业务失败，继续按具体命令的错误码、cause chain、实例名和时间窗口排查；健康检查有缓存且只反映检查时的状态。

## 5. 锁：LOST、未获取与结果未知

### `ER-LOCK-001 LOCK_LOST`

LOST 表示当前 acquisition session 已不再拥有该锁，可能由 lease 到期、watchdog 失败、时钟异常或 Redis 故障切换引起。

1. **立即停止触碰受保护资源**，取消后续写步骤；不要继续执行到“最后再看看是否成功”。
2. 不要反复调用 release 来“修复”LOST。`RELEASED_FALSE` 也不是释放成功；结果未知更不能推断锁仍存在。
3. 保存 acquisition session、fencing token、业务流水和最后已确认的权威写入，按业务流水对账。
4. 检查 lease/看门狗日志、长时间 GC、阻塞 IO、命令超时、Redis 主从切换和时钟事件。增大 lease 不能消除异步故障切换造成的丢锁。
5. 下游资源必须原子校验 fencing token；只在应用日志记录 token 不构成防护。

### 未获取、预算耗尽和时钟异常

- `ER-LOCK-005 LOCK_NOT_ACQUIRED` 是服务器明确显示由其他持有者持锁后的未获取信号，可按业务排队策略稍后竞争，不等于当前线程已持锁。
- `ER-LOCK-002 WAITER_BUDGET_EXHAUSTED`、`ER-LOCK-006 SESSION_BUDGET_EXHAUSTED` 表明 waiter/session 有界预算耗尽。先降低并发、查找泄漏和未关闭 Handle，不要直接改成无界等待。
- `ER-LOCK-008 CLOCK_DRIFT_DETECTED` 和续期/释放 UNKNOWN 必须按安全失败处理；不要忽略时钟回拨或漂移。
- 中断、用法错误和关闭分别检查 `ER-LOCK-004`、`ER-LOCK-003`、`ER-LOCK-007`，不要将这些本地状态误报成 Redis 锁竞争。

详细一致性边界见[限制说明](../introduction/limitations.md)。

## 6. 限流：正常拒绝与 Redis 故障

1. 正常限流拒绝是 `RateLimitDecision.isAllowed() == false`，错误码模型中的 `ER-RATE-001 RATE_LIMITED` 用于拒绝语义；不要把它和 Redis 不可用混为一谈。
2. 对正常拒绝读取 `getRetryAfter()` 和 `getResetAt()`，结合业务 deadline 做有界排队。`resetAt` 基于 Redis 时钟，不是应用本机时间。
3. Redis 错误、脚本错误或 UNKNOWN 会抛异常，`tryAcquire` 不会静默放行。记录根因和规则名，按连接/超时/脚本章节继续定位。
4. `ER-RATE-004 RATE_LIMIT_SCRIPT` 可能涉及脚本执行或服务端时钟回拨；`ER-RATE-005 WINDOW_BUDGET_EXCEEDED` 是窗口预算 fail-closed，不应通过改失败策略绕过。
5. `ER-RATE-002` 是规则/参数用法错误，`ER-RATE-003` 是管理器已关闭，二者都不是“当前流量稍高”。
6. 注解默认 `FAIL_CLOSED`。排障期间不要改成 `FAIL_OPEN`；它会在没有限流决策时执行业务。`easyredis.ratelimit.failopen` 出现增长即表示发生了未限流窗口。
7. 当前拒绝 ops/s 没有所有决策的总分母，不能换算成拒绝百分比。需要比例时在业务入口同时记录允许与拒绝总数。

## 7. 幂等：CLAIMED、REJECTED 与提交未知

`CLAIMED`、`REJECTED` 是声明状态，不是错误码，也不等于本次已经执行回调。

1. 检查 acquire 返回值：`isAcquired()` 为 false 时不会进入业务回调。已完成结果按重放流程读取；仍在处理时不要并发执行同一业务。
2. `IdempotencyExecution.isExecuted()` 区分本次是否真正进入回调；`getBusinessResult()` 只对本次执行者有业务结果。不要把未执行的空结果当成业务成功返回 null。
3. 对 REJECTED 读取具体状态/原因。参数指纹冲突对应 `ER-IDEM-002 FINGERPRINT_CONFLICT`，应核对同一业务请求的参数是否变化，不能靠换 key 掩盖冲突。
4. 只有获得占位者才执行回调，并且在业务事务 `afterCommit` 后才 complete。若业务事务回滚，不得把结果标记为完成。
5. 回调结果无法确认或 complete 失败会得到 `ER-IDEM-006 COMMIT_UNKNOWN`。此时业务可能已经提交，先按订单号、支付流水、数据库唯一记录等权威依据对账，再决定补偿或安全重试。
6. 不要因 UNKNOWN 直接创建新 generation。新 generation 会改变派生状态，只有业务唯一约束能阻止重复副作用时才可按明确流程使用。
7. `ER-IDEM-007 PROCESSING`、`ER-IDEM-008 ALREADY_COMPLETED`、`ER-IDEM-009 RESULT_INVALID` 分别表示处理中、已完成和结果无法恢复；用法、存储关闭、状态脚本与完成冲突则查看 `ER-IDEM-001/003/004/005`。

幂等组件不承诺跨所有故障的绝对 exactly-once，完整边界见[限制说明](../introduction/limitations.md)。

## 8. 缓存 miss、Redis 错误与 L1 降级

### 先读取完整结果

每次读取同时检查 `CacheGetResult` 的 `isFound()`、`isNullValue()`、`getSource()`、`isStale()` 和 `getError()`：

- `LOCAL`：命中本地 L1，可能仍在 fresh 期，也可能是显式允许的 stale。
- `REMOTE`：从 Redis 读取并填充 L1。
- `LOADER`：缓存未命中后从权威 loader 加载并写回。
- `NONE`：loader 明确 miss，表示权威数据也不存在，不应自动当成 Redis 故障。

当前没有独立的 cache hit/miss Micrometer 指标。按 `CacheGetResult` 在业务侧记录 source/stale/null/version，并结合 loader 耗时、命令延迟和失败率定位。

### 远端读取或 loader 失败

1. `ER-CACHE-003 STATE` 可能是远端读取失败的外层异常；继续检查 cause chain 中的 `ER-CONN-*`、`ER-CMD-*` 或 `ER-CACHE-002`。
2. `ER-CACHE-004 LOADER` 指向权威数据源；检查数据库/下游服务，而不是反复清缓存。
3. `ER-CACHE-002 SERIALIZATION` 检查远端 envelope、serializer ID、版本和 Base64 payload，详见下一节。
4. `ER-CACHE-001` 是调用/参数用法问题，`ER-CACHE-005` 是缓存已关闭；不要将它们当作可重试的 miss。

### L1 降级的明确边界

Redis 故障**不会自动变成缓存 miss，也不会默认返回旧值**。只有调用方通过 Java API `CacheGetOptions` 显式设置 `allowStale(true)`、需要错误降级时设置 `staleIfError(true)`，并且值仍在 `maxStale`/`minimumVersion` 约束内，才可能返回 L1 stale。此时结果会带 `isStale()` 和 `getError()`，调用方必须决定是否接受旧数据。

普通 stale 读取、错误时 stale、后台 refresh 是不同路径；`CacheSettings` 的 `localTtl`、`localRefreshAfter`、`staleWindow` 等是 Java builder 设置，不是 `easy.redis.*` 配置键。L1 只能降低部分读取压力，不能保证强一致，也不能让依赖 Redis 的写入继续成功。

多节点失效通知使用 Pub/Sub，消息可能丢失；最终一致依赖版本、TTL 和后续读取，不要宣称所有 L1 同时失效。

## 9. 序列化 envelope 与 unknown serializer

1. 先确认稳定 serializer ID：Jackson 为 `jackson`，Fastjson2 为 `fastjson2`，Kryo 为 `kryo`。starter 默认是 Jackson；序列化器由 `EasyRedisSerializer` bean/SPI 决定，不存在 `easy.redis.serializer` 配置键。
2. 检查 `ER-SER-001 SERIALIZATION_FAILED` 的完整原因。envelope 的格式版本 `v`、serializer `s`、类型 `t`、payload `p` 不匹配、不可读或类型不允许时，不能简单重试。
3. “unknown serializer”通常表示当前 serializer 无法识别 envelope 中的 `s`，或没有 serializer 能处理目标值；后者使用 `ER-SER-002 SERIALIZATION_UNSUPPORTED`。先核对读写双方实例的 serializer bean、依赖和类型配置，而不是换异常名称搜索。
4. 检查 Jackson/Fastjson2 的类型读取白名单和 migration policy、Kryo 的显式类注册及注册顺序。不要为恢复读取而开放任意类型反序列化。
5. 禁止对已有数据热切换 serializer。需要迁移时采用明确的数据迁移或新命名空间，并验证旧数据回滚策略；不要直接删除仍有业务价值的正文。
6. 缓存读取还有自己的 envelope 校验：version、TTL、dataVersion、serializer ID、N/V 类型和 Base64 必须合法。外层可能是 `ER-CACHE-003`，内层为 `ER-CACHE-002`，必须查看 cause chain。

## 10. 脚本未注册与任意 EVAL 被拒绝

### `ER-CMD-013 SCRIPT_NOT_REGISTERED`

1. 记录异常中的实例名和脚本名，确认调用发生在注册它的同一个 `EasyRedisClient` 实例；不同命名实例有不同 registry。
2. 在部署/组件初始化阶段通过 `ScriptManager.register(LuaScript)` 注册审核后的脚本。相同名称和相同 source 的重复注册是幂等的。
3. 同名但 source/SHA-1 不同会被拒绝。统一所有节点的制品版本和脚本来源，不要在运行时静默替换实现。
4. 节点本地脚本缓存 miss 与“应用 registry 未注册”不是一回事；不要用任意 EVAL 绕过前者或后者。

### `ER-CMD-012 ARBITRARY_EVAL_DISABLED`

`scripting.allow-arbitrary-eval` 默认 false，这是审核边界。修复方式是把脚本纳入命名注册和发布流程，不是打开任意 EVAL。内置锁、限流、幂等、缓存脚本由组件按其实例注册，出现该错误时先检查组件初始化和制品一致性。

## 11. Cluster `CROSSSLOT`

`ER-CMD-003 CROSS_SLOT` 表示多键命令、事务或脚本涉及不同 slot。

1. 列出本次调用的逻辑 key，并检查实际物理 key 的 hash tag；使用同一个非空 `{...}`，例如 `{order:42}.base` 与 `{order:42}.items`。
2. 同一事务和单次 Lua 的所有 key 必须同 slot。只统一普通前缀（如 `order:42:`）没有用，必须统一 hash tag。
3. 默认 `cross-slot-policy=strict` 会原子拒绝隐式跨 slot 操作，不应通过拆分循环伪装成原子批处理。
4. 显式 `multiSetAcrossSlots` 等 API 是非原子逃生口，可能部分成功。逐 key 保存结果并补偿，不能整批盲重试；`auto` 也只覆盖明确的只读白名单，不使跨 slot 写获得原子性。
5. 保留 hash tag 会维持原子边界，但也把流量集中到同一 slot；拆 tag 会分散节点压力，同时失去多键原子性。先评估热点和一致性，再改 key 设计。
6. Cluster 只能使用 database 0。若同时出现 `ER-CMD-015`，先恢复 topology，再处理业务 key 的 slot 问题。

可参考[Cluster 示例](../../examples/cluster/src/main/java/io/github/easyredis/example/cluster/ClusterDemo.java)。

## 12. 超时、背压与资源耗尽

| 现象 | 错误码/证据 | 定位与处理 |
|---|---|---|
| 命令超过 deadline | `ER-CMD-001 COMMAND_TIMEOUT` | 对齐 Redis 慢日志、网络、GC 和池等待；timeout 不证明服务端未执行，无法确定副作用时按 UNKNOWN 对账。 |
| 结果无法确定 | `ER-CMD-002 RESULT_UNKNOWN` | 查询权威业务状态，不按次数直接重放。 |
| 在途/等待预算满 | `ER-BP-001 BACKPRESSURE_QUEUE_FULL` | 降低入口并发，查找突发流量、慢下游和未完成任务；保持预算有界。 |
| 等待许可超时 | `ER-BP-002 BACKPRESSURE_WAIT_TIMEOUT` | 比较 `capacity.max-waiting-callers`、`pool.max-wait`、命令耗时和调用方 deadline。 |
| 锁/限流预算满 | `ER-LOCK-002/006`、`ER-RATE-005` | 分别检查 waiter/session/窗口预算，不用通用 Redis 池指标替代组件预算。 |

定位顺序：

1. 查看 `easyredis.command.duration` 的 outcome、instance、command 标签及分位数，再查看 active/idle pool gauge；通用指标不能单独证明某个专用锁连接或订阅连接的状态。
2. 检查 JVM heap、直接内存、线程栈和 GC pause，以及 Redis `INFO` 的内存、客户端、 rejected connections、主从状态和慢日志。
3. 检查 `capacity.max-in-flight`、`max-waiting-callers`、`max-queued-bytes` 与 `pool.max-wait` 是否形成过长叠加等待。
4. 优先减少无界并发、修复慢命令和泄漏。只有在容量测试证明需要时才调整连接数、队列或 timeout；一味增大这些值会延长故障期间资源占用。
5. 慢日志可开启 `slow-log.enabled` 并设置 threshold/sample-rate，但需接受采样和队列开销；参数会脱敏/截断，不要把完整 payload 另行写入应用日志。

## 13. 优雅退出与热更新后的异常

1. 先停止新流量并等待 readiness 摘除，再开始关闭；不要在仍有新请求时直接 kill 进程。
2. `shutdown.drain-timeout` 是有界排空时间，默认 30s，不是无限等待，也不保证每个未决命令都有确定结果。超时后按业务流水处理未决写入和 UNKNOWN。
3. 启用 `refresh.generation-enabled` 时，`refresh.generation-max-retention` 默认 30s，用于限制旧 client generation 的保留时间；它不是业务事务超时，也不能代替流量摘除。
4. 按应用关闭流程关闭组件管理器、Handle、订阅和客户端。之后出现 `ER-LOCK-007`、`ER-RATE-003`、`ER-IDEM-003`、`ER-CACHE-005` 通常表示使用已关闭组件，应修复生命周期，而不是重连 Redis。
5. 检查关闭日志中的未完成任务、锁续期、幂等提交和 loader。退出后仍需对账的业务必须留有持久流水，不能只存在 JVM 内存中。
6. `primary-instance` 不是可热刷新属性；不要通过刷新配置切换主实例来恢复故障。需要切换时走明确的应用发布/重启和验证流程。
