---
title: 迁移指南
description: 从其他 Redis 客户端或 Boot 2/3 迁移到 easy-redis 2.x 的步骤与契约差异
---

# 迁移指南

本文面向已有 Spring Data Redis（`RedisTemplate`、`StringRedisTemplate`）或 Jedis 调用方的渐进迁移。easy-redis 提供自有 API、连接工厂、KeyCodec、自描述序列化、容量治理和组件协议，**不是 `RedisConnectionFactory` 或 Jedis 的 drop-in 替换**。先盘点业务语义，再按 expand → 双跑 → 灰度 → contract 推进，不以替换 import 或一次空库启动作为迁移完成。

配套可执行示例见 [`examples/migration`](../../examples/migration/README.md)：它用 `StringRedisTemplate` 读取旧 raw String 与 PTTL，经应用转换后用 `EasyRedisClient` 写入**独立新 namespace**，并验证新值、TTL 和旧源不变。它不是通用数据搬迁工具。

## 0. Boot 2 / Boot 3 → Boot 4（2.0，可选迁移，ADR-30）

自 2.0.0 起，**Spring Boot 2.7.18 / 3.5.16 / 4.2.0 三条独立 starter 均纳入发布和维护范围**。Boot 4.2.0 / Java 17 是新项目推荐线，但 Boot 2/3 用户无需为了继续使用 easy-redis 2.x 而强制迁移；继续使用对应发布线时，仍需遵守其精确版本、JDK 和依赖认证边界，并关注[维护政策](../development/maintenance.md)与[已知漏洞](../security/known-vulnerabilities.md)中的剩余风险。

只有在项目自身决定升级 Spring Boot 时，才按本节迁移。上游 Boot 2.7 / 3.5 的公开支持状态与本项目是否发布对应 starter 是两件事：本项目不购买商业支持，优先采用公开兼容安全补丁；无公开补丁时按依赖移除、可选能力隔离、可审计源码修复和剩余风险披露逐项处置，不以 VEX 或缩减发布物冒充漏洞清零。

**迁移前置条件（缺一不可）：**

1. **JDK 17+**：Boot 4 与 easy-redis 2.x 装配的字节码基线是 Java 17；core/组件的 Java 8 字节码可以原样在 17 运行。
2. **Spring Boot 4.2.0**：先按 Spring 官方迁移指南完成应用自身的 Boot 升级；本库只认证 4.2.0 / Framework 7.1.0 / Lettuce 7.8.0.RELEASE 组合，不外推其他 4.x minor 或 native-image。
3. **Jakarta 命名空间**：应用代码中 `javax.servlet.*`、`javax.annotation.*` 等须迁移到 `jakarta.*`（Boot 4 生态要求，与本库无关但会阻塞启动）。

**迁移步骤：**

| 步骤 | 操作 | 验证 |
| --- | --- | --- |
| 1 | 替换 starter 坐标：`easy-redis-spring-boot2-starter` / `easy-redis-spring-boot3-starter` → `easy-redis-spring-boot4-starter`，版本 `2.0.0`，BOM 同步升级 | 依赖树中不再出现任何 boot2/boot3 artifact |
| 2 | 确认依赖收敛到 Lettuce 7.8.0 / Netty 4.2.20 / Spring Framework 7.1.0 | `mvn dependency:tree`；不要手工把 Lettuce 降回 6.x |
| 3 | 启动应用 | 混入 boot3-starter 会触发明确的互斥失败诊断（ER-526），按提示移除即可 |
| 4 | 回归业务测试 + 真实 Redis 四拓扑冒烟 | 配置、序列化、组件行为见下方兼容性说明 |

**兼容性说明（数据不动，客户端换壳）：**

- `easyredis.*` 配置 key、默认值与校验语义保持不变，以[配置全集](../configuration/index.md)为准；Boot 4 的配置元数据与 Boot 3 一致。
- Redis 中的数据无需搬迁：序列化 envelope 沿用既有 Jackson2 格式，已与 Boot 4 自带的 Jackson3 验证共存；`TypeRef`/序列化升级仍按[序列化迁移指南](serializer-migration.md)独立执行。
- Core 公共 API、锁/限流/幂等/Bloom/缓存组件语义不变；变化集中在 Spring 装配壳（Framework 7 的 Health、Observation、Security、Web Server 适配）。
- 回滚 = 换回旧 starter + 旧 Boot 基线；Redis 数据无格式变化，可直接回退。回滚到 Boot 2/3 后仍属于对应 2.x 发布线，但必须遵守其认证边界，并重新核对上游 EOL 依赖和本项目披露的剩余风险。

