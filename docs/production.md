# 企业生产运行手册

本文把 easy-redis 的上线、容量、停机、凭据轮换、异常处置和回滚组织为可签收的生产流程。执行前同时阅读[部署与运行指南](deployment.md)、[配置参考](config.md)、[安全配置](security.md)和[告警 Runbook](observability/runbook.md)；容量、升级与回滚的设计约束见[设计基线 §14.6～14.7](design.md)。

> **当前验收状态：GA 仍未签收、未发布。** 2026-12-31 经唯一项目所有者 David Wu 明确确认项目自始仅一名开发者，批准将预生产签收治理修订为**单人终责 + 显式风险接受放行**（见第 1 节）；机器硬门禁、不可变候选 commit、性能 5%、GPG/签名 staging 与 Central Portal 手工发布均不放宽。当前候选 `2.0.0-RC22`（`1744e9e8a4dc3993465c2d0f33b07c836d777026`）CI、Nightly（`52917773115` attempt 2 16/16 PASS）、签名与 RC22 staging 均已通过，预生产技术补测与两处 live 模板修复见第 9～10 节；但 David Wu 批准的业务目标值与逐项单人复核/风险接受签名尚未落档，因此当前仍为 GA NO-GO。

## 1. 角色、门禁与证据纪律

每次发布按下列两种治理模式之一执行，采用哪种模式必须在变更登记中明示。本项目自 2026-12-31 起经所有者 `David Wu` 明确确认“项目从始至终只有一名开发者”并批准采用 **单人维护者模式**。

- **多人组织模式（原规则，供团队/组织参考）**：每次发布指定执行人 A、独立复核人 B、业务负责人和当晚应急决策人，A/B 不能是同一人；要求 A/B 双人复核与业务负责人签名。
- **单人维护者模式（本项目当前生效模式，2026-12-31 所有者批准）**：执行人 A、复核确认人、业务负责人和当晚应急决策人统一由 `David Wu` 一人承担终责；不伪称存在第二位独立复核人。第 2 节 `A / B` 签名列在单人模式下格式为 `David Wu（单人复核确认，YYYY-MM-DD）`（若业务目标批准与风险接受均已登记），第 8 节签名列格式为 `David Wu（单人终责确认，YYYY-MM-DD）`。
- **诚实记录底线（两种模式均不可豁免）**：未填写实测值、原始证据时，技术状态只能写「未执行」「阻塞」「未通过」（或按原条件判定的「部分闭环」）。签字放行绝不把未执行子项改写为已执行通过；第 2 节和第 8 节的原始技术状态列保留原记录，仅按下方规则追加固定后缀。
- **显式风险接受与有条件放行（仅单人维护者模式适用）**：对于核心风险已有实测证据、但因缺少外部生产条件或未部署组件而未执行的剩余子项，允许所有者以显式风险接受方式放行，前提是在文档新增的第 12 节《单人模式放行与风险接受登记表》逐项登记：①放行编号（`RA-xx`）与对应 GO/门禁编号；②未执行子项的精确事实；③风险评估；④补偿监控与应急措施；⑤关联的第 7.1 节回滚触发器；⑥接受人实名 `David Wu`、日期和复查条件。登记完成后，对应 GO 行第 4 列状态文本仅在末尾追加固定后缀 `；已附风险接受放行（见第 12 节）`，其余原文一字不改。
- **不可风险接受的外部硬门禁**：同一不可变候选 commit 上的 required CI、正式性能 5% 门禁、Nightly 安全/兼容门禁、SBOM/许可证、GPG 签名与 Central validated staging、不可变 Tag 规则以及 Central Portal 人工点击 Publish 均不可通过风险接受豁免。
- **`changeId` 规则**：多人模式沿用外部变更工单号；单人模式不强制外部 ITSM 工单，允许使用「治理/签收文档 PR 号 + merge commit + GA tag + 本地审计登记号」的组合作为可审计变更记录。

所有验收共用以下 evidence 头部，原始文件放在受控、只读且有保留期限的位置；Secret、完整连接 URI、业务 value 和未评估的原始 key 不得进入证据。

| evidence 字段 | 填写内容 |
| --- | --- |
| `changeId` / `releaseId` | 变更单与发布单号 |
| `environment` | 预生产/生产、地域、集群、namespace、Redis 逻辑实例 |
| `artifactDigest` | 不可变镜像 digest、easy-redis 与序列化模块版本 |
| `runtimeBaseline` | OS、JDK、Spring Boot、Lettuce、Netty、Redis 精确版本和拓扑 |
| `configDigest` | 脱敏后的完整生效配置及 Kubernetes/部署模板摘要；另记 Secret 名称与版本，不记秘密值 |
| `execution` | 执行命令或演练脚本版本、runId、UTC 起止时间、执行人 |
| `acceptance` | 预先约定的阈值、实际观测值、通过/失败判定及偏差说明 |
| `rawEvidence` | 原始日志、JUnit/Prometheus/Alertmanager 导出、压测报告、恢复校验、事件时间线的只读 URI 与 sha256 |
| `review` | 按第 1 节治理模式填写：多人模式为执行/复核 A、独立复核人 B、业务负责人的实名和 UTC 签名时间；单人模式为 `David Wu` 单人复核确认实名与日期，并引用第 12 节放行/风险接受登记编号 |

## 2. 上线前逐项 Checklist

执行顺序不能替代各项独立验收。配置冻结后发生任何镜像、配置、Secret 引用、Redis 拓扑或证书变化，必须更新摘要并重跑受影响项目。

