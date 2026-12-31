# 企业生产运行手册

本文把 easy-redis 的上线、容量、停机、凭据轮换、异常处置和回滚组织为可签收的生产流程。执行前同时阅读[部署与运行指南](deployment.md)、[配置参考](config.md)、[安全配置](security.md)和[告警 Runbook](observability/runbook.md)；容量、升级与回滚的设计约束见[设计基线 §14.6～14.7](design.md)。

> **验收状态：GA 仍未验收、未签收。** 下文模板不因单次 CI 或 smoke 通过而视为关闭。2026-12-31 候选 `2.0.0-RC22`（`1744e9e8a4dc3993465c2d0f33b07c836d777026`）在本机 3 节点 k3s 预生产恢复后补录了部分技术证据（见文末“2026-12-31 RC22 k3s 预生产证据登记”），但**执行人 A、独立复核人 B、业务负责人均尚未签收**，GO-04（目标容量）、GO-11（备份恢复 RPO/RTO）、GO-12（完整 SIGTERM drain 时间线）、GO-13（凭据轮换）等仍无闭环证据。2026-12-31 的 [RC 评审](release-readiness.md) 对 GA 仍为 NO-GO。

## 1. 角色、门禁与证据纪律

每次发布指定执行人 A、独立复核人 B、业务负责人和当班应急负责人；A/B 不得是同一人。未填写实测值、原始证据或任一方签名时，状态只能是“未执行”“阻塞”或“未通过”，不能写“默认通过”。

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
| `review` | A/B 姓名、独立复核意见、UTC 签名时间；失败项关联整改单 |

## 2. 上线前逐项 Checklist

执行顺序不能替代各项独立验收。配置冻结后发生任何镜像、配置、Secret 引用、Redis 拓扑或证书变化，必须更新摘要并重跑受影响项目。

| ID | 执行动作与通过条件 | 必须附带的 evidence | 状态 | A / B |
| --- | --- | --- | --- | --- |
| GO-01 | 固定镜像 digest、依赖和序列化器；验证签名、SBOM、来源与可复现构建，漏洞扫描失败或风险未获正式接受时阻断。入口见[发布说明](release.md)与[构建验收](build.md)。 | 制品/SBOM 摘要、签名与扫描报告、风险接受单 | RC22 CI 证据已归档 / 待 A/B 签收 | 待签 / 待签 |
| GO-02 | 核对目标 OS/JDK/Boot/Lettuce/Netty/Redis 组合和实际 Standalone、MasterReplica、Sentinel 或 Cluster 拓扑；不得把其他单元格或“理论支持”外推为本组合通过。 | 版本清单、目标拓扑导出、对应测试报告 | 未执行 | 待签 / 待签 |
| GO-03 | 冻结完整 `easy.redis.*` 与 `management.*` 生效配置，检查命名实例不继承顶层值；冻结 `key-prefix`、`channel-prefix`、serializer、模式、ACL 和降级策略。只把[配置热更新白名单](config.md)中的字段标为可热改。 | 脱敏配置 diff、摘要、Secret/证书版本、冻结审批 | 未执行 | 待签 / 待签 |
| GO-04 | 按第 3 节完成目标流量、尾延迟、故障余量和全资源容量工作表；在目标环境实测并得到合格单 Pod，不能只引用默认上限或历史 soak。 | 容量工作表、原始压测与监控导出、计算表 | 未执行 | 待签 / 待签 |
| GO-05 | 按[最小 ACL/TLS 清单](security.md)验证数据面、Sentinel、monitor-only 分权及越权拒绝；生产保持 `tls.verify-peer=true`，实际验证信任链、SAN/主机名和负向用例。保留 TLS 字段不得冒充 mTLS 或信任库接线，Sentinel 控制面 TLS 单独确认。 | ACL 导出（脱敏）、允许/拒绝用例、TLS 正反向握手与证书轮换记录 | 部分证据已归档（drill-app ACL 越权拒绝）/ Sentinel/monitor-only/TLS 负向未闭环 | 待签 / 待签 |
| GO-06 | 将 `readinessState,easyRedis` 显式接入 readiness，逐个演练 critical/non-critical 实例的 UP、DEGRADED、DOWN、UNKNOWN；确认 DOWN/UNKNOWN 的 critical 实例返回 503，Redis 故障不进入 liveness。 | 探针配置、HTTP 响应、Endpoints 摘流时间线、重启计数 | 未执行 | 待签 / 待签 |
| GO-07 | 按业务预算评审 `connect-timeout`、`command-timeout`、`pool.max-wait`、`capacity.pipeline-deadline`、`health-check.probe-timeout/cache-ttl` 和 `shutdown.drain-timeout`；验证超时后许可、连接和 UNKNOWN 行为，不把超时当撤销。 | 配置值及依据、慢命令/阻塞/在途断连报告、UNKNOWN 对账样例 | 未执行 | 待签 / 待签 |
| GO-08 | 导入并校验[指标目录](meter-catalog.md)对应的 Grafana/Prometheus 规则；确认 scrape、标签、时间窗、runbook 链接和值守路由。 | dashboard/rule 版本、promtool 输出、目标 Prometheus 查询结果 | 部分证据已归档（11/11 rules ok）/ 待补 promtool 与签收 | 待签 / 待签 |
| GO-09 | 从真实告警规则触发测试事件，经 Prometheus → Alertmanager → 实际值班渠道，验证触达、认领、升级、恢复和静默到期；只有规则进入 Firing 不算触达通过。 | alertname、指纹、路由/接收人、各阶段 UTC、认领与恢复截图或导出 | 部分证据已归档（firing/resolved webhook）/ 认领升级静默未验、待签收 | 待签 / 待签 |
| GO-10 | 演练缓存回源/短时有界旧值、非关键功能关闭、入口限流和重试预算；确认回源容量，禁止对非幂等写或 UNKNOWN 自动重放，锁与幂等状态不走普通缓存降级。 | 降级开关版本、流量与回源曲线、恢复步骤、异常对账 | 未执行 | 待签 / 待签 |
| GO-11 | 对目标 Redis 执行真实备份并恢复到隔离环境，验证 RDB/AOF、关键数据/TTL、组件元数据和客户端读写；实测 RPO/RTO，演练副本重建与持久化失败处置。 | 备份摘要与位置、恢复拓扑、校验报告、实测 RPO/RTO、清理记录 | 未执行 | 待签 / 待签 |
| GO-12 | 按第 4 节执行真实 Pod 驱逐和 SIGTERM，覆盖慢请求、阻塞命令、异步调用、SCAN、Pub/Sub 与锁；验证宽限预算、无资源泄漏，并登记未完成及 UNKNOWN。 | Pod UID、事件/信号时间线、drain 日志、线程/连接基线、对账单 | 未执行 | 待签 / 待签 |
| GO-13 | 按第 5 节分别演练数据、Sentinel 和 monitor-only 凭据轮换及失败回退；不得使用 refresh 热改密码。 | 新 Secret 版本、滚动清单、旧 context 退出证明、旧密码撤销及回退记录 | 未执行 | 待签 / 待签 |
| GO-14 | 用非空数据执行混合版本滚动升级，覆盖旧读旧、新读旧、旧读新、新读新及组件状态；静态 golden 不能替代真实跨 release 演练。 | 非空数据集摘要、版本矩阵、读写结果、事件与错误率 | CI 双 commit 矩阵 PASS + 预生产回滚后状态已核对 / 非空跨 release 矩阵未闭环 | 待签 / 待签 |
| GO-15 | 按第 7 节演练二进制、配置、数据/schema 各自回滚路径，先验证旧读新写屏障，再完成锁、幂等和普通命令 UNKNOWN 对账。 | 触发阈值、回滚包/配置摘要、兼容证明、对账及恢复观测 | 部分证据已归档（回滚后 `schemaVersion=1` 恢复）/ 配置回滚与 UNKNOWN 对账未闭环 | 待签 / 待签 |
| GO-16 | 核对网络策略、Cluster 公告地址、Sentinel 发现、DNS/NAT、跨节点反亲和、PDB、Redis 持久化/复制与 `maxmemory`；锁、幂等、限流、Bloom 和版本键按组件要求核验 `noeviction`。 | 网络与拓扑测试、PDB/调度记录、Redis INFO/CONFIG 脱敏导出 | 部分证据已归档（NetworkPolicy/PDB/反亲和）/ `maxmemory` 等 CONFIG 导出待补 | 待签 / 待签 |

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
6. 在预定义的观察窗检查 SLO、UNKNOWN、容量、连接/线程和数据一致性，由 A/B 与业务负责人签收；若数据已前滚，记录不可回退点及后续 contract 条件。

