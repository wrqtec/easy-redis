---
title: 限制说明
description: easy-redis 在平台版本、事务、SCAN、Pub/Sub 与一致性方面的真实边界
---

# 限制说明

本页只写代码与设计核对过的真实限制，不夸大也不隐瞒。每条尽量给出处。配置全集见 [配置参考](../configuration/index.md)。

## 平台与版本

| 项 | 限制 | 出处 |
|---|---|---|
| Spring Boot | 只认证 Boot 2.7.18 / 3.5.16 / 4.2.0 的独立 starter；Boot 4 不外推到其他 4.x minor。Boot 2/3/4 starter 互斥，错误组合在自动发现、公开入口和 AOT 路径明确失败并给出迁移指引 | 版本认证矩阵 |
| JDK | Core、Boot 2.7 装配：Java 8+；Boot 3/4 装配与示例：Java 17+；Boot 4.2.0 本轮以 JDK 17 为认证基线，CI 附加 JDK 21 / 25 | 版本认证矩阵 |
| Redis 服务端 | 兼容矩阵按 Redis 5 / 6 / 7 / 8 分线实测；`username` + `password`（ACL）需 Redis 6+，Redis 5 仅支持 password；Boot 2.7 + Redis 5/6 标 legacy，主线 Boot 3/4 + Redis 7/8 | Redis 版本矩阵测试 |
| Lettuce | Boot 2/3 默认继续使用 6.1.10.RELEASE / Netty 4.1.137.Final；Boot 4.2.0 consumer 使用 7.8.0.RELEASE / Netty 4.2.20.Final。其他版本、Boot 2/3 starter 的 7.8 端到端组合及任意 Lettuce 7.x 均未认证 | build.md 的 Lettuce 双版本核心兼容 / ER-526 |

## 事务（MULTI/EXEC）

- **Redis 永不回滚**：`EXEC` 后逐命令结算，`MultiResult` 给出每个命令的真实 outcome（含 `UNKNOWN`），这是诚实契约而非缺陷（`LettuceRedisTransaction` 类 Javadoc）。
- **Cluster 事务限单 slot**：事务借用 dedicated master-pinned 连接，`MULTI`/`EXEC` 只在单个节点上执行，同一事务内所有 key 必须哈希到同一 slot；跨 slot 立即 fail fast 抛 `CrossSlotException`，不会静默降级（`LettuceRedisTransaction.enforceSlot`）。
- callback 先在本地缓冲命令，成功返回后才建立/借用 direct master 连接并发送 `MULTI` 与业务命令；callback 抛异常或 Cluster 跨槽校验失败时不发送业务命令。
- 事务连接来自有界 dedicated 连接池，容量由 `easy.redis.capacity.max-blocking-connections`（默认 4）等约束；借连接超时/队列满会失败而不是无限等待。

## SCAN（键空间枚举）

- `KEYS` 永不提供，枚举只能走 `scan()`/`resume()`（`ScanOps` Javadoc）。
- **Cluster 扫描逐 master 顺序扇出**，由 `CompositeScanCursor` 串联：key 在节点间迁移期间**可能重复返回**；replica 永不参与扫描。
- 会话有 idle（默认 30 秒）与绝对（默认 10 分钟）生命周期，过期后须从最近 `cursor()` 快照 `resume()`；**拓扑变更会使旧 epoch 的会话失效并 fail fast**（`StaleScanCursorException`），绝不静默从残缺键空间继续。
- 当前仅提供同步游标式会话：core `ops` 包的扫描 API 只有 `ScanOps.scan(ScanRequest)` / `resume(CompositeScanCursor)`，没有持续流式 `ScanStream` 类型。

## Pub/Sub 与 `@RedisListener`

- **At-most-once 语义**：Redis Pub/Sub 本身无确认、无重投，离线/重连期间发布的消息丢失；监听器方法必须返回 `void`；单监听器异常被隔离，不影响其他监听器与后续消息；同一 channel 内保序（boot2/boot3 `RedisListener` Javadoc）。
- `PubSubOps` 支持精确 channel 与模式订阅；模式匹配、断线重订阅和 `@RedisListener` 均不改变 at-most-once 语义。
- 监听器堆积受容量护栏约束：`capacity.max-pub-sub-messages-per-listener`（默认 1024）与 `capacity.max-pub-sub-queued-bytes`（默认 8 MiB），超限按监听器背压策略处理而不是无限堆积（`CapacitySettings` / `PubSubOverflowPolicy`）。

## 部署模式细节

