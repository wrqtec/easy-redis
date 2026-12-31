---
title: 部署指南
description: Standalone、Sentinel、Cluster 与 Kubernetes 部署边界、容量与凭据轮换
---

# 部署指南

本文说明 easy-redis 客户端在 Redis 不同拓扑及 Kubernetes 中的部署边界。示例均为 Spring Boot 的 `application.yml` 片段，完整键、默认值和动态更新范围见[配置参考](../configuration/index.md)，健康与指标见[指标目录](metrics-catalog.md)和[观测运行手册](../observability/runbook.md)，设计依据见[设计基线](../introduction/overview.md)。上线签收、容量工作表、真实 Pod/SIGTERM 演练、凭据轮换与回滚统一按[企业生产运行手册](../release/production-checklist.md)执行；`capacity.*` 默认值只是安全上界，不是生产容量、SLA 或 RTO/RPO。

<a id="er-513-deployment-scope"></a>
## 1. 部署范围与共同约定

- `easy.redis.instances.<name>` 定义一个逻辑实例。`mode` 的有效值为 `standalone`、`master-replica`、`sentinel`、`cluster`；节点地址使用 `nodes`（Sentinel 使用 `sentinel.nodes`），格式为 `host:port` 或 `[IPv6]:port`。
- `command-timeout` 是客户端命令超时，不等于服务端执行截止时间；`connect-timeout` 独立控制建连等待。按业务尾延迟和故障预算设置，不能把超时当作回滚。
- 每个实例只配置当前模式允许的子树：Sentinel 配置 `sentinel`，Cluster 配置 `cluster`，其他模式不得混入这两个子树。生产密码使用 Secret 注入，示例占位符不代表已有 Secret。
- 下例保留常用连接参数；容量、健康检查、优雅停机和 TLS 配置见后文及[安全配置](../security/index.md)。

<a id="er-513-deployment-modes"></a>
## 2. Redis 部署模式

### 2.1 Standalone

适用于单主 Redis。节点列表恰好一个地址，不提供服务端高可用；`database` 为 `0`～`15`，读偏好只能为 `master`。

```yaml
easy:
  redis:
    instances:
      cache:
        mode: standalone
        nodes:
          - redis-cache.redis.svc.cluster.local:6379
        database: 0
        username: ${REDIS_USERNAME:}
        password: ${REDIS_PASSWORD:}
        read-preference: master
        connect-timeout: 1s
        command-timeout: 2s
        critical: true
```

客户端创建一个 Lettuce 主连接并复用。进程重启、节点故障或网络不可达都会影响该实例；需要自动故障转移时应使用受支持的 Sentinel 或 Cluster 拓扑。

### 2.2 Sentinel

Sentinel 负责监视主节点、达成故障转移决议并发现新主。客户端用 `sentinel.master` 指定主集合名，用 `sentinel.nodes` 连接 Sentinel；**不得配置业务 `nodes`**。业务数据认证与 Sentinel 认证分别使用 `username`/`password` 和 `sentinel-password`。

```yaml
easy:
  redis:
    instances:
      cache:
        mode: sentinel
        sentinel:
          master: mymaster
          nodes:
            - sentinel-1.redis.svc.cluster.local:26379
            - sentinel-2.redis.svc.cluster.local:26379
            - sentinel-3.redis.svc.cluster.local:26379
        database: 0
        username: ${REDIS_USERNAME:}
        password: ${REDIS_PASSWORD:}
        sentinel-password: ${REDIS_SENTINEL_PASSWORD:}
        connect-timeout: 1s
        command-timeout: 2s
        critical: true
```