| ID | 执行动作与通过条件 | 必须附带的 evidence | 状态 | A / B |
| --- | --- | --- | --- | --- |
| GO-01 | 固定镜像 digest、依赖和序列化器；验证签名、SBOM、来源与可复现构建，漏洞扫描失败或风险未获正式接受时阻断。入口见[发布说明](release.md)与[构建验收](build.md)。 | 制品/SBOM 摘要、签名与扫描报告、风险接受单 | 部分闭环（RC22 候选 CI、78/132 OpenPGP 验签、Central validated staging、Nightly `52917773115` attempt 2 可复现/SBOM/Trivy 全过）；生产晋升、风险接受单与运行时依赖冻结核对未闭环 | 待签 / 待签 |
| GO-02 | 核对目标 OS/JDK/Boot/Lettuce/Netty/Redis 组合和实际 Standalone、MasterReplica、Sentinel 或 Cluster 拓扑；不得把其他单元格或“理论支持”外推为本组合通过。 | 版本清单、目标拓扑导出、对应测试报告 | 部分闭环（Nightly JDK 8/17/21/25、Redis 5/6/7/8 四拓扑/ACL/Lua、Boot 2/3/4、lettuce 兼容矩阵全 PASS；预生产 Standalone/Sentinel HA/Cluster 可达）；生产精确版本组合冻结审批与 MasterReplica 预生产未闭环 | 待签 / 待签 |
| GO-03 | 冻结完整 `easy.redis.*` 与 `management.*` 生效配置，检查命名实例不继承顶层值；冻结 `key-prefix`、`channel-prefix`、serializer、模式、ACL 和降级策略。只把[配置热更新白名单](config.md)中的字段标为可热改。 | 脱敏配置 diff、摘要、Secret/证书版本、冻结审批 | 部分闭环（顶层 `command-timeout=4500ms` 仅改 `default` 不改 `aux`、非白名单 `ER-CFG-014` 拒绝、非法 duration 回滚、恢复后 `PT3S` 已实测；脱敏配置摘要 `91dbc3b5…887cdc`）；生产冻结基线逐项对照与冻结审批 `changeId` 未闭环 | 待签 / 待签 |
| GO-04 | 按第 3 节完成目标流量、尾延迟、故障余量和全资源容量工作表；在目标环境实测并得到合格单 Pod，不能只引用默认上限或历史 soak。 | 容量工作表、原始压测与监控导出、计算表 | 未闭环（仅技术容量观测：16/32 并发短连接 83.2/84.9 rps 全 200，P99 361.27/221.7ms，瓶颈为 curl 短连接与 app CPU limit=1）；业务 `peakOps`/读写比/SLO/容量工作表与超水位拒绝未执行 | 待签 / 待签 |
| GO-05 | 按[最小 ACL/TLS 清单](security.md)验证数据面、Sentinel、monitor-only 分权及越权拒绝；生产保持 `tls.verify-peer=true`，实际验证信任链、SAN/主机名和负向用例。保留 TLS 字段不得冒充 mTLS 或信任库接线，Sentinel 控制面 TLS 单独确认。 | ACL 导出（脱敏）、允许/拒绝用例、TLS 正反向握手与证书轮换记录 | 部分闭环（`drill-app` CONFIG/KEYS/ACL 均 NOPERM 且限键空间、6380 带 CA PONG/无 CA 失败/明文 reset、NP 本 namespace 6379 通与 9999 及跨 namespace 拒已实测）；`monitor-ro` 正向越权、证书轮换与 Sentinel 控制面 26379 TLS 未闭环 | 待签 / 待签 |
| GO-06 | 将 `readinessState,easyRedis` 显式接入 readiness，逐个演练 critical/non-critical 实例的 UP、DEGRADED、DOWN、UNKNOWN；确认 DOWN/UNKNOWN 的 critical 实例返回 503，Redis 故障不进入 liveness。 | 探针配置、HTTP 响应、Endpoints 摘流时间线、重启计数 | 部分闭环（非关键 `aux` 宕机 readiness 200 DEGRADED/Endpoints 不变；关键 `default` 宕机两 Pod readiness 503 而 liveness 始终 200、Endpoints ready 2→0、恢复 2.4s/4.7s）；`UNKNOWN` 态未单独构造 | 待签 / 待签 |
| GO-07 | 按业务预算评审 `connect-timeout`、`command-timeout`、`pool.max-wait`、`capacity.pipeline-deadline`、`health-check.probe-timeout/cache-ttl` 和 `shutdown.drain-timeout`；验证超时后许可、连接和 UNKNOWN 行为，不把超时当撤销。 | 配置值及依据、慢命令/阻塞/在途断连报告、UNKNOWN 对账样例 | 部分闭环（16 并发阻塞在 `max-blocking-connections=8` 下 8×200、8×`ER-BP-002` 确定性拒绝非 UNKNOWN；15000ms 阻塞被 3s `command-timeout` 截断于 3.13s）；6 项超时参数业务审批与许可/连接/UNKNOWN 完全归还对账未闭环 | 待签 / 待签 |
| GO-08 | 导入并校验[指标目录](meter-catalog.md)对应的 Grafana/Prometheus 规则；确认 scrape、标签、时间窗、runbook 链接和值守路由。 | dashboard/rule 版本、promtool 输出、目标 Prometheus 查询结果 | 部分闭环（经所有者授权持久化修复预生产 NetworkPolicy 放行 API Server `172.20.0.2/32:6443` 与 `10.43.0.1/32:443` 后，`promtool check config`/`check rules` 均 exit 0、2 个 active target `health=up`、`up=1,1` 与 `count(easyredis_pool_active)=4`、11/11 规则 `health=ok` 且含 `runbook_url`、11/11 runbook 锚点在 `docs/observability/runbook.md` 存在；`EasyRedisRateLimitFailOpen` 在修复后配置下重新触发 firing 并经 Alertmanager 送达 webhook，早前亦收到 resolved POST；但 Grafana 未在预生产部署故 dashboard 导入未执行，`runbook_url` 为仓库相对路径 `docs/observability/runbook.md#...` 在外部 webhook 通知中缺绝对域名前缀；A/B 签收待签） | 待签 / 待签 |
| GO-09 | 从真实告警规则触发测试事件，经 Prometheus → Alertmanager → 实际值班渠道，验证触达、认领、升级、恢复和静默到期；只有规则进入 Firing 不算触达通过。 | alertname、指纹、路由/接收人、各阶段 UTC、认领与恢复截图或导出 | 部分闭环（修复 NP 临时放行期间，Prometheus 真实规则 → Alertmanager `oncall-webhook` → 预生产 webhook 收到 `EasyRedisRateLimitFailOpen` firing（07:27:40.58Z）与 **resolved**（07:32:38.78Z）及 `EasyRedisCommandResultUnknown` firing）；真实生产值班渠道、人工认领、升级、静默到期与恢复确认未执行 | 待签 / 待签 |
| GO-10 | 演练缓存回源/短时有界旧值、非关键功能关闭、入口限流和重试预算；确认回源容量，禁止对非幂等写或 UNKNOWN 自动重放，锁与幂等状态不走普通缓存降级。 | 降级开关版本、流量与回源曲线、恢复步骤、异常对账 | 部分闭环（入口限流 `rl:entry:default` 前 5 次 200 后 HTTP 429 `ER-RATE-001`、`aux` 宕机下 `FAIL_OPEN` 限流器 8/8 fail-open 执行、`cachePut`/`cacheGet` L1 命中与 invalidate 回源已实测）；有界旧值、冷启动压垮回源容量、缓存写 vs 失效与响应丢失重放保护未闭环 | 待签 / 待签 |
| GO-11 | 对目标 Redis 执行真实备份并恢复到隔离环境，验证 RDB/AOF、关键数据/TTL、组件元数据和客户端读写；实测 RPO/RTO，演练副本重建与持久化失败处置。 | 备份摘要与位置、恢复拓扑、校验报告、实测 RPO/RTO、清理记录 | 部分闭环（隔离 Pod 恢复备份包 RTO=0.912s、`dbsize=42`、TTL/集合类型一致、本次已确认写丢写 0（`appendfsync=everysec`）；`noeviction` OOM 拒绝写与 `stop-writes-on-bgsave-error yes` 非空 `save` 下只读 RDB 返回 `MISCONF` 拒写已实测）；业务 RPO/RTO 目标与生产副本重建未闭环 | 待签 / 待签 |
| GO-12 | 按第 4 节执行真实 Pod 驱逐和 SIGTERM，覆盖慢请求、阻塞命令、异步调用、SCAN、Pub/Sub 与锁；验证宽限预算、无资源泄漏，并登记未完成及 UNKNOWN。 | Pod UID、事件/信号时间线、drain 日志、线程/连接基线、对账单 | 部分闭环（`kubectl delete pod --grace-period=90` 后 Tomcat graceful shutdown 至完成 **15.731s**、close 连接前在途慢请求仍 4、Ready=False 先于退出、easy-redis `default`/`aux` 并行完成 `DRAIN`/`RELEASE_RESOURCES` 且 `drainedCleanly=true`）；异步/SCAN/PubSub/分布式锁在途覆盖、许可连接对账与 `UNKNOWN` 对账未闭环 | 待签 / 待签 |
| GO-13 | 按第 5 节分别演练数据、Sentinel 和 monitor-only 凭据轮换及失败回退；不得使用 refresh 热改密码。 | 新 Secret 版本、滚动清单、旧 context 退出证明、旧密码撤销及回退记录 | 部分闭环（隔离实例 `rotuser` 双密码并存 overlap 3.913s 内旧读新写互通、`<old` 撤销后旧密码 `WRONGPASS` 失败新密码正常；refresh 热改 `credentials.password` 被拒 `ER-CFG-014`）；生产数据面/Sentinel/monitor-only 三类凭据滚动与失败回退未闭环 | 待签 / 待签 |
| GO-14 | 用非空数据执行混合版本滚动升级，覆盖旧读旧、新读旧、旧读新、新读新及组件状态；静态 golden 不能替代真实跨 release 演练。 | 非空数据集摘要、版本矩阵、读写结果、事件与错误率 | **技术实测通过**（非空数据下 RC21↔RC22 各 10 个模块 jar 核验，9 项跨版本组件矩阵互通，滚动升级与 `rollout undo` 回滚各出现新旧并存窗口、Service 流量升级段 2067 读/172 写、回滚段 2081 读/174 写全部 0 失败、398 个已确认写键 0 丢失）；A/B 签收待签 | 待签 / 待签 |
| GO-15 | 按第 7 节演练二进制、配置、数据/schema 各自回滚路径，先验证旧读新写屏障，再完成锁、幂等和普通命令 UNKNOWN 对账。 | 触发阈值、回滚包/配置摘要、兼容证明、对账及恢复观测 | 部分闭环（跨版本 schema 写屏障实测：RC21 写 `v0-payload-1` → 迁移至版本 `1` → RC21 用 `expected=0` 写返回 HTTP 409 `schema-version-mismatch` 不污染记录，RC22 用 `expected=1` 成功；二进制回滚 `rollout undo` 与配置 `__REMOVE__` 回滚已测）；锁/幂等/普通命令 UNKNOWN 对账未闭环 | 待签 / 待签 |
| GO-16 | 核对网络策略、Cluster 公告地址、Sentinel 发现、DNS/NAT、跨节点反亲和、PDB、Redis 持久化/复制与 `maxmemory`；锁、幂等、限流、Bloom 和版本键按组件要求核验 `noeviction`。 | 网络与拓扑测试、PDB/调度记录、Redis INFO/CONFIG 脱敏导出 | 技术实测通过（经所有者授权将 `redis-ha` StatefulSet 序号 0 分支补入 `--masterauth "$REDIS_PASSWORD"` 滚动生效后，3 个 Pod 启动 `masterauth` 均匹配预期无需手工 `CONFIG SET`；删除当前 master（`WAIT 2` 应答 2）Sentinel 35.4s 切主且标记键保留、2 副本链路 `up`；专门以副本身份删除 `redis-ha-0` 后重建自动恢复 `master_link_status:up`（37.6s）无 `PSYNC NOAUTH`；另核实 6/6 Cluster 公告 IP 与 Pod IP 一致、Sentinel `ckquorum` 3 usable、DNS 解析正常、PDB `minAvailable=1`、跨节点反亲和、`maxmemory`/`noeviction`/AOF；注：修复落在 live 集群对象（预生产 YAML 不在本仓库跟踪），正式生产部署清单需同步；A/B 签收待签） | 待签 / 待签 |