- **Master-Replica 是静态接线**：只固定 master 写、按 read-preference 读，**没有自动故障转移**；需要故障转移请用 Sentinel（`RedisMode` Javadoc：「Static master-replica wiring without automatic failover」）。
- **Cluster 模式 `database` 必须为 0**（Redis Cluster 本身限制）；非 cluster 允许 0..15（`RedisDatabase`）。
- **Cluster 跨 slot 多键操作**默认 `cross-slot-policy=strict`：跨 slot（或无 hash tag）直接 fail fast 抛 `CrossSlotException`，绝不允许静默部分执行。显式 `auto` 也只对只读白名单（MGET、EXISTS、DEL 风格的批量读）做扇出并保持参数顺序；写操作仍然 fail fast，显式的跨 slot 写 API 是唯一逃生口且不保证原子性（`CrossSlotPolicy` 枚举 Javadoc）。
- **Sentinel 凭据独立**：`sentinel-password` 只用于哨兵认证，不会复用 Redis 密码；哨兵专用用户名 v0.1 不支持（`RedisSpec` / `SentinelSettings` Javadoc）。
- 节点地址格式 `host:port`；IPv6 必须写成 `[host]:port`，否则 fail fast（`RedisNode`）。

## 连接池与阻塞命令

- `read-preference` 只作用于普通同步/异步路径；阻塞命令、pipeline、事务使用的 dedicated/池化连接始终 master-pinned，不受 read-preference 影响。
- 阻塞命令（BLPOP、XREAD BLOCK 等）走独立有界 dedicated 连接池（默认 4 条，`capacity.max-blocking-connections`），借连接受 `pool.max-wait`（默认 1s）约束，超时即失败，不阻塞 multiplexed 连接也不无限等待（`BlockingCommandPool`）。
- 优雅停机（`EasyRedisShutdownCoordinator`）只做 drain 与阶段钩子（幂等、single-flight、best-effort：单钩子失败不中断后续阶段）；它**故意不关闭** connection factory 与 Lettuce `ClientResources`——这些归 transport 层所有，由 client `close()` 路径释放（类 Javadoc）。

## 序列化与脚本

- **没有 `easy.redis.serializer` 配置键**：序列化器由 bean/SPI 决定（starter 默认 Jackson；声明全局 `EasyRedisSerializer` bean 覆盖；实例级用 `@EasyRedisInstance` 限定符）。配置和设计示例不得写入这个不存在的属性。
- Kryo 序列化器**必须显式注册类**（`KryoEasyRedisSerializer.builder().register(...)`），不存在「零配置通用 Kryo」。
- **任意 EVAL 默认关闭**（`scripting.allow-arbitrary-eval=false`）：业务连接只执行预注册审核脚本的 `EVALSHA`；部署方不给运行时脚本管理权限时 `NOSCRIPT` 直接抛 `ScriptUnavailableException`，不会用业务连接偷偷回退任意 EVAL。

## 分布式锁

- `LOST` 是协作式失效通知，不能强行中断仍在执行的业务线程；收到告警后业务必须停止访问被保护资源。固定租约不会续期，看门狗续期失败、续期发现服务端不再持有、管理器关闭或停机 drain 超时后的 scope 失效都会使会话进入 `LOST`。
- **fencing 必须由被保护资源验证**：资源需要以原子操作拒绝小于等于已见最大代次的请求；仅记录 token、日志或监控不算防护。Redis 异步故障切换可能同时回滚锁与 fencing counter，因此 token **不是跨故障的绝对单调保证**；需要跨故障强互斥时应使用数据库、ZooKeeper、etcd 等资源侧方案。锁与启用中的 fencing keyspace 要求 `noeviction`。
- 真实 Sentinel 主从切换、Redis 进程崩溃和真实操作系统多进程竞争由 `easy-redis-lock` 的 `RedisLockFailureIT` 覆盖，仅在 `-Pdocker-verify` 下运行；Docker 不可用时测试 fail closed，绝不以 skip 或 mock 替代。这些用例不证明异步故障切换下 fencing 永不回滚。

## 限流