至少部署三个可互相通信且能访问数据节点的 Sentinel，并独立规划 Sentinel 与数据面网络、认证。真实故障测试证明同一客户端可在 kill master 后重新发现新主，但切换期间命令仍会失败，不能承诺零中断。Sentinel 控制面的 TLS 边界见[安全配置](../security/index.md#3-tls-与-jvm-信任库)。

### 2.3 Cluster

`nodes` 是发现集群的初始入口，不要求列出全部节点。Cluster 只支持 `database: 0`（可省略）；客户端通过 Lettuce 处理 MOVED/ASK、定期及自适应拓扑刷新，并限制重定向次数。

```yaml
easy:
  redis:
    instances:
      cache:
        mode: cluster
        nodes:
          - redis-cluster-0.redis.svc.cluster.local:6379
          - redis-cluster-1.redis.svc.cluster.local:6379
          - redis-cluster-2.redis.svc.cluster.local:6379
        database: 0
        username: ${REDIS_USERNAME:}
        password: ${REDIS_PASSWORD:}
        connect-timeout: 1s
        command-timeout: 2s
        critical: true
        cluster:
          max-redirects: 3
          topology-refresh: 30s
          adaptive-refresh-enabled: true
          cross-slot-policy: strict
```

多键命令、Pipeline 和事务按键组在同一 slot；推荐使用 hash tag，例如 `order:{42}:base` 与 `order:{42}:items`。`strict` 直接拒绝跨 slot，`auto` 只覆盖明确的只读白名单，不提供全局原子性；显式跨 slot 写 API 仍可能部分成功。节点必须能从客户端网络访问 Cluster 公告的地址和端口；NAT、仅容器内可达的 IP 或错误 hostname 会使重定向和拓扑刷新失败。跨 slot 的 `MULTI`/`EXEC` 无回滚保证，Pipeline 也不构成事务。

<a id="er-513-deployment-proxy"></a>
### 2.4 Proxy（当前未支持）

当前生产代码没有 `proxy` 这个 `RedisMode`，也没有 Proxy 专用地址模型。因此不存在可提交的 Proxy `mode` YAML；把代理地址填入 Standalone 的 `nodes` 只是普通 TCP 端点配置，不构成 Redis Proxy 协议或部署支持。测试中的 Toxiproxy 仅用于真实故障注入，**不是 Proxy 模式的契约测试**。

需要 Redis Proxy、Envoy Redis Filter 等代理时，应先按具体代理协议验证寻址、认证、重定向、PubSub、阻塞命令和故障语义，再决定接入方式；不得把 ER-500 的四种 Redis 拓扑矩阵写成 Proxy 验收。

<a id="er-513-deployment-kubernetes"></a>
## 3. Kubernetes 部署基线

以下是应用 Deployment 的节选，不是完整的 Redis Helm Chart。应用至少两个副本，跨节点反亲和；Redis/Sentinel 自身的副本、持久化、PDB 和反亲和应由其部署方案单独保证。

```yaml
spec:
  replicas: 2
  strategy:
    type: RollingUpdate
    rollingUpdate:
      maxUnavailable: 0
      maxSurge: 1
  template:
    spec:
      terminationGracePeriodSeconds: 90
      affinity:
        podAntiAffinity:
          preferredDuringSchedulingIgnoredDuringExecution:
            - weight: 100
              podAffinityTerm:
                topologyKey: kubernetes.io/hostname
                labelSelector:
                  matchLabels:
                    app: order-service
      containers:
        - name: order-service
          image: registry.example.com/order-service:1.0.0
          readinessProbe:
            httpGet:
              path: /actuator/health/readiness
              port: 8080
            periodSeconds: 5
            timeoutSeconds: 2
            failureThreshold: 3
```

首选反亲和在节点不足时仍可能同宿主机；强隔离应评估 `requiredDuringSchedulingIgnoredDuringExecution` 及容量。滚动升级前确认新版本兼容旧配置，并为 `maxSurge` 准备 CPU、内存和连接余量；升级不能消除 Redis 异步复制可能的数据丢失。

<a id="er-513-deployment-readiness"></a>
### 3.1 Readiness 与监控

Spring Boot Actuator 存在时，库提供 `easyRedis` 健康组件，但不会自动加入 readiness 组：

```yaml
management:
  endpoint:
    health:
      probes:
        enabled: true
      group:
        readiness:
          include: readinessState,easyRedis
```

- 关键实例为 `DOWN` 或 `UNKNOWN` 时，readiness 为 `DOWN`（通常 HTTP 503）；关键实例 `DEGRADED` 或非关键实例失败时为 `DEGRADED`，组内没有其他失败时通常仍返回 200。
- Cluster 健康检查还要求至少一个主节点且 16384 个 slot 全覆盖。探针默认 `probe-timeout: 500ms`、`cache-ttl: 2s`，避免高频 PING 放大故障。
- 不把 Redis 放入 liveness：Redis 故障不应导致应用 Pod 反复重启。readiness 摘流量不等于立即停止已有请求。
- 配合 `easy.redis.instances.<name>.metrics.enabled` 和 Micrometer 观察命令结果、延迟及容量拒绝；健康检查、监控和共享 ClientResources 不构成独立的故障隔离域。

<a id="er-513-deployment-shutdown"></a>
### 3.2 滚动升级与优雅退出

```yaml
server:
  shutdown: graceful
spring:
  lifecycle:
    timeout-per-shutdown-phase: 40s
easy:
  redis:
    instances:
      cache:
        shutdown:
          drain-timeout: 30s
```

收到终止信号后，Web 入口先摘流，随后客户端停止接纳新工作并在预算内 drain，最后关闭连接和释放资源。默认 `drain-timeout: 30s`，设为 `0` 表示不等待。Boot 生命周期对每个实例等待 drain 时间加固定 5 秒余量，超时只告警并继续容器关闭，未完成调用可能失败。

`terminationGracePeriodSeconds` 必须覆盖 **Web drain、各 Redis 实例 drain、监听器处理和关闭余量**，而不是机械等于上例数值。上线前用慢请求、阻塞命令和真实 SIGTERM 验证；强制 kill 或超出 Pod 宽限期都会破坏优雅退出，无法保证结果未知命令未在服务端执行。

<a id="er-513-deployment-capacity"></a>
## 4. 容量规划与故障边界

### 4.1 容量入口

每个实例在 `capacity` 下设置全局背压和专用资源上限，默认值如下：

| 配置键 | 默认值 | 作用 |
| --- | ---: | --- |
| `max-in-flight` | 1024 | 同时在途的命令数 |
| `max-waiting-callers` | 1024 | 等待容量的调用者数 |
| `max-queued-bytes` | 64MiB | 等待命令的字节预算 |
| `max-blocking-connections` | 4 | 阻塞命令专用连接 |
| `max-pipeline-commands` / `max-pipeline-bytes` | 1000 / 8MiB | 单批 Pipeline/事务预算 |
| `max-pipeline-connections` / `pipeline-deadline` | 8 / 10s | 专用连接数与批次截止时间 |
| `max-pub-sub-messages-per-listener` / `max-pub-sub-queued-bytes` | 1024 / 8MiB | 每监听器消息数、每实例 PubSub 字节预算 |
| `pub-sub-threads` | 4 | PubSub 分发线程数 |

按峰值并发、平均 value 大小、批次大小和可接受拒绝率压测后调整。普通复用连接不采用通用对象池；`pool` 约束阻塞/独占命令的专用连接，`capacity` 约束准入与排队容量，二者不能互相替代。多实例默认共享 ClientResources，资源参数和连接数应按进程总量计算。

### 4.2 明确的责任边界

- **背压不是高可用**：等待者或字节预算耗尽会快速拒绝；阻塞连接和 PubSub 有独立上限，慢消费者可能按策略丢弃消息。
- **超时不是撤销**：命令超时或在途断连可能产生 `RESULT_UNKNOWN`，服务端也许已经执行。默认不重试；应用只能对幂等操作制定补偿或对账策略。
- **复制不是持久化承诺**：Standalone/Sentinel/Cluster 的异步复制在故障转移时都可能丢失最近写入。
- **拓扑能力不是业务原子性**：Sentinel failover 和 Cluster ASK/MOVED 恢复不消除故障窗口，也不把多键操作变成分布式事务。
- easy-redis 不宣称提供 RedLock、消息队列（MQ）或分布式事务保证。锁、幂等和 PubSub 的约束见[设计基线](../introduction/overview.md)。

<a id="er-514-password-rotation"></a>
## 5. 凭据轮换

`credentials.password` 不在热更新白名单内；即使开启 `easy.redis.refresh.generation-enabled`，Boot refresh 也会在调用任何 refresher 或建立候选 client 之前拒绝密码变化并保留旧快照。数据面、Sentinel 和 monitor-only 凭据必须分别轮换，不能把配置 generation 当作密码热切换或应用回滚。

Redis 6+ 使用同一 ACL 用户的新旧密码重叠窗口：先追加新密码，滚动重启到新 Secret，确认所有旧 context/Job/额外副本退出，再撤销旧密码并验证旧凭据拒绝、新凭据持续可用。Redis 5 `requirepass` 没有双密码窗口，必须在批准的维护窗协调服务端与应用切换，不承诺零停机。完整步骤、证据和回退见[生产运行手册](../release/production-checklist.md#5-凭据轮换)。

`easy-redis-autoconfigure-boot3` 的 `EasyRedisRollingPasswordRotationIT` 在 `docker-verify` 下对真实 Standalone Redis 演练上述 ACL 顺序，包括旧新 context 并存、先关旧 context 再撤旧密码、撤后新 client 持续读写及旧密码 `WRONGPASS`。它只证明同构建、本地 Docker 的最小 ACL 流程，不替代 Kubernetes、Sentinel、跨版本或生产 Secret 系统验收。

<a id="er-513-deployment-verification"></a>
## 6. 验收证据与上线检查

真实 Redis 版本与部署矩阵见[发布与验收记录的 ER-500 条目](../release/guide.md)：JDK 17、Lettuce 6.1.10.RELEASE 下覆盖 Redis 5.0.14、6.2.14、7.4.2、8.0.3 及四种实际支持的拓扑，复现入口为 `scripts/verify-redis-compatibility.sh`。ER-501 故障矩阵另覆盖在途断连、超时已执行、背压恢复、停机 drain、Sentinel failover 和 Cluster 迁移；它们不包含 Proxy，也不冒充跨 AZ 物理分区或宿主机掉电验收。

ER-514 新增的是本地真实 ACL 轮换演练和可执行迁移适配示例，**没有完成真实预生产的 Pod 驱逐、Alertmanager 触达、目标容量、滚动升级或备份恢复签收**。上线前仍应在目标环境验证 DNS/公告地址、Service 与 NetworkPolicy、认证/TLS、节点和 Sentinel 故障、滚动升级、SIGTERM drain、容量拒绝及监控告警，并按[生产运行手册](../release/production-checklist.md)保存可复核证据。
