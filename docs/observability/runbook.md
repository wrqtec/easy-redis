# easy-redis 告警 Runbook（CATALOG_VERSION=5）

本文档是 `docs/observability/prometheus-alerts.yml` 中全部告警的处置手册。
配套单元测试：`docs/observability/prometheus-alerts.tests.yml`（`promtool test rules` 可执行）。

## 指标契约与标签白名单纪律

真值来源为 `easy-redis-core` 的 `EasyRedisMeters`（`CATALOG_VERSION=5`）。指标名与标签是稳定契约：

- 只允许白名单标签：`instance`（逻辑实例名）、`command`（短常量命令标签）、`outcome`（固定结果枚举）、`resource`（固定资源枚举）。热 key 指标仅使用 `instance`。
- **禁止**把 key、key 模式、异常消息、渠道名等高基数值放进标签；标签基数由白名单构造性约束。
- Micrometer/Prometheus 导出约定：Timer `easyredis.command.duration` 导出为 `easyredis_command_duration_seconds_bucket/_count/_sum`；Counter 导出为 `*_total`；Gauge 保持原名。
- 告警 expr 中引用的指标名与标签名由 Java 契约测试逐条校验，改动告警前必须先确认目录契约未变。
- 下文所有阈值（5%、20%、0.5s、0.1 次/s、10m 等）都是**可调起点**，不是普世值：上线后应结合自身流量基线与 SLO 复盘校准，但调整必须走评审并同步更新本文件与 promtool 测试。

---

## EasyRedisCommandFailureRateHigh

- **级别**：warning
- **PromQL**：

  ```promql
  sum by (instance, command) (rate(easyredis_command_duration_seconds_count{outcome="failure"}[5m]))
    /
  sum by (instance, command) (rate(easyredis_command_duration_seconds_count[5m]))
    > 0.05
  ```

  持续 `10m` 触发。

- **阈值依据**：5% 是"少量错误已开始侵蚀可用性"的经验起点——低到足以在用户数受损前预警，又高于瞬时网络抖动（通常 <1%）造成的误报水位。10m 持续时间进一步过滤尖刺。该值应结合业务 SLO 校准，不是普世值。
- **影响**：部分命令失败。对调用方表现为异常上抛；视命令读写路径不同，可能造成缓存未命中放大、回源压力上升或写操作丢失。
- **排查步骤**：
  1. 按告警标签定位 `instance` 与 `command`，确认是单命令还是全命令失败（查 `rate(easyredis_command_duration_seconds_count{outcome="failure"}[5m]) by (command)`）。
  2. 看 `easyredis_command_result_unknown_total` 是否同步增长：若增长，失败可能由超时/断连引起，转 `EasyRedisCommandResultUnknown` 一节。
  3. 看应用日志中该实例的异常类型（连接异常、超时、Redis 服务端错误如 OOM/LOADING/READONLY）。
  4. 通过 actuator `/actuator/metrics/easyredis.command.duration` 核对 `outcome=failure` 的计数与速率，确认 Prometheus 数据与本地一致。
  5. 检查 Redis 服务端：慢日志、`info persistence`（是否正在 fork/落盘）、内存与 maxmemory 逐出、主从状态。
- **止血动作**：
  - 若为 Redis 服务端过载：对非关键读路径开启降级（本地缓存/直接回源），减少打到 Redis 的流量。
  - 若为单个大 key/热 key 引发：临时对该 key 路径限流或拆分。
  - 若为连接层故障且实例可切换：切流到健康实例，下线故障实例。
  - 止血后保留现场（失败计数、日志、Redis `info` 快照）供复盘。

## EasyRedisCommandFailureRateCritical

