---
title: 常见问题（FAQ）
description: 一致性、序列化器、多实例、Cluster、缓存与测试常见问答
---

# 常见问题（FAQ）

## 1. easy-redis 是否保证强一致、持久化和高可用？

不是统一的“全部保证”。语义取决于具体组件、Redis 部署和业务对账设计：

- **普通读写**：命令成功表示获得了当前 Redis 响应，不等于数据已在所有副本持久化，也不等于异步故障切换后一定仍存在。
- **多级缓存**：跨节点是最终一致；失效通知可能丢失，旧 L1 可能在明确的 TTL/stale 边界内继续存在。需要强一致的读取应直接访问权威数据源或使用业务自己的一致性协议。
- **HA**：Standalone、Sentinel、Cluster 的故障检测和切换由 Redis 负责，客户端重连不会把 Redis 自动变成同步多主或零数据丢失系统。
- **结果未知**：网络断开、超时或切换后，如果无法确定命令是否执行，必须按业务流水对账，不能把重连成功当作上次写入成功。

完整约束见[限制说明](../introduction/limitations.md)和[故障排查](troubleshooting.md)。

## 2. Pub/Sub 消息会持久化并在重连后补发吗？

不会。当前 Pub/Sub 是 at-most-once：订阅者离线、连接断开或重连期间的消息会丢失，没有持久化、消费者位点、确认或重投。

因此缓存失效通知只是加速一致性的手段，不是可靠事件日志。需要可靠投递时，应使用具有持久化、确认和重放能力的消息系统，并设计消费者幂等；不能把 Redis Pub/Sub 当 MQ 使用。

## 3. 分布式锁是 RedLock 吗？拿到锁就能保证互斥吗？

不是 RedLock。当前锁基于单 Redis 实例/拓扑中的原子 Lua、lease 和看门狗；Redis 异步故障切换仍可能丢失锁状态，因此不能承诺跨所有故障的绝对互斥。

- `ER-LOCK-001 LOCK_LOST` 后必须立即停止访问受保护资源。
- 续期或释放结果未知时，不能假定锁仍归当前 session 所有。
- fencing token 必须由下游资源原子拒绝旧代次；只记录日志没有防护作用。
- 强互斥场景应使用数据库、ZooKeeper、etcd 或资源自身的并发控制，并保留业务对账。

## 4. 可以把它当可靠 MQ 或分布式事务框架吗？

不可以。

Pub/Sub 不提供持久消息、ACK、重投或消费位点。Redis 事务中的运行时命令错误不会自动回滚此前命令；它不是应用与数据库之间的分布式事务，也不提供跨系统原子提交。Cluster 事务还限单 slot。

需要可靠任务流请使用真正的 MQ；需要跨资源一致性请使用数据库约束、事务消息、Saga/补偿或对账等业务机制。显式跨 slot 写 API 同样不保证整批原子性。

## 5. Jackson、Fastjson2、Kryo 应如何选择？

starter 默认使用 Jackson，稳定 serializer ID 是 `jackson`。Fastjson2 和 Kryo 的 ID 分别为 `fastjson2`、`kryo`。

- **Jackson**：默认选择，适合已有 Jackson/Spring 类型模型的应用；按业务需要配置类型白名单和 migration policy。
- **Fastjson2**：适合已经统一采用 Fastjson2 的数据模型，仍需显式管理类型读取边界和格式版本。
- **Kryo**：适合对二进制编码有明确需求且能稳定管理类注册的应用；类需要显式注册，注册兼容性由应用负责。

