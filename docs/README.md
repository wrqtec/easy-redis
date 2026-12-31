# easy-redis 文档

欢迎使用 **easy-redis** 文档。easy-redis 提供共享核心客户端与 Spring Boot 2.7 / 3.x / 4.2 独立 Starter，支持 Standalone、Master-Replica、Sentinel、Cluster 四种 Redis 拓扑以及锁、限流、幂等、布隆过滤器和多级缓存组件。

## 文档分类

| 分类 | 文档 | 内容说明 |
| --- | --- | --- |
| 介绍 | [组件与功能概览](introduction/overview.md) | 模块划分、核心客户端、分布式组件与生命周期 |
| 介绍 | [兼容性矩阵](introduction/compatibility.md) | JDK、Spring Boot、Lettuce、Netty、Redis 认证版本基线 |
| 介绍 | [限制说明](introduction/limitations.md) | 事务、SCAN、Pub/Sub、锁与缓存的真实语义边界 |
| 快速上手 | [快速开始](getting-started/quickstart.md) | 引入依赖、最小配置、读写、多实例、Pub/Sub、Readiness |
| 配置 | [配置参考](configuration/index.md) | `easy.redis.*` 全部配置键、默认值、热更新与监控装配 |
| 功能与迁移 | [迁移指南](features/migration.md) | 从 Lettuce/Spring Data Redis 或其他 Boot 版本迁移与回滚 |
| 功能与迁移 | [序列化迁移](features/serializer-migration.md) | 序列化格式契约、expand-contract 升级与回滚 |
| 运维 | [部署指南](operations/deployment.md) | 各拓扑部署边界、Kubernetes 部署、容量与凭据轮换 |
| 运维 | [监控与告警](operations/monitoring.md) | Prometheus 规则、Grafana 看板、告警接入与 Runbook 导航 |
| 运维 | [指标目录](operations/metrics-catalog.md) | Meter 名称、标签白名单、Prometheus 导出与变更规则 |
| 运维 | [故障排查](operations/troubleshooting.md) | 连接、健康、锁、限流、幂等、缓存、背压与超时排查 |
| 运维 | [常见问题](operations/faq.md) | 一致性、持久化、Pub/Sub、序列化器与测试问答 |
| 安全 | [安全指南](security/index.md) | ACL、TLS、Secret 管理、敏感日志与生产安全清单 |
| 安全 | [已知漏洞与供应链安全](security/known-vulnerabilities.md) | OpenVEX 边界、SBOM/Trivy 门禁与处置原则 |
| 安全 | [许可证策略](security/license-policy.md) | 允许许可证白名单、表达式规则与检查脚本 |
| 安全 | [漏洞私密报告](../SECURITY.md) | GitHub Private Vulnerability Reporting 与响应 SLA |
| 开发 | [工程构建与质量门禁](development/build.md) | JDK/Maven 环境、质量 Profile、Lettuce 兼容与 API 基线 |
| 开发 | [维护、EOL 与安全响应政策](development/maintenance.md) | 支持窗口、补丁准入、安全响应与 Boot 三线维护规则 |
| 开发 | [第三方与许可证](development/third-party.md) | 外部依赖来源、NOTICE 与再分发义务 |
| 发布 | [Release Notes](release/release-notes.md) | 2.0.0 版本说明、特性与依赖基线 |
| 发布 | [发布指南](release/guide.md) | 分支策略、RC/GA 流程、签名 staging 与复现构建 |
| 发布 | [发布就绪状态](release/readiness.md) | 当前 GA 门禁状态与剩余外部动作 |
| 发布 | [生产上线验收清单](release/production-checklist.md) | GO-01～GO-16 标准、实测证据与风险接受登记 |
| 观测规则 | [观测运行手册](observability/runbook.md) | 告警逐条诊断与处置步骤（告警链接引用此路径） |

## 外部仓库文件

- 根目录 [README.md](../README.md) · [CONTRIBUTING.md](../CONTRIBUTING.md) · [SECURITY.md](../SECURITY.md) · [CODE_OF_CONDUCT.md](../CODE_OF_CONDUCT.md) · [LICENSE](../LICENSE)
- 观测配置目录：[deploy/README.md](../deploy/README.md)（含 Grafana 看板与告警规则导入说明）
- 可运行示例目录：[examples/](../examples/)（见 `examples/components/README.md`）