**尚未覆盖**：Boot 4.0/4.1、其他 JDK、native-image、Linux/预生产滚动升级未认证（见[已知限制](../introduction/limitations.md)）。

## 1. 先盘点，不直接换客户端

| 盘点项 | 必须记录的内容 |
| --- | --- |
| 数据面 | Standalone、MasterReplica、Sentinel、Cluster，Redis/JDK/Boot/Jedis/Lettuce 版本，读偏好、拓扑发现与故障切换方式 |
| 调用面 | 命令、事务、Pipeline、Lua、阻塞调用、Pub/Sub、SCAN、连接复用方式；同步/异步与调用线程模型 |
| 数据契约 | 每个 key 的完整物理前缀、hash tag、Redis 类型、key/value/hash serializer、空值约定、字符集与显式类型信息 |
| 时间语义 | PTTL 的 `-2` 缺失、`-1` 持久键和正数 TTL；过期刷新、KEEPTTL、SET/MSET 清 TTL 等现有行为 |
| 一致性 | 多 key 原子性、Cluster 同 slot 要求、WATCH/MULTI、Lua 原子边界、失败后的重试与业务幂等 |
| 组件状态 | 锁、幂等、限流、Bloom、缓存 null、Pub/Sub 频道及业务侧 fencing/version 字段 |
| 运行保障 | 连接/线程/内存、容量与 SLO、监控、告警、Secret、备份恢复和回滚负责人 |

为每类 key 指定业务负责人和权威数据源。不能把序列化失败统一当成“缓存 miss”，也不能用 `KEYS *` 做生产迁移扫描。

## 2. API 映射是适配，不是一比一继承

### 2.1 Spring Data Redis

| Spring Data Redis | easy-redis 对应入口 | 迁移时必须重写/验证的语义 |
| --- | --- | --- |
| `RedisTemplate` / `StringRedisTemplate` | 注入 Boot 自动配置的 `EasyRedisClient` | 不是同一接口；按逻辑实例选择 client，旧 `RedisConnectionFactory` 不会被替换 |
| `opsForValue().get/set` | `client.string().get(key, Type)` / `set(key, value[, ttl])` | value 经 easy-redis serializer；不能假定能读旧 raw bytes |
| `opsForHash/List/Set/ZSet` | `client.hash()/list()/set()/zset()` | 逐项检查返回类型、集合泛型、null、排序、分数和 Cluster 多 key 限制 |
| `delete`、`hasKey`、`expire`、`getExpire`、`persist` | `client.keys()` | `timeToLive` 用 `KeyTtl.State` 区分 `MISSING/PERSISTENT/EXPIRING`，不要直接保留 Redis 负数 sentinel |
| `executePipelined` | `client.pipeline(callback)` | 有命令数/字节/连接/deadline 上界；逐条读取 `PipelineOutcome`，不能假设整个批次原子或一次 RTT |
| `SessionCallback` + `multi/exec` | `client.transaction(callback)` | Redis 不回滚；读取每条 `MultiResult` outcome，Cluster 必须同 slot |
| `execute(RedisScript, ...)` | 预注册后的 `client.script()` | 默认禁止任意 inline EVAL；Lua 的 key/ARGV/reply 协议及白名单需要显式适配 |
| `convertAndSend`、MessageListenerContainer | `client.pubSub()` | 有独立频道前缀、连接和有界分发池；至多一次，不是持久消息队列 |
| `ScanOptions` + cursor | `client.scan().scan(ScanRequest)` | 使用有 idle/绝对寿命的 `ScanSession`；Cluster 复合游标可能重复，拓扑换代需恢复策略 |
| `RedisConnectionFactory` / `RedisConnection` | `EasyRedisConnectionFactory` 是内部传输 SPI | 包名和契约不同，不能注入到 Spring Data 的 template；两套客户端在双跑期各自管理连接 |

完整支持边界以[设计基线 §8](../introduction/overview.md)和[组件指南](../introduction/overview.md)为准；不存在的方法不能通过通用 `execute` 绕过安全和容量约束。

### 2.2 Jedis