- **级别**：critical
- **PromQL**：与 warning 相同的占比表达式，阈值为 `> 0.2`，持续 `10m`。
- **阈值依据**：20% 意味着五分之一的命令在失败，已超出"局部异常"范畴，按服务级故障处理。与 5% warning 构成两级梯度：warning 给排查窗口，critical 要求立即介入。该值同样是可调起点。
- **影响**：服务级可用性受损，大概率已有用户可感知的影响；若未及时止血，可能引发上游雪崩（重试风暴、线程池耗尽）。
- **排查步骤**：
  1. 先按 warning 一节步骤 1–5 定位，但**并行**执行止血，不要等排查完成。
  2. 确认影响面：`sum by (instance) (rate(easyredis_command_duration_seconds_count{outcome="failure"}[5m]))` 看是单实例还是多实例同时恶化——多实例同时恶化优先怀疑 Redis 服务端或网络层，而非客户端。
  3. 检查背压指标 `easyredis_backpressure_waiting` / `easyredis_backpressure_inflight`：容量饱和会放大失败率。
- **止血动作**：
  - 立即对故障实例执行流量切换或摘除。
  - 对上游开启限流/熔断，防止重试风暴打垮 Redis 与客户端。
  - 必要时临时调大超时与背压容量上限（须评估内存风险，见 `EasyRedisBackpressureSaturated`），但不得关闭背压。
  - 升级值守，启动故障应急流程。

## EasyRedisCommandLatencyP99High

- **级别**：warning
- **PromQL**：

  ```promql
  histogram_quantile(0.99,
    sum by (instance, command, le) (rate(easyredis_command_duration_seconds_bucket[5m]))
  ) > 0.5
  ```

  持续 `10m` 触发。注意必须 `sum by (..., le)` 先聚合再取分位，且 p99 依赖目录中发布的百分位直方图（percentile histogram）。

- **阈值依据**：0.5s 的 p99 对缓存访问而言已接近"不如回源"的量级，足以拖垮依赖缓存的接口尾延迟。选择 p99 而非 avg/max：avg 掩盖长尾，max 过度敏感。10m 窗口过滤短时 GC/网络抖动。该值应结合下游接口延迟预算校准。
- **影响**：该 `instance`/`command` 的尾延迟显著恶化；调用方超时风险上升，可能随后转化为失败率与 UNKNOWN 告警。
- **排查步骤**：
  1. 看该命令的 p50/p90 是否同步上升：只有 p99 上升偏长尾问题（GC、偶发慢命令），全分位上升偏系统性问题（网络、Redis 负载）。
  2. 对照 `easyredis_command_slow_total` 与 Redis 服务端慢日志，确认是否存在大 key 或 O(n) 命令。
  3. 对照 `easyredis_backpressure_waiting` / `easyredis_backpressure_queued_bytes`：等待许可的时间计入客户端耗时，容量饱和会直接抬高 p99。
  4. 检查客户端侧 GC 日志与 CPU/网络；通过 actuator `/actuator/metrics/easyredis.command.duration` 核对本地分位数。
- **止血动作**：
  - 若由大 key/慢命令引起：临时下线或限流对应 key 路径，推动 key 拆分。
  - 若由背压排队引起：见 `EasyRedisBackpressureSaturated` 的扩容/限流动作。
  - 若为客户端宿主机资源（CPU、GC、网络）问题：迁移或重启实例进程，并保留诊断数据。

## EasyRedisSlowCommandRateHigh

- **级别**：warning
- **PromQL**：

  ```promql
  sum by (instance, command) (rate(easyredis_command_slow_total[5m])) > 0.1
  ```

  持续 `10m` 触发。

- **阈值依据**：慢命令计数器只统计越过慢日志阈值的命令。0.1 次/s（约每分钟 6 次）意味着慢命令已呈持续态势而非偶发——偶发慢命令每分钟 1–2 次通常无害。该值与慢日志阈值配套，应随慢日志阈值一起校准。
- **影响**：慢命令阻塞 Redis 单线程（或 slot），抬高同实例所有命令的延迟，是 p99 告警的常见前兆。
- **排查步骤**：
  1. 按告警标签确认是哪个 `command` 慢；结合 Redis `SLOWLOG GET` 找到具体 key 与参数。
  2. 用 `redis-cli --bigkeys` / `MEMORY USAGE` 检查大 key；对 `KEYS`、`HGETALL`、`SMEMBERS` 等 O(n) 命令确认调用来源。
  3. 看 `easyredis.command.duration` 的直方图确认慢命令是否已影响整体分位。
