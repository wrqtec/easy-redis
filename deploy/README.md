# ER-224：Grafana 看板与 Prometheus 组件告警

本目录只交付 meter-catalog v5 的观测配置，不修改 Java 运行时代码。权威指标与标签以
[`docs/operations/metrics-catalog.md`](../docs/operations/metrics-catalog.md) 为准。

## 文件

- `grafana/easy-redis-dashboard.json`：Grafana 看板，schemaVersion 39。
- `prometheus/easy-redis-alerts.yml`：11 条组件告警。
- `prometheus/easy-redis-alerts.tests.yml`：样本 Prometheus 序列，覆盖每条告警表达式的触发与非触发状态。
- `../scripts/verify-dashboard.js`：JSON、指标/标签、告警结构与 promtool 校验入口。

## Grafana 看板

在 Grafana 选择 **Dashboards → New → Import** 导入 JSON。`DS_PROMETHEUS` 选择数据源，
`instance` 支持单选、多选和 All。看板默认查看最近 6 小时、每 30 秒刷新，时间序列开启共享十字线和
多序列 tooltip。所有查询只使用 `instance`、`command`、`outcome`、`resource` 与直方图 `le`，没有 key、key 模式或
Pub/Sub 通道标签。

看板共 27 个 panel：7 个分组行、18 个查询 panel、2 个明确的能力边界说明 panel；共 26 条 PromQL。

| 分组 | 查询 panel | 指标与说明 |
| --- | --- | --- |
| Connections and commands | Command throughput by outcome | `easyredis_command_duration_seconds_count`，按 `instance,outcome` 求速率 |
| Connections and commands | Command failure ratio (connection-path proxy) | failure 命令速率 / 全命令速率；是连接/命令路径代理，不是连接专属失败率 |
| Connections and commands | Result-unknown command rate | `easyredis_command_result_unknown_total`，按 `instance,command` 求速率 |
| Connections and commands | Active Pub/Sub subscriptions | `easyredis_pubsub_subscriptions` |
| Latency and slow commands | Command latency p50 / p95 / p99 | `easyredis_command_duration_seconds_bucket`，按 `instance,command,le` 聚合后计算直方图分位数 |
| Latency and slow commands | Slow command rate | `easyredis_command_slow_total` |
| Latency and slow commands | Mean command latency | Timer 的 `_seconds_sum` 速率 / `_seconds_count` 速率 |
| Blocking connection pool | Pool active / idle connections | `easyredis_pool_active`、`easyredis_pool_idle`，统一连接数坐标轴 |
| Blocking connection pool | Observed pool usage ratio | active / (active + idle)，不是配置最大值的饱和度 |
| Locks | 能力边界说明 | v5 没有锁获取、等待、丢失、超时 meter；不生成伪锁查询 |
| Rate limiting | Rate-limit rejected / failures / fail-open rate | `easyredis_ratelimit_rejected_total`、`easyredis_ratelimit_failures_total`、`easyredis_ratelimit_failopen_total` |
| Rate limiting | Rate-limit clock rollback rate | `easyredis_ratelimit_clock_rollback_total` |
| Backpressure | Backpressure in-flight commands | `easyredis_backpressure_inflight` |
| Backpressure | Backpressure waiting callers | `easyredis_backpressure_waiting` |
| Backpressure | Backpressure reserved bytes | `easyredis_backpressure_queued_bytes`，独立字节坐标轴 |
| Backpressure | 能力边界说明 | v5 没有背压拒绝或准入超时 Counter，水位与普通命令失败不被冒充为事件数 |
| Generation and hot keys | Generation retirement and active references | `easyredis_generation_retiring`、`easyredis_generation_leases`，区分到期退役与正常 drain |
| Generation and hot keys | Pub/Sub resubscribe outcome | `easyredis_pubsub_resubscribe_total`，按 outcome 计算重建尝试速率 |
| Generation and hot keys | Hot-key sampled / dropped rate | `easyredis_hotkey_sampled_total`、`easyredis_hotkey_dropped_total`，采样数不是成功 Redis 命令数 |
| Generation and hot keys | Hot-key tracked keys and TopN | `easyredis_hotkey_tracked`、`easyredis_hotkey_topn`；HMAC 身份只通过 API 输出，不作为标签 |

## Prometheus 告警

