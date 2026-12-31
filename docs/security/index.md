---
title: 安全指南
description: 认证、ACL、TLS、敏感数据保护与生产安全配置清单
---

# 安全指南

本文给出 easy-redis 客户端当前的认证、TLS 和日志保护能力。它不能替代 Redis 服务端加固、Secret 管理、网络隔离或安全评审；配置键的完整定义见[配置参考](../configuration/index.md)，部署示例见[部署与运行指南](../operations/deployment.md)。

## 漏洞报告与维护响应

**私密漏洞报告渠道尚未由项目所有者确认开通。** 请勿通过公开 Issue、PR 或讨论区提交未披露漏洞、利用细节、凭据或生产敏感信息；当前不能宣称已有可承诺的安全响应能力。首个 GA 前必须配置并验证真实私密入口、负责人和接收记录。维护窗口、严重/高危响应目标、协调披露与升级边界统一见[1.x 维护与安全响应政策](../development/maintenance.md)，当前未解决的依赖风险见[已知高危依赖与发布阻断](known-vulnerabilities.md)。

<a id="er-513-security-credentials"></a>
## 1. 认证与 Secret 管理

Standalone、MasterReplica、Sentinel 和 Cluster 的业务数据连接均支持 `username`、`password`。Redis 6 及以上可使用 ACL 用户；Redis 5 只有密码认证，不提供 ACL 用户能力。只配置 `username` 而没有 `password` 会启动失败；密码为空按未配置认证处理。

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
        connect-timeout: 1s
        command-timeout: 2s
```

生产环境要求：

- 密码来自 Kubernetes Secret、Vault 等受控来源，不提交真实密码到 YAML、源码、镜像或命令行历史；按应用和环境使用不同凭据，并建立轮换流程。
- Sentinel 的数据节点与 Sentinel 节点分别认证：`username`/`password` 用于数据面，`sentinel-password` 用于 Sentinel。后者没有独立的公共 `sentinel-username` 配置，不能宣称支持带用户名的 Sentinel ACL。
- 若启用 `easy-redis-monitor` 服务端监控，必须提供独立的 monitor-only ACL 用户名和密码；实现不会回退到业务或 default 用户。Sentinel 监控也要求独立的 Sentinel 监控凭据。
- 认证不替代授权和网络控制。Redis 管理端口、Sentinel 端口、Actuator 和监控端点应分别限制访问，不暴露到不受信网络。

核心 `Credentials` 对密码字符数组做防御复制，实例关闭时尝试清零，`toString()` 只显示 `password=******`。这不表示绑定过程中的字符串、环境变量、Secret 后端或 JVM 转储已被擦除。

### 1.1 密码轮换边界

`credentials.password` 属于 default-deny 字段；即使 `easy.redis.refresh.generation-enabled=true`，刷新也会在调用 refresher 或建立候选 client 之前以 `EasyRedisConfigurationException` 拒绝密码变化，保留当前配置和 client。生产轮换必须使用受控 Secret 发布和滚动重启，不得通过 refresh、反射或内部 transport 绕过。

Redis 6+ 为同一 ACL 用户追加新密码并暂时保留旧密码，完成全部 context 滚动和旧进程盘点后再撤旧密码；Redis 5 `requirepass` 没有重叠窗口，需要维护窗。数据面、`sentinel-password` 和 monitor-only 凭据分别轮换。完整操作、回退及证据要求见[生产运行手册](../release/production-checklist.md#5-凭据轮换)。

`EasyRedisRollingPasswordRotationIT` 在 `docker-verify` 下使用真实 Standalone Redis 验证 ACL 双密码窗口、旧 context 先退出、撤旧密码后新 client 继续可用和旧密码被拒绝；该用例不代表 Sentinel、Kubernetes 或跨版本轮换已通过。

<a id="er-513-security-acl"></a>
## 2. ACL 最小权限

easy-redis 消费 Redis 凭据，但不会自动创建或收紧服务端 ACL。应由部署流程为每个业务用途建立独立用户：

1. 默认关闭无关用户和危险命令；业务用户只获得其实际 key 前缀、channel 前缀和命令。
2. 从应用调用的最小命令集开始，为健康检查保留必要的 `PING`，仅在确实使用时增加 Lua、PubSub、阻塞或管理命令。Cluster 首次建立物理连接时还会对每个所需 master/replica 的 WRITE/READ 通道执行有界 `PING` 就绪检查，因此业务 ACL 必须允许 `PING`；拒绝或超时会使该连接失败，不会退化为“连接已建立即可用”。不要把 `+@all`、`~*` 或不受限 channel 作为常规业务授权。
3. 缓存、锁、幂等、限流、布隆过滤器和监控使用不同前缀及凭据，避免一个业务用户获得全部数据面权限。
4. 不给普通业务用户 `CONFIG`、`FLUSHALL`、`FLUSHDB`、`SHUTDOWN`、ACL 管理或复制管理权限。管理 API 默认关闭；确需启用时使用独立授权主体和审计。
5. 对 key pattern、Lua 访问的 key、Sentinel 数据面与控制面分别做允许/拒绝测试。Redis 版本差异以目标服务端实测为准，不能由“连接成功”推断 ACL 已最小化。

ER-500 已在 Redis 6～8 实测 ACL 用户允许指定 key/Lua、越权 key 返回 `NOPERM`，并确认 Redis 5 的 ACL 命令不可用；这不是对任意业务权限模板的验收。

<a id="er-513-security-tls"></a>
## 3. TLS 与 JVM 信任库

### 3.1 已接线的配置

当前只把 `tls.enabled` 和 `tls.verify-peer` 应用到 Lettuce `RedisURI.ssl` 与 `verifyPeer`。默认 `verify-peer: true`，生产环境不应关闭。

```yaml
easy:
  redis:
    instances:
      cache:
        mode: standalone
        nodes:
          - redis-cache.example.internal:6379
        database: 0
        username: ${REDIS_USERNAME:}
        password: ${REDIS_PASSWORD:}
        connect-timeout: 1s
        command-timeout: 2s
        tls:
          enabled: true
          verify-peer: true