序列化器通过 `EasyRedisSerializer` bean/SPI 选择，**没有** `easy.redis.serializer` 属性。不要对同一个已有 keyspace 热切换 serializer：envelope 中的 `v`、`s`、`t`、`p` 会参与读取校验，unknown/mismatched serializer 应通过数据迁移或新命名空间处理，不能通过开放任意类型反序列化绕过。详见[序列化排障](troubleshooting.md#9-序列化-envelope-与-unknown-serializer)。

## 6. 多实例的 default 与 primary-instance 规则是什么？

顶层 `easy.redis.nodes` 创建名为 `default` 的实例；命名实例写在 `easy.redis.instances.<name>.*`，且命名实例不继承顶层实例属性。

- 只有命名实例时，可指定 `easy.redis.primary-instance=<name>`，也可以使用名为 `default` 的命名实例。
- 顶层 default 加其他命名实例、且不指定 primary 时，default 是 primary。
- **不要同时配置顶层 default 和指向其他命名实例的 `primary-instance`**：二者都需要 `easyRedisClient` 这一默认注入名称，会发生 alias 冲突并 fail fast。测试 `EasyRedisAutoConfigurationTests.aliasConflictFailsStartup` 固定了这一行为。
- `primary-instance` 指向不存在的实例会得到 `ER-CFG-008`；无法解析 primary 会得到 `ER-CFG-010`。
- 该属性不能通过热刷新切换；需要变更时走明确的发布/重启流程。

可复制的单实例、纯命名实例和错误组合见[快速开始](../getting-started/quickstart.md#4-多实例与-primary-别名)。

## 7. Redis Cluster 为什么要求 hash tag？

Redis Cluster 的多键原子命令、事务和 Lua 要求所有 key 位于同一 slot。只有普通字符串前缀相同并不够，必须使用相同且非空的 `{...}`，例如：

```text
{order:42}.base
{order:42}.items
```

默认 `cross-slot-policy=strict` 对跨 slot 操作 fail fast，错误码是 `ER-CMD-003`。显式跨 slot 写 API 可能部分成功，不能整批盲重试。保留 hash tag 有利于原子性，但会形成同 slot 热点；去掉它可分散流量，却失去多键原子边界。示例见 [examples/cluster](../../examples/cluster/src/main/java/io/github/easyredis/example/cluster/ClusterDemo.java)。

## 8. 缓存的 L1 降级能在 Redis 故障时自动兜底吗？

不能把它理解为自动、无限期的兜底。

默认 Redis 读取失败会抛异常，不会伪装成 miss。只有调用方在 Java API `CacheGetOptions` 中显式启用 `allowStale`，需要错误降级时再启用 `staleIfError`，并满足 `maxStale`、`minimumVersion` 等约束，才会返回仍在允许窗口内的 L1 stale。调用方必须检查结果中的 `isStale()` 和 `getError()`，决定旧数据是否满足业务要求。

`localTtl`、`localRefreshAfter`、`staleWindow` 等属于 `CacheSettings` Java builder，不是 `easy.redis.*` 配置键。L1 降级只覆盖部分读取，不保证写入可用，也不提供强一致；loader 失败仍是权威数据源故障。

## 9. 在哪里找锁、限流、幂等、Bloom 和缓存的完整示例？

统一入口是 [examples/components/README.md](../../examples/components/README.md)，示例运行类是 [ComponentsDemo.java](../../examples/components/src/main/java/io/github/easyredis/example/components/ComponentsDemo.java)。其中包含锁的获取/fencing token/释放、令牌桶前两次允许与第三次拒绝、幂等占位与结果回放、Bloom 添加与成员检查，以及缓存写入与读取。真实 Redis 集成测试会执行这些路径，并断言关键结果。

其他场景可从 [examples/README.md](../../examples/README.md) 进入，例如 [Cluster 示例](../../examples/cluster/src/main/java/io/github/easyredis/example/cluster/ClusterDemo.java)。组件示例只覆盖 Standalone + Boot 3；示例用于展示 API 和边界，不代表 Sentinel、Cluster、TLS 或目标环境已经完成性能与故障验收。

## 10. 如何运行真实 Redis 测试？Docker 不可用时可以跳过吗？

在仓库根目录、JDK 17+ 且 Docker 可用的环境运行完整真实 Redis 验证：

```bash
./mvnw --batch-mode --no-transfer-progress -Pquality,docker-verify clean verify
```

快速使用现有 Docker 验证 profile 的入口是：

```bash
./mvnw -Pdocker-verify verify
```

兼容矩阵和故障矩阵的独立入口：

```bash
bash scripts/verify-redis-compatibility.sh compat
bash scripts/verify-redis-compatibility.sh topologies
bash scripts/verify-failure-matrix.sh all
```

真实 Redis 验证是 **fail-closed**：Docker 不可用会使命令失败，而不是把真实测试静默跳过。不要用 skip 参数把未执行写成通过。普通单元测试通过也不能替代真实 Redis、Cluster/Sentinel 和故障注入结果。

## 11. 当前版本是否已通过跨版本 API 兼容验收？

不能这样宣称。GA `2.0.0` 已公开发布，当前分支开发版本是 `2.1.0-SNAPSHOT`，`config/compatibility/api-baseline.properties` 中仍是：

```properties
previousVersion=2.0.0
previousGroupId=io.github.wrqtec
```

`2.0.0` 是本项目首个公开 GA（`1.0.0` 从未发布），首次发版阶段的 `NONE` bootstrap 已结束。当前 `bash scripts/verify-api-compatibility.sh` 会对 Maven Central 上不可变的 `io.github.wrqtec` `2.0.0` 公开制品运行 Revapi（`-Papi-compatibility`），不再输出 `BOOTSTRAP: Revapi NOT RUN`；任何破坏公开 API 二进制兼容的变更都会被该门禁阻断。详见[构建与发布](../development/build.md#4-api-兼容基线)。

## 12. 哪里可以核对错误码和线上指标？

- 错误码 fixture：[error-codes-v1.txt](../../easy-redis-build-tests/src/test/resources/compatibility/error-codes-v1.txt)。
- 配置键、默认值与校验规则：[配置参考](../configuration/index.md)。
- 指标名称、告警解释和故障证据：[docs/observability/runbook.md](../observability/runbook.md)。
- 按错误码逐项定位：[故障排查指南](troubleshooting.md)。

排查时保留完整 cause chain；不要只看最外层异常，也不要用通用命令指标冒充锁 waiter、订阅连接等专用资源指标。
