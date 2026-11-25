# 限制说明（v0.1 / M1 真实状态）

本页只写代码与设计核对过的真实限制，不夸大也不隐瞒。每条尽量给出处。配置全集见 [config.md](config.md)。

## 平台与版本

| 项 | 限制 | 出处 |
|---|---|---|
| Spring Boot | 只支持 Boot 2.7 / 3.x，**不支持 Boot 4**（Boot 4 需独立 Spring Framework 7 装配与认证，未纳入首版；识别到 Boot 4 环境应明确提示而非带病运行） | design.md 2 节 / ADR-28 |
| JDK | Core、Boot 2.7 装配：Java 8+；Boot 3 装配与示例：Java 17+；CI 附加 JDK 21 / 25 | design.md 2 节 |
| Redis 服务端 | 兼容矩阵按 Redis 5 / 6 / 7 / 8 分线实测；`username` + `password`（ACL）需 Redis 6+，Redis 5 仅支持 password；Boot 2.7 + Redis 5/6 标 legacy，主线 Boot 3 + Redis 7/8 | design.md 8.1 / 19.6 |
| Lettuce | 锁定 6.1.10.RELEASE（netty 随之对齐） | 根 `pom.xml` `lettuce.version` |

## 事务（MULTI/EXEC）

- **Redis 永不回滚**：`EXEC` 后逐命令结算，`MultiResult` 给出每个命令的真实 outcome（含 `UNKNOWN`），这是诚实契约而非缺陷（`LettuceRedisTransaction` 类 Javadoc）。
- **Cluster 事务限单 slot**：事务借用 dedicated master-pinned 连接，`MULTI`/`EXEC` 只在单个节点上执行，同一事务内所有 key 必须哈希到同一 slot；跨 slot 立即 fail fast 抛 `CrossSlotException`，不会静默降级（`LettuceRedisTransaction.enforceSlot`）。
- 事务连接来自有界 dedicated 连接池，容量由 `easy.redis.capacity.max-blocking-connections`（默认 4）等约束；借连接超时/队列满会失败而不是无限等待。

## SCAN（键空间枚举）

- `KEYS` 永不提供，枚举只能走 `scan()`/`resume()`（`ScanOps` Javadoc）。
- **Cluster 扫描逐 master 顺序扇出**，由 `CompositeScanCursor` 串联：key 在节点间迁移期间**可能重复返回**；replica 永不参与扫描。
- 会话有 idle（默认 30 秒）与绝对（默认 10 分钟）生命周期，过期后须从最近 `cursor()` 快照 `resume()`；**拓扑变更会使旧 epoch 的会话失效并 fail fast**（`StaleScanCursorException`），绝不静默从残缺键空间继续。
- v0.1 只有同步游标式会话：core `ops` 包的扫描 API 只有 `ScanOps.scan(ScanRequest)` / `resume(CompositeScanCursor)`，没有持续流式 `ScanStream` 类型。

## Pub/Sub 与 `@RedisListener`

- **At-most-once 语义**：Redis Pub/Sub 本身无确认、无重投，离线/重连期间发布的消息丢失；监听器方法必须返回 `void`；单监听器异常被隔离，不影响其他监听器与后续消息；同一 channel 内保序（boot2/boot3 `RedisListener` Javadoc）。
- `psubscribe`（模式订阅）在 v0.1 未开放：`PubSubOps` 接口只有 `publish` 与按 channel 的 `subscribe(String channel, ...)` 三个重载，没有模式订阅方法。
- 监听器堆积受容量护栏约束：`capacity.max-pubsub-messages-per-listener`（默认 1024）与 `capacity.max-pubsub-queued-bytes`（默认 8 MiB），超限按背压策略失败/丢弃而不是无限堆积（`CapacitySettings`）。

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

- **没有 `easy.redis.serializer` 配置键**：序列化器由 bean/SPI 决定（starter 默认 Jackson；声明全局 `EasyRedisSerializer` bean 覆盖；实例级用 `@EasyRedisInstance` 限定符）。设计文档里的 `serializer: jackson` 只是示意图，不是有效属性。
- Kryo 序列化器**必须显式注册类**（`KryoEasyRedisSerializer.builder().register(...)`），不存在「零配置通用 Kryo」。
- **任意 EVAL 默认关闭**（`scripting.allow-arbitrary-eval=false`）：业务连接只执行预注册审核脚本的 `EVALSHA`；部署方不给运行时脚本管理权限时 `NOSCRIPT` 直接抛 `ScriptUnavailableException`，不会用业务连接偷偷回退任意 EVAL（design.md 13 / ADR-24）。

## 组件与功能边界

- `easy-redis-lock`、`easy-redis-cache`、`easy-redis-monitor` 在 v0.1 **只有模块骨架（package-info），无任何实现**——锁、幂等、缓存、限流、审计告警均为 M2+ 交付，引用这些模块不会得到任何 bean。
- 管理面（`EasyRedisAdminClient`）默认关闭（未启用时抛 `AdminOperationDisabledException`）；危险操作有独立护栏（`DangerousOperationException`）。
- 示例模块（`examples/boot2-smoke`、`boot3-smoke`）只是装配烟雾测试；含真实 Redis 的多实例/Cluster/PubSub/Pipeline/优雅停机示例是 ER-150 的交付物。
- TLS 的 keystore/truststore 四个 `easy.redis.tls.*-path` 属性 v0.1 为保留位：core 只消费 `enabled`/`verify-peer`，信任材料经 customizer SPI 注入（`RedisTls` / `LettuceConnectionFactory`）。

## 指标与观测边界

- 指标目录 v2 的标签白名单只有 `instance` / `command` / `outcome`（直方图再加 `le`），无 per-key、无 node 标签——cardinality 是有意的安全边界（[meter-catalog.md](meter-catalog.md)）。
- `read-preference` 的 `replica` / `prefer-replica` 在 standalone 模式被拒绝（`RedisSpec` Javadoc）。