```

`nodes` 使用证书 SAN 覆盖的稳定 DNS 名，证书链和主机名验证由 JVM/Lettuce 执行。私有 CA 或服务证书信任材料导入运行 JVM 的信任库，例如：

```text
-Djavax.net.ssl.trustStore=/run/secrets/redis/truststore.p12
-Djavax.net.ssl.trustStoreType=PKCS12
-Djavax.net.ssl.trustStorePassword=<由安全入口注入>
```

信任库文件应只读挂载并限制文件权限；避免把密码直接留在启动脚本、镜像层或进程参数中。证书轮换仍需部署侧规划连接重建和真实验证。

Sentinel 模式需分别核对数据连接和 Sentinel 控制连接：当前 `RedisUris.sentinelUri` 只对外层 URI 应用公共 TLS 设置，没有逐个给 Sentinel 子 URI 设置 `ssl`。因此不能仅凭 `tls.enabled: true` 宣称 Sentinel 控制面已经加密。

<a id="er-513-security-tls-limitations"></a>
### 3.2 保留字段与未交付能力

`tls.keystore-path`、`tls.keystore-password`、`tls.truststore-path`、`tls.truststore-password` 目前只是保留字段，core/Boot 不消费它们。配置这些路径不会加载客户端证书或信任库。

当前没有通过公共 `ConnectionFactoryCustomizer` 配置原生 Lettuce `RedisClient`、`RedisClusterClient` 或 `ClientResources` 的入口；该 SPI 只接收 easy-redis 抽象工厂。不要依赖反射或内部 transport 作为稳定的 mTLS 配置方案。

以下能力**尚未交付**：mTLS 客户端证书接线、PEM 直接加载、最低/最高 TLS 版本与 cipher suite 配置、由库管理的证书热轮换。TLS 单测只验证 URI 配置对象和参数传递，没有真实 TLS 握手；**当前 TLS 真实环境、主机名验证、证书轮换及 Sentinel TLS 均未验收**。上线前必须用目标 Redis、证书链和网络完成正向与负向测试。

<a id="er-513-security-logging"></a>
## 4. 日志、指标与敏感数据

- Boot 启动摘要只记录实例模式、节点数量、容量和 `auth=set/none` 等状态，不记录密码；认证对象的字符串表示也会遮蔽密码。
- 慢命令日志包含有界队列、采样和命令级限流，事件只携带命令标签、耗时和脱敏 key pattern，不携带 value 或原始密码。
- 核心 key 脱敏通常只保留短前缀并附加 SHA-256 截断摘要，适合关联排障，不是匿名化。低熵 key 仍可能被枚举，不能把脱敏 key 当作可公开的令牌。
- 脱敏不是全局日志过滤器。业务日志、调试参数、异常 cause、第三方组件、自定义 listener 和审计 sink 仍需单独审查；禁止记录完整 URI、Secret、value、会话凭据或未评估的原始 key。
- 指标标签应限定为实例名、操作、结果等有界低基数值，不加入用户标识、完整 key 或 channel。日志和指标后端也要配置访问控制、保留期限和安全删除。

<a id="er-513-security-failure-semantics"></a>
## 5. 失败快速与结果未知

“失败快速”只描述及时返回或拒绝，**不自动证明命令没有发送，也不是安全保证**。

| 情况 | 当前语义 | 调用方处理 |
| --- | --- | --- |
| 背压队列/等待者/字节预算拒绝、明确的连接获取前失败 | 分类为 `FAILED_BEFORE_SEND` | 可在业务确认幂等和策略后决定是否重试 |
| `command-timeout`、在途断连、`ResultUnknownException` | 分类为 `RESULT_UNKNOWN` | 查询、对账或使用业务幂等键，不盲目重放 |
| 其他不能证明发送前失败的异常 | 保守分类为 `RESULT_UNKNOWN` | 同上，不把异常类型名称当作未执行证明 |

easy-redis 默认不重试，并且 `RESULT_UNKNOWN` 永不自动重放。真实故障测试已证明：命令超时后 `INCR` 可以已在服务端执行且只执行一次；延迟超过命令超时会产生 unknown。即使配置了重试，重试也只改善部分可用性，不能提供 exactly-once、授权有效性、防重放或事务回滚保证。

安全敏感写操作应使用业务唯一标识、状态机、条件更新或对账；不要把 Pipeline 当作全局原子事务，也不要宣称 RedLock、MQ 或分布式事务语义。PubSub 和锁的额外边界见[设计基线](../introduction/overview.md)。

<a id="er-513-security-checklist"></a>
## 6. 生产安全清单

上线前逐项确认并留存证据：

- [ ] Redis/Sentinel 不暴露到公网；NetworkPolicy、安全组和端口最小开放，管理面与业务面隔离。
- [ ] Secret 由受控系统注入和轮换；不同应用/环境/用途使用不同凭据，仓库、镜像、日志中无真实秘密。
- [ ] Redis 6+ ACL 按 key/channel/命令最小授权，并验证越权拒绝；Redis 5 明确其无 ACL 的边界。
- [ ] 监控使用独立只读账号，Actuator、监控 UI/API 和管理操作有独立认证授权。
- [ ] 需要加密时设置 `tls.enabled: true`、`verify-peer: true`，通过 JVM 信任库加载 CA；未把保留 keystore/truststore 字段当成已接线能力。
- [ ] 目标环境通过 TLS 握手、错误 CA、错误主机名、过期证书和轮换测试；Sentinel 数据面与控制面分别验证。
- [ ] 未依赖公共 customizer 配置原生客户端；mTLS、PEM、TLS 版本/cipher 等需求已通过其他受支持方案满足或明确阻断上线。
- [ ] 日志、指标、审计和异常链路经过敏感数据检查；key 摘要不视为匿名化，日志后端访问受控。
- [ ] 对 `FAILED_BEFORE_SEND` 与 `RESULT_UNKNOWN` 分别处理；所有重试均有幂等、限次、退避和对账策略。
- [ ] 容量上限、命令/连接超时、readiness 和优雅停机经过故障与 SIGTERM 演练；超时和重试没有被误写为安全或一致性承诺。
- [ ] 按发布安全流程检查依赖漏洞、SBOM、镜像和签名；现有高危依赖及发布阻断状态见[安全通告与已知漏洞](known-vulnerabilities.md)。

**ER-514 只新增本地真实 Standalone ACL 密码轮换演练；没有新增 TLS 握手、Sentinel/Kubernetes 轮换或其他目标环境安全验收。** 上述清单中的环境项必须以目标部署的实际测试和记录关闭。