- **止血动作**：
  - 对产生慢命令的调用路径限流或临时降级。
  - 大 key：紧急拆分或截断（评估业务影响后）；O(n) 命令：改分批 `SCAN` 族调用。
  - 将调用方加入整改清单，本告警重复触发应升级为缺陷跟踪。

## EasyRedisCommandResultUnknown

- **级别**：critical
- **PromQL**：

  ```promql
  sum by (instance, command) (increase(easyredis_command_result_unknown_total[10m])) > 0
  ```

  无 `for`：设计上 **>0 即告警**。

- **阈值依据**：结果 UNKNOWN 表示命令已下发但因超时/断连无法确认成败，且未被重放。对写命令这意味着数据可能已写入也可能未写入——**每一次出现都必须人工确认**，因此不设容忍量、不设持续时间，10m 窗口仅用于观察增量。这是目录中唯一按"出现即告警"设计的指标。
- **影响**：存在成败未决的命令。写路径有数据不一致或重复执行风险；调用方不能假设命令未生效，盲目重试可能造成重复写。
- **排查步骤**：
  1. 按 `instance`/`command` 定位未决命令的时间点与数量（`increase(easyredis_command_result_unknown_total[1h])`）。
  2. 在应用日志中检索同时间窗的超时/断连异常，确定命令是否实际到达 Redis（可对照 Redis 侧慢日志、`MONITOR` 采样或 key 当前值）。
  3. 对写命令：与业务方确认该命令的幂等性，评估是否需要对账或补偿。
  4. 查同时段网络与 Redis 可用性，确认是偶发抖动还是持续故障的前兆。
- **止血动作**：
  - 对非幂等写路径：人工核实结果后再决定是否重放，禁止自动重试。
  - 对幂等命令：确认客户端幂等重放策略生效后按既定流程补偿。
  - 若 UNKNOWN 持续出现且伴随失败率上升：按 `EasyRedisCommandFailureRateCritical` 流程升级处置。

### 幂等 EXPIRED_UNKNOWN 的人工对账

`IdempotencyUnknownException` 或处理租约到期只表示结果未决，不能据此自动重放业务。处置顺序如下：

1. 使用业务方登记的幂等 key 调用 `IdempotencyStore.find(key)`，取得当前 `IdempotencyRecord`。告警标签只有 instance/command/outcome，不包含 key；应用必须把异常中的 key 登记到受限的对账工单，日志不得记录 HMAC 密钥、请求指纹明文载荷或结果载荷。
2. 若查询到 `EXPIRED_UNKNOWN`，先查业务数据库、消息或外部系统，确认该 owner/generation 对应的业务是否已提交。状态为 PROCESSING 或 SUCCESS 时不要执行 UNKNOWN 对账动作。
3. **已确认业务提交**：以刚查询的完整 record 调用 `reconcileSuccess(expected)`，Lua 仅在 state、owner、generation、fingerprint 全部匹配时转为 SUCCESS_WITHOUT_RESULT。返回 false 表示记录已变化，必须重新查询，不得强行覆盖。
4. **已确认业务未提交且允许重新申请**：调用 `discardUnknown(expected)` 删除该精确 UNKNOWN 记录和结果，再由新请求重新 acquire。无法确认业务未提交时禁止 discard。
5. 结果 TTL 过期、serializer 不匹配或 SUCCESS_WITHOUT_RESULT 都不能重新执行业务；对账只恢复明确状态，不伪造结果重放。

## EasyRedisBackpressureSaturated

- **级别**：warning
- **PromQL**：

  ```promql
  max_over_time(easyredis_backpressure_waiting[5m]) > 0
  ```

  持续 `10m` 触发。