| Jedis 用法 | easy-redis 适配 |
| --- | --- |
| `Jedis` / `JedisPooled` / `JedisCluster` | 改为逻辑实例的 `EasyRedisClient`；不要同时混用两个 client 写同一物理 key 而期待统一序列化 |
| `get/set/setex/psetex/setnx` | `string().get/set/setIfAbsent`；显式传 `Duration`，分别测试缺失、持久键、NX 和过期边界 |
| `hget/hset/lpush/sadd/zadd` 等 | 对应结构 ops；原有 `byte[]`、String、泛型集合与 null 行为需要应用层转换 |
| `multi()` / `Transaction` | `transaction(callback)`；每条排队命令独立解析结果，不把异常等同于 Redis 回滚 |
| `pipelined()` | `pipeline(callback)`；处理有界批次、逐条 outcome、部分失败和跨 slot 分组 |
| `eval/evalsha` | 注册脚本并固定协议；锁、限流、幂等、Bloom 的内部脚本不能由业务 JSON serializer 接管 ARGV/reply |
| `publish/subscribe/psubscribe` | `pubSub()` 的发布、精确/模式订阅；明确背压、断线丢失和重订阅补偿 |
| `scan` | `ScanRequest` + `ScanSession`；业务侧去重并保存游标，禁止退化为 `keys()` |
| `close` / pool destroy | 按 Boot 生命周期关闭 client/context；独立创建的非托管资源必须自行关闭，不能双关共享 ClientResources |

Jedis 的 raw `String`/`byte[]` 值和 easy-redis 的 envelope 是不同 wire contract。先按第 3 节分类，再决定读旧格式、应用转换或独立 namespace，不存在全局“自动兼容 Jedis”开关。

## 3. 序列化、key 与 TTL 是独立契约

### 3.1 不要把 StringRedisTemplate 数据直接交给默认 reader

内置 Jackson、Fastjson2、Kryo 写入带版本的 self-describing envelope；常见 `StringRedisTemplate` 或 Jedis 写入的 `hello`、JSON 文本或业务二进制通常没有该 envelope。easy-redis reader 会拒绝未知格式，而不是猜测旧 serializer。

迁移时明确选择一种路径：

1. **独立新 namespace（推荐起步）**：旧客户端继续读旧 key，新客户端写带新 `key-prefix` 的 key；由应用读取旧值并转换后写新值，旧源保留用于对账和回滚。配套示例采用此路径。
2. **双读适配**：在业务适配层先用旧客户端读旧数据，失败/缺失时按明确规则回退；不要把未知 envelope 的异常当普通 miss，也不要无限双读放大流量。
3. **格式迁移**：easy-redis 自身 envelope 的 v1/v2 演进使用 `SerializerMigrationPolicy` 和读白名单，见[序列化升级与回滚](serializer-migration.md)。该机制不负责解码任意 Jedis/JDK/Spring 历史格式，也不证明真实跨 release 已验收。

自定义兼容 reader 必须有固定类型白名单、格式标识和拒绝规则。不要新增“raw serializer”来绕过 envelope，也不要为了提高迁移成功率开启任意多态类型反序列化。

### 3.2 key 不是只有字符串拼接

- easy-redis API 接收**逻辑 key**，再统一应用 `key-prefix` 和 Cluster hash tag；旧代码若已手工加前缀，直接复用会产生双前缀。
- 旧 `RedisTemplate` 的 key serializer、hash-key serializer 可能与 value serializer 不同；逐项记录实际物理字节和 UTF-8 规则。
- Cluster 迁移前后都按物理 key 验证 hash slot。改名、改前缀或改 hash tag 可能改变分布和事务可行性。
- 扫描返回逻辑 key；对账清单若使用物理 key，要显式记录映射，且按数据分级避免把敏感 key 写入日志。

### 3.3 TTL 逐类验证

Spring/Jedis 的 `PTTL=-2` 表示缺失、`-1` 表示存在但无过期；easy-redis 用 `KeyTtl.State` 表达。迁移工具或读改写流程必须保留三种状态，不能把负数直接转成 `Duration`。

至少验证：缺失、持久键、短 TTL、即将过期、迁移过程中过期、SET/MSET 清 TTL、KEEPTTL/PERSIST 和缓存 null。读取和写入之间存在时间差，TTL 对账应允许经过时间，而不是要求毫秒值完全相等。

## 4. 失败与并发语义需要业务适配

| 旧代码习惯 | easy-redis 迁移要求 |
| --- | --- |
| 捕获所有异常后重试 | 区分发送前失败、明确未执行和 `RESULT_UNKNOWN`。超时或断连不代表 Redis 未执行；非幂等写和 UNKNOWN 禁止盲目重放 |
| 把整个 Pipeline/事务视为成功或全回滚 | 逐条处理 outcome；Pipeline 不原子，Redis 事务不回滚已执行命令，跨 slot 分组不具有全局原子性 |
| 只根据同步返回值判断组件完成 | 异步操作不自动重试；锁 LOST、幂等 UNKNOWN、Pub/Sub 丢失窗口必须按组件契约补偿 |
| 应用无限等待阻塞命令或后台任务 | 配置有界 deadline、连接/等待者/队列容量；停机时 drain，无法确认的结果进入对账 |
| 通过连接工厂更换期待配置立即生效 | 拓扑、key-prefix、serializer、credentials 等不可热改；只使用[热更新白名单](../configuration/index.md)，其余走受控滚动重启 |