- **Redis 作用域而非全局强一致限流**：同一命名 Redis 内共享计数；每次获取是单 key Lua 原子操作。Sentinel/Cluster 异步主从切换可能丢失令牌桶或滑窗状态，新主上可能重新出现容量，也可能保留旧状态；客户端无法可靠判定一次切换究竟丢了多少记录，因此不承诺故障期绝对精确，也不伪造“丢窗口次数”指标。`easyredis.ratelimit.failures` 与既有命令 `unknown` 指标用于暴露故障路径。
- **FAIL_OPEN 是有意的准入风险**：仅在 `@RateLimiter.failurePolicy=FAIL_OPEN` 时，Redis/脚本运行故障会 WARN 并执行业务，期间没有有效限流决策；必须监控 `easyredis.ratelimit.failopen`，安全/支付场景使用默认 FAIL_CLOSED。明确拒绝由 `RateLimitRejectHandler` 处理，非法参数、未知实例、manager 关闭和滑窗 `maxWindowEntries` 超支（`ER-RATE-005`）不因 FAIL_OPEN 静默放行。
- **时钟不是单调时钟**：Redis TIME 回拨时令牌补充按 0 elapsed 处理，桶的 updated 不回退，滑窗中的未来记录仍保守计入；`easyredis.ratelimit.clock.rollback` 与 `RateLimitEventListener` 提供告警。令牌桶采用 10^6 整数刻度与余数累计，数值/中间乘积限制为 Lua 精确整数 `2^53-1`，越界 fail fast；滑窗时间精度为微秒，窗口边界为 `(now-window, now]`。
- 参数或外部 `generation` 变化使用新的派生状态 key，旧状态按 TTL 回收而不是混用；派生 key 保留原 key 的 Cluster hash tag，脚本始终单 key。限流状态所在实例/所有相关 Cluster master 必须为 `noeviction`，预检未通过时组件 admission 按统一组件契约关闭。
- `RedisRateLimitIT` 覆盖真实 Lua、并发、SCRIPT FLUSH 后重载、Sentinel 切换和进程故障，仅由 `-Pdocker-verify` 触发；Docker 不可用时不得把未运行宣称为已通过。

## 幂等（已交付）

- Redis 状态保证的是**条件 at-most-once + UNKNOWN 对账**，不保证幂等记录与外部数据库原子提交。业务提交后只有 afterCommit 才写 SUCCESS；回滚保留 PROCESSING，处理租约到期后原子转 EXPIRED_UNKNOWN。提交成功但 Redis 完成回调失败会抛 `IdempotencyUnknownException`，调用方必须对账，不能自动重放业务。
- `processingTimeout`、`recordRetention` 和 `resultTtl` 是三个不同约束：前者决定未确认处理租约，record retention 决定状态记录寿命，result TTL 只决定可重放载荷寿命。结果先过期只降级为 SUCCESS_WITHOUT_RESULT，不能重新执行；record 删除后的新占位会清理孤儿结果。
- `IdempotencyTransactions.direct()` 不提供外部数据库事务，只保证业务正常返回后执行完成回调；需要真实提交/回滚边界时使用 Boot2/Boot3/Boot4 的 `SpringIdempotencyTransactionOperations`。`@Idempotent` 已在 Boot2/Boot3/Boot4 提供结果重放，`cacheResult` 默认关闭；结果过期、serializer 不匹配或 SUCCESS_WITHOUT_RESULT 都只失败，不重新执行业务。
- 状态 record/result 所在实例与相关 Cluster master 必须 `noeviction`，Cluster key 必须同 slot。异步主从切换可能回滚幂等记录；这与锁一样属于 Redis 异步复制的已知边界，不能宣称故障期绝对不重复。

## 布隆过滤器（已交付）

- Bloom `mightContain=true` 只表示可能存在，不能替代数据源查询；当前持久化元数据、hash 算法/version 和 generation 必须完全一致，禁止换参数解释旧位图。元数据与 Bitmap 所在实例/Cluster master 必须 `noeviction` 且同 slot。
- `estimatedInsertions` 是新增 bit 数形成的近似计数，不是唯一元素数；`isCapacityExceeded` 是容量告警，不会拒绝写入。普通 BF 不支持删除单元素，`clear` 会清空整个位图。
- 误判率抽样只覆盖固定 SHA-256 算法、目标容量和确定性样本，不是任意数据分布下的绝对上界。
- 在线重建由 `BloomFilterRebuild` 显式驱动，必须由调用方提供完整原始数据回灌；Bitmap 本身不能反推出原始元素。DUAL 阶段通过同一 Lua 双写避免漏写，CAS 后旧读者依赖 `readGrace` 有界退出；这不是跨应用的全局读写屏障，所有写入方必须使用支持该协议的客户端版本。重建期间 active+candidate 内存受 `maxTotalBitmapBytes` 约束，CAS 前可 abort，CAS 后只能等待 RETIRING 完成。

## 多级缓存（已交付）