## 3. 容量工作表

### 3.1 先固定业务负载与合格标准

在目标硬件、容器限制、JDK、TLS、serializer、Redis 版本和拓扑下，用真实或等价的命令混合、key 分布、payload 和故障场景压测。至少覆盖稳态、峰值、单 Pod/节点损失和恢复；记录置信区间、样本量与持续时间，不能只报告平均吞吐。

| 工作负载 | 目标命令及比例（合计 100%） | 并发/连接 | key 与 payload 分布 | p50 目标/实测 | p99 目标/实测 | p99.9 目标/实测 | 峰值 ops/s | 证据 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `<读路径>` | `<命令:%>` | `<填写>` | `<均值/p95/最大值、集合大小、热 key>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<URI>` |
| `<写路径>` | `<命令:%>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<URI>` |
| `<Pipeline>` | `<命令:%、批大小>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<URI>` |
| `<Pub/Sub、阻塞等>` | `<操作:%>` | `<填写>` | `<消息/阻塞时长>` | `<填写>` | `<填写>` | `<填写>` | `<填写>` | `<URI>` |

| 派生字段 | 填写与定义 |
| --- | --- |
| `peakOps` | 业务预测峰值与实测突发取较高者，单位 ops/s；包含重试、内部组件命令和故障恢复放大，标明统计窗口。 |
| `qualifiedSinglePodOps` | 单个 Pod 在目标混合负载下同时满足 p50/p99/p99.9、错误/UNKNOWN 预算、CPU/RSS、队列和 Redis 服务端预算的最大实测 ops/s；多场景取最小值，不能用瞬时峰值。 |
| `targetUtilization` | `0～1` 的评审值，给 CPU、GC、突发和测量误差留余量；填写依据，不能事后为凑副本数调大。 |
| `pods` | `pods=ceil(peakOps/(qualifiedSinglePodOps*targetUtilization))`。 |
| `faultMargin` | 在上述结果之外增加。若要求损失 `L` 个 Pod 后仍满足同一目标，最终副本数至少为 `pods + L`，并复算剩余 Pod 的利用率、连接、Redis 与回源容量；节点/AZ 故障按实际分布另行演练。 |

**`capacity.*` 的默认值是防止无界资源的安全上界，不是吞吐、RSS、SLA、RTO/RPO 承诺。** 仓库性能/soak 报告只是工具和回归基线，不能填入 `qualifiedSinglePodOps`。任何扩容都需重新核算 Redis 与下游容量，不能只增加 Pod。

### 3.2 全资源核算

下表每行同时填写“单 Pod 峰值”“全副本总量”“实测水位/上限”“故障时水位”和证据。配置键及默认值以[配置参考 §2.4～2.5](config.md)为准。

| 资源 | 必算项目与判定 | 实测值 / 证据 |
| --- | --- | --- |
| in-flight / waiters / queued bytes | `max-in-flight`、`max-waiting-callers`、`max-queued-bytes` 与峰值排队时间、拒绝率；字节按实际序列化与排队开销实测，不只相加 value 长度。等待也计入调用尾延迟。 | `<填写>` |
| Pipeline / 事务 | 单批命令数/字节、`max-pipeline-connections`、`pipeline-deadline`、每批 fan-out 与 Redis 节点分布；Cluster 不承诺全局一次 RTT、原子性或跨 slot 回滚。 | `<填写>` |
| Pub/Sub | 发布速率、订阅者/监听器数、每监听器消息与全实例 queued bytes、分发线程、慢消费者、重订阅丢失窗口；容量耗尽时按实际背压信号和补偿处理，不能当作持久 MQ。 | `<填写>` |
| 阻塞与独占池 | `max-blocking-connections`、`pool.max-active/max-wait`、阻塞总 deadline、事务 direct-master 独立池和等待线程；禁止 `BLOCK 0` 无界等待。 | `<填写>` |
| 连接与 ClientResources | 普通复用、Pipeline、阻塞/事务、Pub/Sub、健康、monitor 及滚动 `maxSurge` 的连接总和；共享 I/O/computation 线程不是故障隔离，按进程全部逻辑实例合并核算。 | `<填写>` |
| JVM heap / direct / RSS | 业务对象、序列化缓冲、队列、Pipeline、Pub/Sub、Netty direct、线程栈、监控本地趋势、GC 峰值和容器 page cache；按容器实测 RSS 与 limit 留余量，不能从 heap 上限推导 RSS。 | `<填写>` |
| CPU / 网络 | 应用和 Redis 的 CPU/steal、GC 暂停、TLS/序列化成本、每方向吞吐、包速率、连接建立速率、NIC/带宽与重传；按节点/AZ 故障后的集中流量复算。 | `<填写>` |
| Redis 内存与 fork | `maxmemory`、数据与复制/客户端缓冲、碎片率、逐出、持久化/重写时 COW 的 fork 内存峰值和宿主机余量；`noeviction` 组件需按增长与记录保留期单独核算。 | `<填写>` |
| Redis 持久化与复制 | RDB/AOF 策略及磁盘 IOPS/空间、rewrite/fsync 尾延迟、副本数与复制积压/延迟、故障切换期间可能丢失的写入；异步复制不替代备份，也不提供零 RPO。 | `<填写>` |

## 4. SIGTERM 与 Kubernetes 优雅停机

### 4.1 终止宽限预算

应用按[部署指南 §3.2](deployment.md)配置 Web graceful shutdown、`spring.lifecycle.timeout-per-shutdown-phase` 和每实例 `shutdown.drain-timeout`。默认 `drain-timeout=30s`、`0` 不等待；Boot 对每个 Redis 实例等待 drain 加固定 5 秒余量，超时仍会继续关闭。

用目标环境实测制定预算，而不是照抄示例的 90 秒：

```text
terminationGracePeriodSeconds
  >= endpoint 摘流传播 + Web drain
   + 各 Redis 实例 drain/固定余量的实际生命周期耗时
   + listener/长生命周期资源退出 + 共享 ClientResources 关闭 + 安全余量
spring.lifecycle.timeout-per-shutdown-phase >= 对应阶段的最坏已验收耗时
```

逐实例串行生命周期应以实测时间线验证；若保守按 `Σ(drain-timeout + 5s)` 预留，不能反过来把它当成一定串行完成的 SLA。慢请求、阻塞命令、异步任务、SCAN、锁和 Pub/Sub 都纳入最长样本。超时强制 kill、drain 到期或旧代到期都可能留下 `RESULT_UNKNOWN`，不得以“优雅停机”推断未执行。