应用必须定义业务幂等键、唯一约束、fencing 和权威读取。特别是锁：新会话获得锁不代表旧 LOST 会话的副作用已撤销。

## 5. 双跑与连接生命周期

双跑期同时存在旧 `RedisConnectionFactory`/Jedis pool 与 easy-redis 连接资源：

- 分别配置连接、超时、线程、shutdown 和 Secret，合计核算 Redis `maxclients`、应用 RSS/direct/CPU 与网络；不能沿用单客户端容量报告。
- 两套 client 不共享锁、事务、WATCH、连接状态或 serializer。即使指向同一 Redis，也不要把一边的 `MULTI` 与另一边命令拼成原子操作。
- 新旧写同一逻辑数据时，必须有**单一权威写者**、写冻结、受控双写或带版本/fencing 的冲突协议。简单“先写旧再写新”在第二步失败时会产生分叉，必须记录并对账。
- 旧读新写只在旧 reader 已证明能读新 wire format 时允许；默认 envelope 通常不满足。需要回滚时优先保留独立旧源，或在写屏障下做经过验证的降格式迁移。
- 先停止新流量，再关闭新 client，最后按迁移阶段关闭旧 client；不要由应用重复关闭 Boot 管理的共享资源。发布/停机遵循[生产运行手册](../release/production-checklist.md)。

## 6. 渐进切流步骤

1. **基线与冻结**：固定旧版本、配置、物理 key/serializer 清单、非空数据集和错误/延迟基线；完成[上线 checklist](../release/production-checklist.md)。
2. **Expand**：部署只新增 easy-redis reader/适配层的构建，先不写新格式；用静态 fixture 与真实旧数据分别验证。独立新 namespace 不得覆盖旧源。
3. **离线/受控回填**：有界 SCAN、限速、TTL 保留、业务去重和失败清单；转换后的新 key 做数量、类型、值、TTL 抽样和全量对账。SCAN 可能重复，不能把重复当错误。
4. **双跑**：启用明确的新旧读顺序与权威写策略，记录旧源命中、新源命中、格式拒绝、回源、UNKNOWN 和分叉；限制回填与在线流量总预算。
5. **灰度**：按业务键/租户/百分比切到新 reader，再切新 writer；每批验证 p50/p99/p99.9、容量、错误、锁/幂等和旧读新写屏障，不满足阈值立即停止扩量。
6. **观察**：至少覆盖业务峰值、TTL 到期周期、故障切换和计划滚动窗口；完成全部 UNKNOWN 与双写分叉对账。
7. **Contract**：确认没有旧 reader、旧 writer、手工 Job 或其他服务依赖后，停止旧写和双读，再按备份/保留策略下线旧 namespace。删除旧数据是独立变更，不随应用回滚自动执行。

## 7. 回滚与完成判定

### 回滚

- 应用回滚、配置回滚、数据回滚和序列化/schema 回滚分别决策；generation 回滚不等于应用或数据回滚。
- 新格式已写入时，只有旧构建能读取这些非空数据才能直接回滚；否则先停止不兼容写入并建立独立 namespace、双读或降格式屏障。
- 独立旧源未变化时，可切回旧 reader/writer，但必须处理灰度期间只写入新侧的数据；用对账结果决定补写，不直接删除新侧唯一状态。
- 对所有超时、断连、锁 LOST、幂等 UNKNOWN 和双写部分失败按业务键对账；回滚不撤销已执行的 Redis 命令。

### 完成条件

只有以下证据齐全才能把某个业务域标为迁移完成：真实旧/新数据读写矩阵、TTL 与类型对账、峰值和故障观察、UNKNOWN/分叉清零或人工签收、回滚演练、旧依赖清单为空、A/B 复核。仓库示例和本地 Docker 只证明适配代码可执行，不替代目标预生产或生产签收。

## 8. 可执行示例的边界

[`examples/migration`](../../examples/migration/README.md) 固定演示 raw String → easy-redis envelope 的应用转换，使用不同前缀避免双写冲突。生产扩展它时仍需补充：

- 实际 key 发现、限量回填、并发写协调和断点续跑；
- 每类业务的显式类型转换与未知格式拒绝；
- 双写失败、TTL 竞态、UNKNOWN 和回滚对账；
- 目标 Redis 拓扑、TLS/ACL、容量和监控；
- 非空数据上的真实混合版本滚动升级。

不要直接把它作为无边界全量迁移 Job 运行。