- Caffeine 只提供进程内 single-flight 和短 TTL；它不是跨节点锁。`localRefreshAfter` 触发异步刷新，stale 仅在显式 `allowStale` 时返回，`staleIfError` 还必须同时开启，不能把 Redis/数据源故障默认吞掉。
- 本地可变 Expiry 会保留 fresh TTL + staleWindow 的条目，超过 fresh TTL 后默认会回源，而不是永久命中本地。NULL envelope 和版本 tombstone 都是真实命中语义，不能与 miss 混用。
- version key 与 envelope 同 slot，版本键不能淘汰，要求 `noeviction`。写入/删除使用 Lua 原子版本递增，loader 回填带基准版本，旧值不能覆盖新值。
- Pub/Sub 失效通知按版本淘汰本地，但通知可能丢失、延迟或 overflow；overflow 会清空本地 namespace，跨节点一致性仍以远端版本和 TTL 为边界，不能宣称强一致。
- `CacheInvalidationCoordinator` 只在调用方提供的数据库 afterCommit 回调中失效，不提前删除 Redis；没有隐式延迟二次失效。`CacheVersionReconciler` 通过最新版本和新鲜读取补偿丢失通知。版本写入失败、过期和 Redis 故障的专项降级验收属于 ER-322。
- loader 的调用与 Redis 写入之间没有跨系统原子事务。若结果未知，必须依据业务版本或数据源对账，不能假设缓存一定已写入。

## 组件与功能边界

- `easy-redis-cache` 已提供 Caffeine + Redis 引擎、普通 afterCommit 失效和 reconciler；`easy-redis-monitor` 已提供默认关闭、显式角色及 Web/Security 强制装配、独立 ACL/连接的 Standalone、Cluster、Sentinel 白名单采集器，以及只读 API 和本地 SPA。PROCESS_INSTANCE 趋势只属于单进程，不能冒充集群历史监控。
- `easy-redis-lock`、`easy-redis-ratelimit`、`easy-redis-idempotency`、`easy-redis-bloom` 与 `easy-redis-cache` 均已提供程序化 API；锁、限流和幂等还提供 Boot 2.7/3 条件装配的注解入口。组件能力清单和可运行调用见 [组件与功能概览](overview.md)。
- 管理面（`EasyRedisAdminClient`）默认关闭（未启用时抛 `AdminOperationDisabledException`）；危险操作有独立护栏（`DangerousOperationException`）。
- `examples/` 已包含 simplest、多实例、Pub/Sub、Pipeline、优雅退出和五组件真实 Redis 示例。Cluster 示例仅验证 wiring，真实 CRUD 由 core `ClusterCoreClientContractIT` 覆盖；示例测试不等同于完整生产部署验收。
- TLS 的 keystore/truststore 四个 `easy.redis.tls.*-path` 属性仍为保留位：core 与 Boot 只消费 `enabled`/`verify-peer`，信任材料必须由运行 JVM 提供，公共 customizer 不暴露原生 Lettuce client（`TlsSpec` / `RedisUris`）。CA/PEM、mTLS、TLS 版本策略与真实 TLS 环境验收尚未交付。

## 配置热更新

- 热更新只允许 [config.md §5](../configuration/index.md) 列出的命令超时、连接池、慢日志和共享资源字段；其他字段 default-deny。非法候选返回 `FAILED` 并保留旧快照，不能通过一次刷新增删实例或改变 `primary-instance`。
- 当前共享资源切换只替换 `ClientResources` 管理代次，并按 lease 延迟释放旧资源；client/connection generation 路由、SCAN/Scope/PubSub 退役和有界回收已实现，仍须遵守旧 epoch 失效与 drain 边界，不能把刷新理解为无中断替换所有在途工作。
- Boot 层每次刷新都从 Environment 完整重绑定并校验，而不是合并局部变更。Spring Cloud `EnvironmentChangeEvent` 桥接是可选的；没有 Spring Cloud 时需显式调用 `EasyRedisRefreshTrigger.refresh()`。

## 指标与观测边界

- 指标目录 v5 的标签白名单只有 `instance` / `command` / `outcome` / `resource`（直方图再加 `le`），无 per-key、无 node 标签——cardinality 是有意的安全边界（[指标目录](../operations/metrics-catalog.md)）。
- Observation/Brave span 只导出白名单低基数属性。错误 span 的 `error` 仅保留异常类型名；原异常消息、key/value/channel 和原因链不会进入 Observation 或 span tag，抛给业务调用的原始异常不受此脱敏影响。
- `read-preference` 的 `replica` / `prefer-replica` 在 standalone 模式被拒绝（`RedisSpec` Javadoc）。