### 4.2 执行步骤

1. **准备**：记录 Deployment revision、Pod UID、镜像/配置摘要、副本和 PDB；确认剩余容量、告警静默边界、当班人员和回滚包。制造受控慢请求、阻塞及异步流量，保存执行前线程、连接、in-flight、waiters 和 Pub/Sub 基线。
2. **滚动驱逐**：在预生产用真实 Deployment 滚动或 `kubectl -n <namespace> delete pod <pod> --grace-period=<已批预算>` 触发终止。节点维护按已审批的 `kubectl drain`/PDB 流程执行；不要仅用本地进程测试代替 Pod 驱逐。
3. **确认信号与摘流**：保存 kubelet/Pod 事件，确认主 Java 进程收到 SIGTERM、readiness 变 DOWN、Service Endpoints 摘除及传播耗时。readiness 摘流不等于已有请求立即停止。
4. **drain 与关闭**：确认 Web 停止接纳新工作，easy-redis 停止新准入并等待已准入工作；随后关闭阻塞/Pub/Sub/普通连接和共享资源。记录每个实例的实际 drain、固定余量、超时告警和旧 generation 退出。
5. **截止前核对**：在宽限期结束前观察 JVM 正常退出、替代 Pod ready、错误/UNKNOWN/容量指标和 Redis 连接回落。若发生 SIGKILL，标记 dirty shutdown，保留未完成调用清单并进入第 6 节对账。
6. **恢复与签收**：恢复流量后比较 p50/p99/p99.9、错误率、锁 LOST、订阅中断、线程/连接与基线；A/B 复核原始时间线后才关闭 GO-12/GO-14。

## 5. 凭据轮换

### 5.1 当前不可绕过的限制

`credentials.password` **不在 `HotUpdatePolicy` 白名单**。Boot refresh 统一入口先对完整候选配置做 default-deny 比较；即使 `easy.redis.refresh.generation-enabled=true`，密码变化也会在调用 refresher、建立候选 client 之前以 `EasyRedisConfigurationException` 拒绝（配置错误码 `ER-CFG-014`），并保留当前快照。因此：

- 不得把底层 generation 路由能力描述为已经接通的热密码轮换；本轮生产流程使用新 Secret 版本和**受控滚动重启**。
- `sentinel-password` 与数据密码独立，monitor-only 数据和 Sentinel 监控凭据也各自独立；monitor 不会回退业务账号。
- 旧密码撤销后，任何回退到旧 Secret/context 的动作都必须重新签发并部署有效凭据，不能假定旧密码自动恢复。

### 5.2 Redis 6+ 数据面：双密码重叠窗口

密码通过受控 ACL 管理通道提交，下面只表达 ACL 语义；不要把真实密码写进 shell 历史、工单或日志。

1. 盘点该逻辑实例全部数据节点、业务用户和依赖方，冻结其他变更，记录当前 Secret 版本、所有 Pod/context 与回退窗口。
2. 为同一 ACL 用户**追加**新密码，保留旧密码：`ACL SETUSER <用户> ><新密码>`。分别用新、旧凭据做正向认证，并复测最小权限；这不是修改 easy-redis 热配置。
3. 发布只引用新 Secret 版本的不可变部署，受控滚动重启所有业务 context；保留旧密码期间处理失败回滚，观察认证失败、readiness、UNKNOWN 和连接数。
4. 列出全部 Deployment、Job、额外 `maxSurge`、手工进程和其他调用方，确认旧 context 已退出且没有旧 Secret 引用；generation 指标存在时还要检查 retiring/lease，但不能因此省略实际进程盘点。
5. 独立复核后撤销旧密码：`ACL SETUSER <用户> <old_password`（`old_password` 前的 `<` 是 ACL 的删除密码操作符，不是占位符括号）。验证旧密码失败、新密码成功、所有实例持续健康，并保存 ACL 操作审计。
6. 若撤销后必须回退，签发第三份有效密码并重新走重叠窗口/滚动发布，不重新启用已撤销秘密。

### 5.3 Redis 5、Sentinel 与 monitor-only

- **Redis 5 `requirepass` 没有双密码窗口，不承诺零停机。** 在批准的维护窗内协调服务端密码、应用 Secret 和滚动/切换；必要时先摘流或写冻结，实测认证中断与恢复，并对切换期写命令做 UNKNOWN 对账。不得套用 Redis 6+ ACL 步骤。
- **Sentinel**：单独轮换 `sentinel-password` 对应的服务端凭据，逐台验证所有 Sentinel 与客户端恢复。当前没有公共 `sentinel-username`，也不能假定 Sentinel 控制面支持数据用户的双密码流程；无重叠能力时使用维护窗。数据面和 Sentinel 的变更证据分开保存。
- **monitor-only**：按第 5.2 节对 Redis 6+ 独立监控用户轮换数据面凭据；Sentinel 监控另用其独立凭据和维护流程。滚动重启 monitor 后验证 401/403、采集恢复和 last-good/STALE，不使用业务密码兜底。
- TLS 证书/信任库轮换不属于密码热更新；按[安全边界](security.md)单独验证连接重建和 Sentinel 控制面，未验收的 mTLS/PEM 保留字段不得进入本流程。

## 6. 异常升级与健康处置

先按[告警 Runbook](observability/runbook.md)的具体条目取证和止血，本节只规定升级边界，不重复整篇排查命令。

| 信号 | 立即动作 | 恢复/升级条件 |
| --- | --- | --- |
| `RESULT_UNKNOWN`、超时或在途断连 | 视为可能已执行，冻结该业务键的盲目重放；登记 instance/command/UTC/业务唯一标识，读取权威状态并对账。普通写按业务幂等/唯一约束处理；`IdempotencyUnknownException` 与 `EXPIRED_UNKNOWN` 严格走[人工对账](observability/runbook.md)。 | 每一笔已归为成功、明确未执行或人工补偿后才关闭。持续出现或伴随失败率升高立即升级为 critical，不靠重试清零。 |
| 容量拒绝、waiters/queued bytes 增长 | 区分发送前拒绝与 UNKNOWN；对上游限流、停止重试风暴，检查 in-flight、延迟、RSS 与下游。可凭容量证据扩容或受审调整上限，不得关闭背压或无界加队列。 | 等待者/字节回落、尾延迟恢复且无内存/回源风险；持续饱和进入容量事件。meter catalog v5 没有专用背压拒绝 Counter，不得伪造拒绝率。 |
| readiness `DOWN` / `UNKNOWN` | critical 实例应返回 503 并摘流；检查探活超时、网络、配置物化及 Redis，不通过改 liveness 或重启风暴掩盖。保留 DOWN 现场。 | 探活和业务命令均恢复、Endpoints 稳定后接流；反复抖动按服务故障升级。 |
| readiness `DEGRADED` | 默认仍可 HTTP 200，但不能视为健康；定位 read-preference 目标、部分连接或非 critical 实例失败，评估是否人工摘流。 | 根因消失且业务 SLO 恢复；不得只关闭健康告警。 |
| 锁 `LOST`、停机/换代导致资源失效 | 旧会话立即停止受保护写，下游必须校验 fencing；重新获取全新会话。旧 SCAN 游标/WorkToken 不跨代复用。 | 核对临界区副作用与 fencing 后恢复。需要跨故障强互斥时切换资源侧一致性强保障，不宣称 RedLock。 |
| Pub/Sub 重订阅失败或消息积压 | 标记丢失窗口，从可重放来源补偿或按业务策略降级；限制慢消费者。 | 订阅、发布 subscriber 数和补偿完成；重订阅 success 不能证明零丢失。 |
| p99、慢命令、失败率升高 | 对照慢日志、容量、GC、CPU/网络、Redis fork/持久化/慢日志；必要时摘流、限流、回源或切换健康拓扑。 | 达到预先定义的稳定观察窗；具体动作转对应 Runbook 条目。 |

## 7. 回滚触发器与四类回滚

### 7.1 发布前量化触发器

下表阈值由业务和 SLO 负责人在发布前填写，不能事故后临时降低标准。任一触发即停止继续扩量，由应急负责人决定止血或回滚。