- **阈值依据**：`easyredis_backpressure_waiting` 统计正在等待许可的调用方数。许可模型下，出现等待者即说明在途容量（`easyredis_backpressure_inflight` 已达上限）被占满；用 `max_over_time[5m]` + `for: 10m` 是为了确认饱和是持续状态而非毫秒级竞争瞬时抖动。阈值 0 是构造性的——等待者数量没有"安全下限"。
- **影响**：新调用开始排队，客户端观测到的延迟（含排队时间）上升；若饱和持续，将先后触发 p99 与失败率告警。
- **排查步骤**：
  1. 看三个背压指标的时序：`easyredis_backpressure_inflight`（是否打满上限）、`easyredis_backpressure_waiting`（等待者规模趋势）、`easyredis_backpressure_queued_bytes`（排队内存占用是否逼近预留上限）。
  2. 确认饱和原因：下游 Redis 变慢（对照 p99/慢命令指标）还是流量突增（对照 `easyredis_command_duration_seconds_count` 总量速率）。
  3. 通过 actuator `/actuator/metrics/easyredis.backpressure.waiting` 核对当前值与 Prometheus 一致。
- **止血动作**：
  - 流量突增：对上游限流，或按预案临时调大在途许可上限（须同步评估 `queued.bytes` 内存占用）。
  - 下游变慢：按 `EasyRedisCommandLatencyP99High` / `EasyRedisSlowCommandRateHigh` 处置，恢复后等待者应回落到 0。
  - 饱和长期存在（容量规划问题）：提交扩容评估，不要长期依赖调大上限。

---

## 慢日志与 UNKNOWN 结果的对账指引

`EasyRedisCommandResultUnknown`（critical）与 `EasyRedisSlowCommandRateHigh`（warning）可能同时或先后触发，对账时先分清两条证据链，不要混为一谈。

### 慢日志证据链

- 慢命令由 `SlowCommandLogger` 按实例阈值采样记录（默认 `slow-log.threshold=50ms`、`sample-rate=1.0`、`min-interval=10s` 聚合窗口），每条 `SlowCommandEvent` 含 `instanceName`、`command`、`elapsed`、`maskedKeyPattern`、`timestamp`——key 一律脱敏，日志里不会出现真实键值。
- 定位步骤：
  1. 从 `easyredis_command_slow_total{instance=..., command=...}` 确认慢命令集中在哪个实例、哪个命令族。
  2. 在应用日志按时间窗检索对应 instance 的慢命令记录，用 `maskedKeyPattern` 判断是否为固定大 key（对照 big-key 告警/日志）还是普遍变慢。
  3. 与 `easyredis_command_duration_seconds` 的 p99 对齐：只有慢日志而 p99 正常 → 少数大 key 问题；p99 与慢日志同步抬升 → 下游/网络/容量问题（转 `EasyRedisBackpressureSaturated` 排查）。

### UNKNOWN 结果对账

- `easyredis_command_result_unknown_total{instance=..., command=...}` 只在命令已发出但结果无法判定时递增（超时、连接中断等）。UNKNOWN **不代表失败也不代表成功**——命令可能已在服务端生效。
- 对账步骤：
  1. 按标签确认 UNKNOWN 集中在哪个实例、哪个命令族、哪个时间窗。
  2. 用慢日志与该窗口的 p99 判断是否先出现延迟/超时（先慢后 UNKNOWN = 超时类；无慢日志直接 UNKNOWN = 连接/拓扑类）。
  3. 对受影响的业务 key 做幂等性核对：读路径可重读校验；写路径使用业务唯一约束、外部对账，或已接入的 `IdempotencyStore` 状态与结果回放。`IdempotencyUnknownException`、`EXPIRED_UNKNOWN` 严格按上文“幂等 EXPIRED_UNKNOWN 的人工对账”处理，禁止盲目自动重放。
  4. 若 UNKNOWN 伴随 readiness 变化或连接重建，按下节排查实例健康。

## Readiness 503 排查路径

接线方式（easy-redis 不会自动加入任何 group）：`management.endpoint.health.group.readiness.include=readinessState,easyRedis`。

聚合语义（`EasyRedisHealthIndicator`）：

| 条件 | 聚合结果 | HTTP |
|---|---|---|
| 任一 critical 实例 `DOWN` 或 `UNKNOWN` | `DOWN` | 503 |
| critical 实例 `DEGRADED`，或仅非 critical 实例失败 | `DEGRADED`（自定义状态码） | 200（Boot 默认映射） |
| 其余 | `UP` | 200 |

排查步骤：