将 `prometheus/easy-redis-alerts.yml` 加入 Prometheus 主配置的 `rule_files`，例如：

```yaml
rule_files:
  - /etc/prometheus/rules/easy-redis-alerts.yml
```

| Alert | 初始阈值 | for | severity |
| --- | --- | --- | --- |
| `EasyRedisCommandFailureRateHigh` | 命令失败占比 > 5% | 10m | warning |
| `EasyRedisCommandFailureRateCritical` | 命令失败占比 > 20% | 10m | critical |
| `EasyRedisCommandResultUnknown` | 10 分钟内出现结果未知命令 | 0m | critical |
| `EasyRedisCommandLatencyP99High` | p99 > 500ms | 10m | warning |
| `EasyRedisSlowCommandRateHigh` | 慢命令 > 0.1 ops/s | 10m | warning |
| `EasyRedisPoolExhaustionRisk` | active > 0 且 idle == 0 | 10m | warning |
| `EasyRedisRateLimitRejectionRateHigh` | 明确限流拒绝 > 1 ops/s | 5m | warning |
| `EasyRedisRateLimitFailureRateHigh` | 限流 Redis/脚本失败 > 0.1 ops/s | 5m | warning |
| `EasyRedisRateLimitFailOpen` | 5 分钟内出现 fail-open | 0m | critical |
| `EasyRedisRateLimitClockRollback` | 10 分钟内发现 Redis 时钟回拨 | 0m | warning |
| `EasyRedisBackpressureSaturated` | 5 分钟窗口内出现等待者，且持续告警 | 5m | warning |

每条规则均有 `severity`、`for`、`summary`、`description` 和指向
`docs/observability/runbook.md` 的 `runbook_url`。`for: 0m` 表示 UNKNOWN、fail-open、时钟回拨需要立即
通知，并非遗漏持续时间。阈值是起始基线，部署方应结合业务 SLO、流量与容量评审。

限流拒绝使用绝对 ops/s，因为 v5 没有“全部限流决策数”作为百分比的分母。池规则是耗尽风险代理：
没有 `pool.max` Gauge 时，不能声称它精确表示最大连接数耗尽。

## 一致性验证

在仓库根目录执行：

```bash
# 无外部依赖：JSON.parse、v5 目录解析、指标/标签白名单、panel 布局和告警必需字段
node scripts/verify-dashboard.js

# 完整验证：再由 promtool 解析告警 YAML、全部 26 条看板 PromQL，并执行样本测试
node scripts/verify-dashboard.js --promtool /path/to/promtool
```

也可用环境变量 `PROMTOOL` 指定可执行文件。Node 校验会逐一提取看板和告警里的
`easyredis_*` 指标，确认它属于 v5 的 Timer/Counter/FunctionCounter/Gauge 导出形态，并检查每个 matcher 标签是否在该
指标的白名单内；同时检查 `by/without/on` 聚合标签、instance 变量过滤、panel ID 与网格重叠。
若本机安装了 `js-yaml` 或 `yaml`，脚本会额外用它解析 YAML；否则完整 YAML 语法由 promtool 校验。

样本测试包含两组 1 分钟间隔序列：一组使 11 条告警表达式全部有触发样本，另一组使它们全部为空；
期望样本同时核对聚合标签与数值。`--promtool` 还会把 26 条看板查询临时生成为 recording rules 做
纯语法检查，不要求启动 Prometheus 或 Grafana。

本次基础校验结果：**通过**。27 个 panel、26 条看板查询、11 条告警；引用的 22 个 Prometheus
导出指标全部存在，未知指标与越权标签均为 0。完整 promtool 结果见下方验证记录。

## 覆盖边界

meter-catalog v5 没有以下专用 meter，因此本交付不会编造相应查询或告警：

- 连接失败/重连的独立 Counter：当前使用命令失败率作为连接/命令路径代理，注解明确其还包含超时、ACL
  与其他命令失败。
- 锁获取、等待、丢失、超时：通用 `script:evalsha` / `script:eval` 同时承载非锁脚本，不能据此判断锁健康。
- 背压拒绝与准入超时：普通命令失败包含其他原因，`inflight/waiting/queued.bytes` 是水位而非事件计数。

这些缺口需要先把专用指标加入运行时与 meter catalog，再补真实 panel 和告警。