| 触发器 | 本次阈值/观察窗 | 数据源与证据 | 决策人 |
| --- | --- | --- | --- |
| 用户错误率、p99/p99.9 或可用性 SLO | `<填写>` | `<Prometheus/业务监控 URI>` | `<填写>` |
| `RESULT_UNKNOWN`、非幂等写或数据不一致 | `<填写；高危写可设为任一笔>` | `<UNKNOWN 工单与对账 URI>` | `<填写>` |
| readiness 持续 DOWN、滚动副本不可用或 PDB 被破坏 | `<填写>` | `<Kubernetes 事件 URI>` | `<填写>` |
| RSS/direct/CPU、容量拒绝、Redis maxmemory/fork/复制风险 | `<填写>` | `<容量与 Redis 证据 URI>` | `<填写>` |
| ACL/TLS/认证越权或供应链完整性失败 | `<填写；通常立即阻断>` | `<安全事件 URI>` | `<填写>` |
| 旧读新写失败、组件元数据/格式损坏 | `<填写；通常立即阻断>` | `<混合版本读写报告>` | `<填写>` |

### 7.2 不混用四种回滚

| 类型 | 可以恢复什么 | 必须先证明/不能假定什么 |
| --- | --- | --- |
| 二进制回滚 | 回到旧镜像 digest、旧客户端和应用代码。 | 旧二进制必须能读取当前配置、 Secret 和**已经写入的非空数据/组件状态**；不能只测空库启动。旧 Secret 已撤销时先重新签发。 |
| 配置回滚 | 恢复上一份完整、不可变、脱敏可校验的配置。 | default-deny 字段需重启；generation 回滚只替换客户端配置代次，**不等于应用二进制、数据或 schema 回滚**。Pub/Sub/SCAN/锁仍可能中断或失效。 |
| 数据回滚 | 从备份、独立 namespace、双写/对账结果恢复业务数据。 | 明确恢复点和后续权威写处理；覆盖备份之后的写会扩大实际 RPO，先摘流/写冻结并保留现场。Redis 异步复制不是可随时回退的备份。 |
| schema/序列化回滚 | 回到旧 envelope、组件 metadata 或 key 协议。 | 若旧版不能读新格式，先完成降格式迁移或启用回滚屏障；`key-prefix`/serializer 不可热切。静态 v1 fixture 不证明旧 release 能读取新数据。 |

### 7.3 旧读新写屏障与执行顺序

滚动升级采用 expand/contract：先部署能读旧/新格式的读者，再开启新格式写入，全部旧读者退出后才 contract 移除旧格式。只要仍存在不能读新格式的旧版本，就禁止“直接改回旧镜像”。此时应停止新格式写入、保留新侧非空权威状态，使用独立新 namespace、经验证的降格式迁移或双读/双写对账建立屏障。具体迁移约束见[迁移指南](migration.md)。

1. 宣告事件并冻结无关变更；保存非空 Redis 数据、组件 metadata、配置/Secret 版本、告警和 UNKNOWN 清单。
2. 判断属于哪种回滚，检查旧读者与新写格式、Bloom/cache/幂等状态和 key 协议兼容性；不能证明兼容时先建立写屏障，不继续滚动。
3. 停止或限流新写入，完成必要的数据转换/恢复和业务对账；保留原始数据，禁止为“回到旧版”删除唯一新状态。
4. 按不可变 digest/配置摘要有序回滚，验证每批 readiness、真实读写和资源退出；避免旧新客户端同时无约束写同一状态。
5. 对锁执行 LOST/fencing 检查；对幂等记录按 owner/generation/fingerprint 对账；对所有普通命令 UNKNOWN 逐笔确认，不把回滚当撤销。
6. 在预定义的观察窗检查 SLO、UNKNOWN、容量、连接/线程和数据一致性，按第 1 节生效治理模式由复核确认人与业务负责人签收；若数据已前滚，记录不可回退点及后续 contract 条件。

## 8. 预生产签收与边界

[发布说明](release.md)中的 ER-500/501/502 等记录可支持版本、故障和 soak 基线；ER-511 的静态 golden 也不等于混合版本升级。以下五项必须在真实预生产另做，不得引用本地 Docker 结果直接打勾。

| 预生产门禁 | 最小真实场景 | 签收 evidence | 状态 | A / B / 业务或值守负责人 |
| --- | --- | --- | --- | --- |
| Alertmanager 触达 | 测试规则经实际 Alertmanager 路由到值班渠道，完成认领、升级、恢复和静默到期。 | 告警指纹、全链路 UTC、接收与认领记录、规则版本 | 未执行 | 待签 / 待签 / 待签 |
| Pod 驱逐 / SIGTERM | 带真实流量执行 Pod delete/节点驱逐，覆盖 drain 成功和超预算 dirty 路径。 | Pod UID、信号/摘流/drain/SIGKILL 时间线、UNKNOWN 与资源退出报告 | 未执行 | 待签 / 待签 / 待签 |
| 滚动升级与回滚 | 非空数据、旧新副本混合、真实配置/Secret 版本，验证兼容与回滚屏障。 | 双版本 digest、读写矩阵、事件时间线、数据与 UNKNOWN 对账 | 未执行 | 待签 / 待签 / 待签 |
| 容量 | 目标拓扑和容器限制下完成峰值、尾延迟、单 Pod 合格线、故障余量和容量拒绝恢复。 | 第 3 节完整工作表、原始压测/资源监控、计算与复核 | 未执行 | 待签 / 待签 / 待签 |
| 备份恢复 | 从实际备份恢复到隔离 Redis，客户端验证数据/TTL/组件状态，记录中断与恢复耗时。 | 备份/恢复摘要、校验差异、实测 RPO/RTO、业务确认 | 未执行 | 待签 / 待签 / 待签 |

最终验收结论：多人模式沿用原严格口径（删除备选项并写明）；**单人维护者模式**在不可豁免机器硬门禁全部通过、第 7.1 节业务目标与回滚阈值已由 `David Wu` 批准、且第 12 节放行与风险接受登记表覆盖全部未闭环子项并实名签字后，可写 **`有条件批准（单人终责 + 显式风险接受）`**，冒号后列明第 12 节放行编号清单与复查条件；未登记风险接受前仍保持未批准。

## 9. 2026-12-31 RC22 k3s 预生产证据登记（非签收）

以下登记只陈述已实际执行并可追溯的事实，不替代第 1 节要求的 A/B 与业务负责人签名，也不把部分证据外推为对应 GO 项通过。