1. `GET /actuator/health/readiness`：details 中每个实例保留原生 `RedisHealthStatus` 枚举值（不会被字符串化改写），先确定是哪个实例、哪种状态。配置物化（materialize）失败的实例报 `DOWN`，details 只含脱敏后的失败类型，不含凭据。
2. 实例 `UNKNOWN`：多为探活超时（默认 `health-check.probe-timeout=500ms`）或探活尚未完成首轮——对照实例启动时间与 `probe-timeout`，并检查该实例网络可达性。
3. 实例 `DEGRADED`：聚合仍为 200，但应跟进原因（通常是 read-preference 目标不可达、部分连接异常）。
4. 确认是否误把非关键实例设为 critical：`easy.redis.critical` 与 `easy.redis.instances.<name>.critical` 默认都是 `true`，把缓存类实例接入 readiness 前应先显式置 `false`。
5. 若 readiness 抖动与 `EasyRedisCommandResultUnknown` / p99 告警同窗口出现，按对应告警条目处置根因，readiness 是结果不是原因。

---

## ER-332 热 key 采样与治理

### 启用和确认采样质量

热 key 采样默认关闭。按命名实例启用，密钥必须来自环境变量或密钥管理服务，不得提交真实密钥：

```yaml
easy:
  redis:
    instances:
      orders:
        hot-key:
          enabled: true
          sample-rate: 0.01
          window: 10s
          max-tracked-keys-per-bucket: 1024
          top-n: 20
          min-sample-count: 5
          hmac-secret: ${EASY_REDIS_HOTKEY_HMAC_SECRET}
```

1. 用 `rate(easyredis_hotkey_commands_total[5m])` 与 `rate(easyredis_hotkey_sampled_total[5m])` 确认实际采样率符合预期；多 key 命令逐 key 计数，因此 commands 是 key 访问尝试，不是成功 Redis 命令数。
2. 检查 `increase(easyredis_hotkey_dropped_total[5m])` 和 `easyredis_hotkey_tracked`。dropped 持续增长表示满桶拒绝了新身份，TopN 可能漏掉新热点；先降低采样率或按内存预算适度提高桶容量，不得改成无界 map。
3. 通过对应 `EasyRedisClient.hotKeys().snapshot()` 获取窗口 TopN。条目只有物理 key 的 HMAC-SHA-256、样本数和估算次数；估算不是精确 QPS，不能用于计费或对账。框架不提供原始 key 反映射，也不提供公开 HTTP 查询端点。
4. 必须定位业务 key 时，由获授权的应用在受限环境用相同 secret、动态 namespace 和候选物理 key 计算 HMAC 对照。不得把 secret 或候选明文 key 写进日志、指标、告警或工单。

### 本地缓存止血

- 仅用于读远多于写、可接受短窗口旧值的数据；设置短 TTL、最大条目数和单飞/请求合并，避免把 Redis 热点转移成无界本地内存或回源风暴。
- 写后失效可使用既有缓存版本事件，但要明确跨进程传播延迟；强一致读、库存扣减、分布式锁和幂等记录不得直接改成普通本地缓存。
- 上线前后对比 Redis commands、应用堆内存、缓存命中率和数据陈旧窗口。出现版本不一致时先关闭本地缓存回退到原读取路径，不用延长 TTL 掩盖问题。

### 拆 key 与回退

- 把单个大值/集合按稳定业务维度拆成有界分片，例如 `{user:42}:profile:0..15`；读取方并行或按需取分片，写入方记录分片版本，避免读到半批新值。
- Cluster 下 hash tag 会决定 slot：保留同一 tag 可维持单 slot 和 Lua/事务边界，但不能分散该 slot 的 Redis 节点热点；去掉 tag 可分散节点压力，却可能引入 cross-slot、部分失败和失去 Lua/事务原子性。必须先检查 `CrossSlotPolicy` 与现有脚本，不得把拆 key 当成纯配置变更。
- 分片数必须有界并预先评估 key 总量、请求 fan-out 和回源压力。灰度期间双读校验，停止双写后再按业务 TTL/迁移计划清理旧 key；回退时恢复单 key 读写并以版本对账，不能直接删除唯一新数据。

### 开销基准入口