## 8. 预生产签收与边界

[发布说明](release.md)中的 ER-500/501/502 等记录可支持版本、故障和 soak 基线；ER-511 的静态 golden 也不等于混合版本升级。以下五项必须在真实预生产另做，不得引用本地 Docker 结果直接打勾。

| 预生产门禁 | 最小真实场景 | 签收 evidence | 状态 | A / B / 业务或值守负责人 |
| --- | --- | --- | --- | --- |
| Alertmanager 触达 | 测试规则经实际 Alertmanager 路由到值班渠道，完成认领、升级、恢复和静默到期。 | 告警指纹、全链路 UTC、接收与认领记录、规则版本 | 未执行 | 待签 / 待签 / 待签 |
| Pod 驱逐 / SIGTERM | 带真实流量执行 Pod delete/节点驱逐，覆盖 drain 成功和超预算 dirty 路径。 | Pod UID、信号/摘流/drain/SIGKILL 时间线、UNKNOWN 与资源退出报告 | 未执行 | 待签 / 待签 / 待签 |
| 滚动升级与回滚 | 非空数据、旧新副本混合、真实配置/Secret 版本，验证兼容与回滚屏障。 | 双版本 digest、读写矩阵、事件时间线、数据与 UNKNOWN 对账 | 未执行 | 待签 / 待签 / 待签 |
| 容量 | 目标拓扑和容器限制下完成峰值、尾延迟、单 Pod 合格线、故障余量和容量拒绝恢复。 | 第 3 节完整工作表、原始压测/资源监控、计算与复核 | 未执行 | 待签 / 待签 / 待签 |
| 备份恢复 | 从实际备份恢复到隔离 Redis，客户端验证数据/TTL/组件状态，记录中断与恢复耗时。 | 备份/恢复摘要、校验差异、实测 RPO/RTO、业务确认 | 未执行 | 待签 / 待签 / 待签 |

最终上线结论：`未批准 / 已批准（删除不适用项并填写）`；未关闭的阻塞项、风险接受单号和到期时间：`<填写>`。批准只适用于本次 evidence 头部锁定的制品、配置、环境和容量，不延伸到未测试的拓扑、版本或流量。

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