| evidence 字段 | 实际记录 |
| --- | --- |
| `releaseId` / 候选 | `v2.0.0-RC22`；commit `1744e9e8a4dc3993465c2d0f33b07c836d777026`；Maven 坐标 `io.github.wrqtec:2.0.0-RC22` |
| CI 证据 | 无签名候选 run [`52893396623`](https://github.com/wrqtec/easy-redis/actions/runs/52893396623) attempt 3（19/19 success）；签名 release run [`52899506115`](https://github.com/wrqtec/easy-redis/actions/runs/52899506115) attempt 4（9/9 success，`autoPublish=false`）；Central deployment `81c822c9-97a8-4d72-9155-53c1560bb790` validated（未手工发布） |
| `environment` | 本机 Docker 上 3 节点 k3s `v1.31.4+k3s1`（`er-k3s-server1`/`agent1`/`agent2`），namespace `er-preprod`；含 Standalone、6 节点 Cluster、3 节点 HA + 3 Sentinel、aux Redis |
| `artifactDigest` / 镜像 | 预生产应用 jar 为 RC22（栈迹 `easy-redis-idempotency-2.0.0-RC22.jar`），容器镜像 digest `sha-65627a20f89ed88fce30ab762f903d0a7da106e0ac4b02b0ab26671ff8cb3ae5`；Deployment 的镜像 tag 标签字符串仍显示历史 `2.0.0-rc21` 命名，告警标签 `release="2.0.0-RC21"` 亦来自未改名的部署标签，判定版本以 jar 与部署内容为准，此处显式披露不混同 |
| 容器资源与调度 | `er-preprod` limits `cpu=1, memory=640Mi`、requests `cpu=100m, memory=256Mi`；`requiredDuringSchedulingIgnoredDuringExecution` podAntiAffinity（按 hostname）；PDB `er-preprod-pdb` `minAvailable=1`；NetworkPolicy `er-preprod-default-isolation` 存在 |
| 已验证功能 smoke | KV、锁获取、限流放行、Bloom、缓存读写、Pipeline 8/8、SCAN 会话归零、Pub/Sub 4 订阅者收到消息、aux 读写、Actuator health UP、回滚后 `/api/schema/state` 为 `{"schemaVersion":"1","record":"v1-restored-after-rollback"}` |
| ER-544 指标与规则（GO-08 部分） | `/actuator/prometheus` 导出 637 行 `easyredis_*`（17 个指标 family）；Prometheus `/api/v1/rules` 共 4 groups / 11 rules，11/11 `health="ok"`；抓取时 Prometheus 与 Alertmanager active alerts 为空（仅代表恢复后快照，非新触发证明）。Promtool 本地复验与 runbook 链接逐条评审未在本轮单独导出 |
| GO-09 触达部分证据 | Alertmanager 已把真实规则告警路由到 webhook receiver：导出 `/tmp/rdata/webhooks.jsonl` 含 `EasyRedisRateLimitFailOpen`（指纹 `93c6e7c4b5f9e27e`）于 `2026-12-31T05:59:08Z` 起 firing、`2026-12-31T06:04:23Z` resolved（另有自检测试告警 firing/resolved）。人工认领、升级、静默到期与实际值班渠道确认未执行 |
| GO-05 ACL 部分证据 | 同一 `drill-app` 身份：`SET` 返回 OK、`INCR` 返回整数、`CONFIG GET maxmemory` 返回 `NOPERM User drill-app has no permissions to run the 'config\|get' command` |
| 原始 smoke 偏差与修正（未掩盖） | 首轮 `/api/idem?fp=fp-final` 返回 `[ER-IDEM-001]`（测试指纹非 64 位小写十六进制，属 RC22 正确拒绝非法输入）；改用 64 位十六进制后首次 `acquired=true`、重放 `acquired=false`（`SUCCESS_WITHOUT_RESULT`）。首轮 `/api/acl/denied-command` 返回 `denied=false`，因为该 drill 方法执行的是 ACL 已授权的 `INCR`，改用 `CONFIG GET` 后越权拒绝成立。原始 `api-smoke.jsonl` 原样保留，修正说明见 `smoke-corrections.txt` |
| 未闭环项 | GO-04 目标容量工作表、GO-06 完整 DEGRADED/UNKNOWN 503 与 liveness 分离矩阵、GO-07 超时/在途断连 UNKNOWN 对账全量、GO-10 回源降级预算、GO-11 备份恢复与实测 RPO/RTO、GO-12 带慢/阻塞/SCAN/Pub/Sub 的 Pod 驱逐 SIGTERM 完整时间线、GO-13 数据/Sentinel/monitor-only 凭据轮换、GO-16 Redis `maxmemory-policy=noeviction` 等 CONFIG 脱敏导出（本轮 `redis-0` 环境变量取密码认证失败，未绕过） |
| `rawEvidence` 位置与摘要 | 本机受控目录 `logs/preprod-rc22-20261231T062901Z/`（按仓库约定不提交 git；含 `SHA256SUMS` 32 项清单，其中 `environment.properties`、`api-smoke.jsonl`、`smoke-corrections.txt`、`prometheus-rules.json`、`alert-webhooks.jsonl`、`candidate-run.json`、`release-run.json`、`rc22-signed-job-163795781302.log` 等可直接复核）。`logs/k3s-rc22.kubeconfig` 为本机临时凭据，用户删除 k3s 容器后失效，不得提交 |
| `review` | 执行记录由自动化助手整理；执行人 A（具名）、独立复核人 B（具名且独立于 A）、业务负责人签名：**待签 / 待签 / 待签**。按第 1 节规则，本节任何条目均不构成 GO 关闭或 GA 批准 |


## 10. 2026-12-31 GO-01～GO-16 技术补测登记（非签收）

> 本节是第 9 节之后的第二轮补测登记。原始证据保留在本机工作区 `logs/go-drills-rc22/`（按规则未提交 Git），索引与逐项对照见 `logs/go-drills-rc22/GO-TECHNICAL-SUMMARY.md`，49 个归档文件的 `SHA256SUMS` 自身摘要为 `sha256:bf38a50d9a53fe3b68feb7f14ef605664f532d04a534a881fb99d1c88cb694d0`。`changeId` 仍为未分配（非正式变更单演练）；`artifactDigest` 对应 app 镜像 `sha-65627a20f89ed88fce30ab762f903d0a7da106e0ac4b02b0ab26671ff8cb3ae5`（`2.0.0-RC22` 内容）；`review` 执行人 A / 复核人 B / 业务负责人均为 **待签**，本节不构成任何 GA 放行或风险接受。

### 10.1 同 commit Nightly 门禁补验

- 在 `1744e9e8a4dc3993465c2d0f33b07c836d777026`（tag `v2.0.0-RC22`）手动 dispatch 的 Nightly run `52917773115`：attempt 1 除 `Real fault injection and recovery matrix` 因 Maven Central 返回 **HTTP 429** 下载 `netty-bom:4.1.137.Final` / `junit-bom:5.12.2` / `testcontainers-bom:1.21.4` 失败外全部通过（该 job 未执行任何测试断言，`summary.tsv` 为 `maven-exit`）。此前 master Nightly 的 `HEAD^`（`fetch-depth: 1`）与 `.reproducible-build` `include-hidden-files: false` 失败在本 commit 均已通过。run 结束后按规则调 `rerun-failed-jobs`，attempt 2 共 **16/16 job `success`**（含故障矩阵 rerun job `163834619297`、Same-source double build、SBOM/Trivy、JDK 8/17/21/25、Redis 5/6/7/8 与 Boot 2/3/4 全 PASS）。

### 10.2 本轮新增实测事实与偏差披露

1. **GO-03 配置热刷新与幂等**：顶层 `easy.redis.command-timeout=4500ms` 仅改 `default`（`PT3S→PT4.5S`）不改 `aux`（保持 `PT3S`），`__REMOVE__` 后恢复 `PT3S`；非白名单 `keyPrefix` 与 `credentials.password` 报 `[ER-CFG-014]` 拒绝且快照不变；非 duration 值 `not-a-duration` 抛 `org.springframework.boot.context.properties.bind.BindException` 且 `changed=false`。脱敏后最终生效配置规范化 JSON 摘要 SHA-256 为 `91dbc3b5a0ffa9d30b784629b4de0b51fcc619b220abe57c64e6cb14ef887cdc`。幂等补充：同 key 不同 fp 返回 HTTP 500 `IdempotencyConflictException [ER-IDEM-002]`；首个请求处理中并发重复返回 `state:PROCESSING`，完成后为 `SUCCESS_WITHOUT_RESULT`。
2. **GO-06/10 辅实例与关键实例故障**：`redis-aux` Deployment 缩至 0 约 1.52s 内 `aux=DOWN`、`erStatus=DEGRADED`，readiness HTTP 200、liveness 200、Service Endpoints 不变；`aux` 故障期间 `FAIL_OPEN` 限流器 8/8 执行，恢复 `replicas=1` 后约 14s `aux` 回到 UP。主实例 `redis-0` StatefulSet 缩至 0 后两 Pod 于 t=1.44s/2.65s readiness 返回 **503 DOWN** 而 liveness 始终 **HTTP 200 UP**、Endpoints `ready` 变为 0（2 个 IP 转入 `notReadyAddresses`），Pod 未重启；恢复后约 2.4s/4.7s 回 200，Endpoints `ready` 回到 2，故障前 marker 键保留（AOF 生效）。
3. **GO-12 SIGTERM 驱逐**：删除其中一个 app Pod（`--grace-period=90`）后，Tomcat 日志 `Commencing graceful shutdown`（06:54:49.228Z）到 `Graceful shutdown complete`（06:55:04.959Z）耗时 **15.731s**（该实例配置 `drainTimeout` 20s）；关闭连接前部分在途慢请求 `slowInFlight` 仍为 4，长 HTTP 请求在约 16s 处断开（`Remote end closed connection without response`）。Pod Ready 于约 17s 转 False，约 25s 从 API 消失，未观察到超宽限期 SIGKILL；easy-redis 关闭日志显示 `aux` 与 `default` 在两个 `ycle-shutdown-*` 线程**并行**执行至 `DONE`，各自 `drainedCleanly=true`。本机 Windows 宿主时钟与 k3s 节点时钟有约 60s 偏差，本时间线统一以容器日志与 K8s 时间戳为锚。
4. **GO-05 网络与 ACL 边界**：候选 `er-preprod-default-isolation` 仅允许本 namespace 到 6379/6380/26379/8080/8081/9090/9093/16379 及 kube-system 53 DNS；本 namespace 探针连目标 6379 PONG、9999 `Connection refused`，跨 namespace 探针连 Pod IP 与 ClusterIP 6379 均 `Connection refused`。`drill-app` 的 ACL 文件采用 `#hash`（无明文密码），键空间仅 8 个 pattern；`monitor-ro` 的密码哈希与 `default` 哈希均不对应集群现有 Secret 值，故 `monitor-ro` 未做正向越权测试；Sentinel 26379 为非 TLS（无密码连接返回 `NOAUTH`）。
5. **GO-07 阻塞与超时预算**：`max-blocking-connections=8` 下 16 个 `timeoutMs=1500` 的阻塞请求，8 个 HTTP 200（约 2.19s 返回空弹栈），8 个提前在约 1.84s 返回 HTTP 500，异常为 `BackpressureTimeoutException: [ER-BP-002] [instance=default] no blocking connection available within 1500 ms`（命令发出前容量拒绝，非 `UNKNOWN`）；`timeoutMs=15000` 时因 Lettuce 命令超时 `command-timeout=3s` 在约 3.13s 抛 `io.lettuce.core.RedisCommandTimeoutException`。结论：阻塞等待预算必须小于 `command-timeout`，或调大该实例命令超时并先过审批与门禁。
6. **GO-11 备份恢复与持久化拒绝写**：对 `redis-0` 数据目录流式打包后在隔离 Pod `go11-restore`（emptyDir、独立随机密码）恢复：总 RTO **0.912s**，`dbsize=42`，字符串/Hash/List/ZSet、TTL（600s 剩余 577s）、计数器（序号 60 == 最后确认写 60）一致，本次已确认写丢写为 0（`appendfsync=everysec` 最坏窗口 ≤1s，业务 RPO 目标未定）。隔离实例设 `maxmemory=1MB` + `noeviction` 后 5 次 300KB 写入均返回 `OOM command not allowed`；在只读 ConfigMap 挂 `/data` 且 `stop-writes-on-bgsave-error yes`、**非空 `save`**（`3600 1`）下，`BGSAVE` 失败后 `rdb_last_bgsave_status=err`，后续 `SET` 返回 `MISCONF` 拒绝写入而原值可读；若 `save ""` 关闭 RDB 保存点则 `MISCONF` 不触发（写仍返回 OK），因此 `save` 必须非空（`redis-0` 受 ACL 限制未能用 `CONFIG GET save` 直接核线上生效值，只能从文件确认未覆盖默认保存点且 `rdb_last_bgsave_status=ok`）。
7. **GO-14 混版与回滚**：临时 Deployment 从镜像提取 jar 核验旧环境为 10 个 `easy-redis-*-2.0.0-RC21.jar`、新环境为 10 个 `2.0.0-RC22.jar`。旧写新读、新写旧读、计数器、跨版本幂等（同 key+fp 第二次 `acquired:false`）、跨版本锁互斥、跨版本限流桶共享、Bloom 跨版本共享、缓存互通、pipeline 9 项全过。在真实 ClusterIP Service 上通过集群内客户端短连接打流，滚动升级（`RC21 → RC22`）和 `rollout undo`（`RC22 → RC21`）均观测到新旧 Pod 并存窗口，升级段 2067 读/172 写与回滚段 2081 读/174 写**全部 0 失败**，398 个已确认写入 live 键事后逐一核对 0 丢失。所有 `go14-*` 临时资源已清理。
8. **GO-15 schema 屏障**：在临时 RC21/RC22 Pod 上验证 `schemaWrite`：初始版本 `0` 下 RC21 写 `v0-payload-1` 成功，`schemaMigrate(to='1')` 后 RC21 再用 `expected='0'` 写返回 **HTTP 409** `{barrier:'schema-version-mismatch', written:false}` 且不污染记录，RC22 以 `expected='1'` 写成功。演练后已把主库 `schema:version` 恢复为 `'0'`、`schema:record` 恢复为空（`schema:version` 的 1h TTL 仍存在，到期后回到默认 `0`）。
9. **GO-04 容量观测非验收**：在集群内 sleeper Pod 用短连接 `curl` 打 `er-preprod` Service（每请求新 TCP 连接）：16 workers 14.73s 共 1226 请求（全 HTTP 200，83.2 rps，P50 59.36ms / P95 136.77ms / P99 361.27ms）；32 workers 14.84s 共 1260 请求（全 200，84.9 rps，P50 98.56ms / P95 193.79ms / P99 221.7ms）；两 app Pod 均分到流量，`slow` 与 `unknown` 增量为 0。该瓶颈在客户端 `curl` 进程/握手开销与 app CPU limit=1，**不是**有效峰值容量证明。

### 10.3 两项候选预生产配置/模板缺陷（GO-08、GO-16 判未通过的根因）

1. **GO-08 预生产 NetworkPolicy 阻断 Prometheus 抓取 K8s API**：App Pod 注解 `prometheus.io/scrape=true, prometheus.io/port=8080, prometheus.io/path=/actuator/prometheus` 已齐，Prometheus ServiceAccount `list pods` RBAC 为 `yes`，`promtool check config` SUCCESS、`check rules` 输出 `SUCCESS: 11 rules found`，11/11 规则均带 `runbook_url` 注解且 Alertmanager `status:"ready"`。但候选 NetworkPolicy egress 未放行 Kubernetes API：Prometheus 日志报 `failed to list *v1.Pod: Get "https://10.43.0.1:443/api/v1/namespaces/er-preprod/pods...": dial tcp 10.43.0.1:443: connect: connection refused`，导致 `activeTargets=[]`、指标查询 `up` 与 `count(easyredis_pool_active)` 均为空，规则在无序列输入下空转 `inactive`。进一步核实 k3s API Server Endpoints 为 `172.20.0.2:6443`，ClusterIP `10.43.0.1:443` 经 DNAT 后目的变为 `172.20.0.2:6443`：只临时放行 `10.43.0.1/32 TCP 443` 无效，临时放行 `172.20.0.2/32 TCP 6443` 后 `activeTargets` 变为 2 个且全部 `up=1`、`count(easyredis_pool_active)=4`。**演练后已把 NetworkPolicy 恢复为候选原样**，故按候选配置判定 GO-08 未通过。修复建议：在预生产 NP egress 中按 K8s 实际 post-DNAT API 地址与端口放行（或使用集群可达的 API 地址），并同步修正候选部署基线。
2. **GO-08/GO-09 端到端告警闭环实证（临时修复态）**：在上述临时放行期间，缩 `redis-aux` 为 0 并触发 `FAIL_OPEN` 限流，Prometheus 同时评估出 `EasyRedisRateLimitFailOpen` 和 `EasyRedisCommandResultUnknown`（critical，`command=script:evalsha`）并推送 Alertmanager。`oncall-webhook` 路由对应预生产接收 Pod `alert-receiver-7464795c6f-dlgwc` 实际收到：
   - `EasyRedisRateLimitFailOpen` firing（`07:27:40.58Z` 收到 POST）与 **`status:"resolved"`**（`07:32:38.78Z` 收到 POST）；
   - `EasyRedisCommandResultUnknown` firing（`07:27:39.675Z` 收到 POST，`startsAt=07:27:28.937Z`；因 `[10m]` 窗口在观测截止时仍 active，未宣称其 resolved）。
   该结果证明规则表达式、Alertmanager 路由与 webhook 通道本身可用；但接收端为预生产测试接收 Pod，未验证生产值班系统、人工认领、升级与静默到期（故 GO-09 仍为部分闭环）。
3. **GO-16 HA 故障切换后序号 0 副本断链（StatefulSet 模板缺陷）**：HA 三副本中删旧 master `redis-ha-0` 后，3 个 Sentinel `ckquorum` 为 `OK 3 usable Sentinels`，Sentinel 日志于 `07:16:26.479Z` 打出 `+switch-master mymaster 10.42.1.87 6379 10.42.2.98 6379`（新 master 为 `redis-ha-1`）。但重建后的 `redis-ha-0`（序号 0）持续报 `Unexpected reply to PSYNC from master: -NOAUTH Authentication required.` → `MASTER aborted replication`，`master_link_status:down`。根因：StatefulSet `redis-ha` 启动脚本对 hostname `redis-ha-0` 的分支未传 `--masterauth`，而 Sentinel 下发 `REPLICAOF` 只改角色不改 `masterauth`，故序号 0 重启/升主再降回副本时 `masterauth` 为空（序号 1/2 模板传了 `--masterauth`）。演练中执行运行时 `CONFIG SET masterauth` 后 6.2s 内 `master_link_status:up`、`connected_slaves:2`，**但持久化 StatefulSet 模板未改（Pod 再次重建会复现）**。另发现删旧 master 前刚 `SET` 成功但未经 `WAIT` 确认的标记键在新 master 上不存在（异步复制不保证 RPO=0），对应演练键已全部清理。

### 10.4 演练后现场状态与未完成事项

- 终态核验（见 `final-preprod-state-check.json`）：22/22 预生产 Pod `Running` 且容器全 Ready，`/api/health/instances` 为 `primary=UP, aux=UP`，readiness HTTP 200；`schema` 已复位 `version='0'`/`record=''`；HA 为 `redis-ha-1` 主 + 2 从且链路全 `up`（其中 `redis-ha-0` 依赖运行时 `masterauth`）；Redis Cluster 6/6 节点 `cluster_state:ok`、16384 槽全 `ok`（恢复过程中仅做 `CLUSTER MEET` 与非破坏性重连，未清空任何键）；NetworkPolicy 已恢复候选原样；本轮新增的临时 Pod/Deployment/Service 均已删除（既有基线 `go15-rb-*` 与 `alert-receiver-*` 未动）。
- 证据文件脱敏：所有 JSON/文本归档已扫描并替换全部集群 Redis Secret 中的密码值（`real_password_leaks_in_saved_files=[]`）；`users.acl`/`sentinel.conf` 明文片段未归档。
- **GA 前剩余硬阻断**（均未执行，不可代签）：① 修复候选预生产 NetworkPolicy 与 `redis-ha` StatefulSet 模板后重跑 GO-08、GO-16 并全量复核受影响项；② 补齐各 GO 行未闭环子项（业务 `peakOps`/SLO/RPO/RTO/超时预算输入、GO-04 容量证明与超水位拒绝、GO-05 monitor-ro 与证书轮换/Sentinel TLS 决策、GO-06 UNKNOWN 态、GO-07 预算审批与归还对账、GO-09 生产值班渠道认领/升级/静默、GO-10/12/13/15 剩余子项、GO-01/02 生产晋升与组合冻结）；③ 填写正式 `changeId` 与配置冻结审批 `changeId`，由执行人 A、独立复核人 B、业务负责人实名签收；④ GA `v2.0.0` 在不可变候选 `1744e9e8a4dc3993465c2d0f33b07c836d777026` 上走 `release.yml` 签名与 staging，最后由仓库所有者在 Central Portal 手工点 Publish。

### 10.5 预生产模板持久化修复后复测登记（2026-12-31，所有者已授权，非 A/B 签收）

- 授权与范围：所有者于 2026-12-31 通过选项确认“授权修两处模板并复测”。修复对象为预生产集群 `er-preprod` 中的 live 对象（这些预生产 YAML 未纳入本仓库 git 跟踪；**后续正式生产部署清单必须同步这两项修复**）：NetworkPolicy `er-preprod-default-isolation` 与 StatefulSet `redis-ha`。
- GO-08 NetworkPolicy 持久化修复与复测：在 `spec.egress` 追加 `172.20.0.2/32 TCP 6443`（K8s API Server DNAT 后地址，k3s `default/kubernetes` endpoints）与 `10.43.0.1/32 TCP 443`（API ClusterIP）后保持为候选配置不再回滚。复测 `promtool check config` 与 `check rules` 均 exit 0，`activeTargets` 为 2 个 app Pod 且 `health="up"`，`up` 值为 `1,1`、`count(easyredis_pool_active)=4`，11 条规则 `health="ok"`。`EasyRedisRateLimitFailOpen` 于 `2026-12-31T07:45:59Z` 重新进入 firing 并经 Alertmanager 送达 `alert-receiver` webhook（本次 firing 送达为 true，前一轮已验证 resolved POST 送达）。
- GO-08 仍未闭环项：预生产无 Grafana 实例，Grafana dashboard 导入未执行；`runbook_url` 在仓库配置中为相对路径 `docs/observability/runbook.md#<anchor>`（11/11 锚点均在仓库 `docs/observability/runbook.md` 存在），在 webhook 等外部通知渠道中无法直接跳转为绝对 URL。因此 GO-08 计为**部分闭环**，不改写为全量通过。
- GO-16 HA `masterauth` 模板持久化修复与复测：StatefulSet `redis-ha` 序号 0（`if [ "$REPLICAOF_OPT" = "redis-ha-0" ]`）分支补入 `--masterauth "$REDIS_PASSWORD"` 并完成滚动更新。之后全程未执行运行时 `CONFIG SET masterauth`：场景 A 删除当前 master 且 `WAIT 2 3000` 应答 `2`，约 35.4s 完成切主、标记键保留、2 个副本链路 `up`；场景 B 先确认 `redis-ha-0` 为副本（`slave`）再删除，重建后 `master_link_status:up` 在 37.6s 内自愈恢复、3 个 Pod `masterauth` 均匹配预期、已确认写标记保留（测试键均已清理）。
- 证据位置：`logs/go-drills-rc22/post-fix/`（独立子目录，不改写第 10 节根目录 49 文件清单），共 10 个文件生成 `SHA256SUMS`，其 SHA-256 为 `72c9dfc5fbcd61d7736c77d6e2f9d687ec692927d0a85e903f7ca3ab447d90c8`；根目录 `SHA256SUMS` 仍为 49 项 0 差异、哈希 `bf38a50d9a53fe3b68feb7f14ef605664f532d04a534a881fb99d1c88cb694d0`。修复后集群 22/22 Pod Running 且 Ready，app `primary=UP, aux=UP`。
- 本轮修复后严格口径更新为：16 项 GO 中 **2 项技术实测通过（GO-14、GO-16）**、**14 项部分闭环**、**0 项因候选配置未修而未通过**；但 **A/B 双人复核与业务签收仍 100% 为空、`changeId` 未分配、GA tag 未创建**，GA 保持 NO-GO。


## 12. 单人模式放行与风险接受登记表（规则模板，未登记项视为未放行）

> 本节为 2026-12-31 治理规则修订预留的标准登记结构。表格为空时代表**尚无任何 GA 放行或风险接受生效**，不得把空表解释为默认放行。第 2 节与第 8 节的历史技术状态列保持原始实测记录，本表负责记录“由谁基于哪套已批准业务目标、对哪些未闭环子项做了显式风险接受”。

### 12.1 已批准的业务目标与回滚阈值依据（未批准前留空）

| 项目 | 批准值 | 批准人与日期 | 依据 / 原始证据位置 |
| --- | --- | --- | --- |
| （待所有者批准业务目标后逐项填写） | — | — | — |

### 12.2 逐项放行与风险接受登记（`RA-xx`）

| 放行编号 | 对应 GO / 门禁 | 未执行或未闭环子项（原文事实） | 风险评估 | 补偿监控与应急措施 | 关联第 7.1 节回滚触发器 | 接受人实名与日期 | 复查条件 / 有效期 |
| --- | --- | --- | --- | --- | --- | --- | --- |
| （待逐项填写；无条目即未放行） | — | — | — | — | — | — | — |