`HotKeyDetectorBenchmark` 是无额外依赖、显式 opt-in 的检测器微基准，不作为 JMH 级性能证明。可复现命令：

```bash
./mvnw -pl easy-redis-core -Dtest=HotKeyDetectorBenchmark \
  -Deasyredis.hotkey.benchmark=true test
```

每次记录 JDK、操作系统、迭代次数以及 disabled / 1% / 100% 的 ops/s、ns/op、bytes/op 和相对 disabled 的额外分配。实际发布验收值见本节下方的验收记录；换机器或算法后必须重新测量，不能沿用旧数字。

**2026-12-09 本机单次记录**：Windows 11 Pro、Oracle JDK 17.0.18，每模式预热 100,000 次、测量 1,000,000 次，64 个固定长度候选 key。以下只测 `HotKeyDetector.record` 的 key 观测路径，不包含 Redis I/O、命令执行器、Micrometer scrape 或 GC 的端到端成本：

| 模式 | ops/s | ns/op | bytes/op | 相对 disabled 额外 bytes/op |
|---|---:|---:|---:|---:|
| disabled | 351,852,503 | 2.84 | 0.00 | 0.00 |
| sample-rate=0.01 | 32,356,805 | 30.91 | 5.54 | 5.54 |
| sample-rate=1.0 | 2,390,325 | 418.35 | 536.00 | 536.00 |

该次 1% 模式含预热共采样 10,890 次，100% 模式采样 1,100,000 次。单次纳秒级结果容易受 JIT、CPU 调度和 ThreadMXBean 分配统计影响，只能作为本次实现的回归基线，不是跨机器 SLA。

---

## M4 本地看板与 Grafana 语义

本地 `/easy-redis/monitor` SPA 与 Grafana 读取同一个 Micrometer registry 中的 `easyredis.*` 指标定义，但采集和聚合路径不同，不能把两个页面的曲线直接当作同一语义：

- SPA 由 `ClientMetricsMonitor` 单进程采样，保留默认30分钟有界趋势；显示 `PROCESS_INSTANCE`、application、pod 和 scrapeTime。Counter/Timer 序列返回相邻样本 delta，并在 registry reset 时标记，Gauge 保留当前值。
- SPA 的慢命令和热 key 来自本地 `SlowCommandLogger` 与 `HotKeyView`；热 key 只显示带密钥 HMAC，原始 key 不进入 REST、Prometheus 标签或日志。
- Grafana 从 Prometheus 的较长留存和跨进程样本计算 rate、increase 和 `histogram_quantile`；它使用 `docs/operations/metrics-catalog.md` 中同一名称和标签白名单，不读取本地 SPA 趋势缓存。
- 服务端 INFO/Cluster/Sentinel 快照由 `ServerMonitorGroup` 采集，是本地 REST DTO，不是另一套 Prometheus meter 定义；超时或字段缺失会显示 STALE/partial，不能当作零值。

因此本地 SPA 适合进程内近期排障，Grafana 适合跨实例历史趋势。比较两者前先核对时间窗口、实例范围、scrapeTime 和聚合方式。

## Generation 退役与 Pub/Sub 重建

- `easyredis_generation_retiring` 非零或 `easyredis_generation_leases` 持续增长：检查未结束的 SCAN、Scope、Pub/Sub 订阅以及旧 client close 是否受调用超时影响。
- `easyredis_generation_retirements_total{outcome="expired"}` 表示超过 maxRetention 的有界退出，不等于资源关闭失败；结合 activeReferences、线程基线和真实资源退出测试判断。
- `easyredis_generation_resource_expired_total{resource="pubsub"}` 或 `easyredis_pubsub_resubscribe_total{outcome="failure"}` 增长：旧订阅已失效，失败时消息丢失窗口仍未结束，下一次 generation 发布会重试；调用方必须保留可重放的消息来源或补偿流程。
- `easyredis_pubsub_resubscribe_gap_seconds` 只表示一次重建尝试耗时；success 近似已确认的中断窗口，failure 不能当成完整丢失窗口或丢消息条数。
- `resource="scan"` 失效后必须用新游标重新扫描，旧游标跨代恢复会 fail-fast；`scope`/`other` 失效需要捕获新的 WorkToken。

对应故障验收与上线签收口径见 `docs/release/production-checklist.md`。

---

## ER-224 Grafana 与 Prometheus 部署

ER-224 提供独立的 meter-catalog v5 看板与组件告警，不改变本文件前面针对
`docs/observability/prometheus-alerts.yml` 既有告警的处置说明：

- Grafana 看板：`deploy/grafana/easy-redis-dashboard.json`。
- Prometheus 告警：`deploy/prometheus/easy-redis-alerts.yml`。
- 样本序列与触发/非触发表达式测试：`deploy/prometheus/easy-redis-alerts.tests.yml`。
- 完整 panel、规则清单和校验结果：`deploy/README.md`。

部署步骤：

1. 在 Grafana 选择 **Dashboards → New → Import**，导入 JSON，选择 Prometheus 数据源。看板的
   `DS_PROMETHEUS` 变量用于切换数据源，`instance` 变量支持单选、多选与 All；查询只按
   `instance`、`command`、`outcome`、`resource` 聚合，不提供 key 或通道筛选。
2. 将 `easy-redis-alerts.yml` 复制到 Prometheus 规则目录，并加入主配置的 `rule_files`。例如
   `/etc/prometheus/rules/easy-redis-alerts.yml`。告警阈值是初始基线，应结合业务容量与 SLO 评审，
   不要把限流拒绝速率当作总请求拒绝百分比。
3. 在仓库根目录执行 `node scripts/verify-dashboard.js --promtool /path/to/promtool`，分别校验
   Dashboard JSON、指标/标签白名单、告警 YAML/PromQL、全部看板查询语法与样本测试。仅执行
   `node scripts/verify-dashboard.js` 时仍做 JSON 和指标一致性检查，但完整 YAML/PromQL 校验需要 promtool。
4. 发布前再运行 `promtool check rules deploy/prometheus/easy-redis-alerts.yml` 与
   `promtool test rules deploy/prometheus/easy-redis-alerts.tests.yml`，然后按 Prometheus 的
   配置重载流程加载规则并确认 Alertmanager 路由。

新增告警处置补充：

## EasyRedisPoolExhaustionRisk

`active > 0` 且 `idle == 0` 持续10分钟只是池耗尽风险代理，不是配置最大连接数的精确利用率。先检查等待者、命令延迟、连接持有时间和泄漏，再按容量证据调整池；不要仅凭 idle=0 直接扩大连接池。

## EasyRedisRateLimitRejectionRateHigh

按绝对拒绝 ops/s 告警，v5 没有总决策数分母，不能解释为总请求拒绝百分比。核对流量、限额和调用方重试；若拒绝符合保护目标，先限制异常调用方或调整经评审的配额。

## EasyRedisRateLimitFailureRateHigh

限流 Redis/脚本失败率升高时，对照 Redis 可用性、命令失败率、脚本加载和 ACL。确认当前 failure-policy，区分 fail-open 与 fail-closed；不要通过忽略失败指标掩盖限流窗口。

## EasyRedisRateLimitFailOpen

一旦出现即为 critical，表示存在未限流窗口。立即检查对应保护资源的流量和下游容量，必要时启用独立入口限流或降级；恢复后核查该窗口内是否发生超限流量。

## EasyRedisRateLimitClockRollback

检查 Redis 主机时钟同步、主从切换和时间来源，确认回拨范围与持续时间；不得通过静默放行或重置指标消除告警。恢复时钟后复核限流窗口是否需人工补偿。

- `EasyRedisBackpressureSaturated`：按前文背压条目排查；新规则使用 `for: 5m`，其余证据链不变。

**v5 覆盖边界**：当前目录没有连接专属失败/重连 Counter、锁获取/等待/丢失/超时指标，也没有背压拒绝或
准入超时 Counter。看板以命令失败率作为连接/命令路径代理，并对锁及背压拒绝/超时显示明确的缺口说明；
不会把通用 `script:evalsha`、普通命令失败或水位 Gauge 冒充这些事件。对应专用 meter 进入目录和运行时后，
才能增加真实 lock、连接与背压拒绝/超时查询及告警。
