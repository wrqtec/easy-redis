# v2.0.0 Release Notes（草案）

> **状态：DRAFT / RC NO-GO / 未发布。** 本文是发布内容准备稿，不是正式公告、风险接受记录或发布授权。当前 Maven 版本仍为 `2.0.0-SNAPSHOT`；真实 groupId、GitHub Owner、Central namespace、签名、staging 和最终制品校验值均未确认。
>
> 文档证据基线：`5b34bdc5ddbecba4d4996929a609165461fa40ca` 加后续发布文档变更。该基线不是已冻结的 RC，也不证明后续 commit 与本文内容一致。

## 计划交付内容

- Lettuce-only Redis 客户端封装，统一 Standalone、Master/Replica、Sentinel 和 Cluster 配置与 Ops。
- 多实例客户端、分布式锁、限流、幂等、Bloom Filter、缓存，以及明确的超时、取消、未知结果和资源关闭语义。
- Jackson、Fastjson2、Kryo 独立序列化模块；默认不启用 JDK 原生序列化。
- Micrometer 指标、慢日志、Prometheus 告警、Grafana 模板和默认关闭、强制鉴权的只读监控控制台。
- 2.0 起仅发布 Spring Boot 4 独立 starter（ADR-29）；Boot 2/3 starter 转为 legacy 冻结，代码与既有回归保留，不再发布、不再修复。
- SBOM、许可证、依赖扫描、可复现构建、兼容与故障验证入口，以及迁移、生产运行和回滚手册。

## 当前认证边界

| 范围 | 已有本地证据 | 不得外推 |
| --- | --- | --- |
| Spring Boot 2（legacy 冻结，ADR-29） | 既有 Boot 2.7.18 自动发现、配置和 consumer 回归保留；Core/Boot 2 为 Java 8 字节码 | 2.0 起不发布、不修复；继续使用者自担 EOL 依赖风险 |
| Spring Boot 3（legacy 冻结，ADR-29） | 既有 Boot 3.5.16 / Java 17 装配、AOT、consumer 与真实 Redis 回归保留 | 2.0 起不发布、不修复；不自动认证所有 3.x minor、其他 JDK 或 native-image |
| Spring Boot 4 | 仅 4.2.0 / Java 17 / Lettuce 7.8.0.RELEASE 独立 starter；四拓扑与 AOT 已执行 | 不支持 Boot 3 starter 混入，不外推其他 4.x、JDK 或 native-image |
| Redis | Redis 5.0.14、6.2.14、7.4.2、8.0.3 的四拓扑契约与故障矩阵 | 不等于所有 Redis 发行版、托管服务或云网络环境已认证 |
| 升级与回滚 | `9180b2a… → 5b34bdc…` 的统一不可变验收已通过：Boot 2 Standalone 三阶段、Boot 3 Standalone/Sentinel/Cluster 五阶段，覆盖双向读写、缓存/Bloom、配置 expand-contract 和全新旧 JVM 回滚 | 不替代正式 v1/v2 release、Linux 或预生产滚动升级 |
| 可复现构建 | `5b34bdc…` 的仓库外 archive 双构建，129 个发布制品逐字节一致 | 不替代跨平台、真实签名或 staging 验证 |

完整支持范围和语义边界以[已知限制](limitations.md)、[部署指南](deployment.md)、[配置全集](config.md)和 [Boot 4 评估](boot4-evaluation.md)为准。

## 升级与迁移

- 新接入或从其他客户端迁移，先阅读[快速开始](quickstart.md)与 [Spring Data Redis/Jedis 迁移指南](migration.md)。
- 序列化 envelope、普通文本、Fastjson2 和 Kryo 不能直接互换；按[序列化迁移指南](serializer-migration.md)执行双读、灰度、回滚和清理。
- 锁、幂等、限流和 Bloom 的正确性 keyspace 必须独立于可驱逐业务缓存，并使用 `noeviction`。
- 跨进程缓存只承诺文档声明的最终一致性；需要旧值防护时显式使用 versioned 模式、currentVersion 和 tombstone。
- 当前没有正式 v1/v2 发布制品，因此不得把 Git revision 兼容测试写成已发布版本之间的升级承诺。

## 安全与发布阻断

截至 2026-12-23，RC 仍为 **NO-GO**：

1. 2026-12-23 的 Trivy 0.58.1 原始报告保留 FS 5条 HIGH、SBOM 15条 HIGH/CRITICAL（14个 CVE；Boot 2 线13条、Boot 3 线2条），FS 5条为SBOM子集。14个 CVE / 15个精确组件命中已完成官方条件与源码调用链审计，并登记为 OpenVEX `not_affected`；VEX 过滤后 FS 0 / SBOM 0。CVE-2026-22732 的 Boot 2 monitor 专用链另有官方 eager headers 缓解。该处置不表示依赖已修复，也不覆盖消费者应用代码。
2. Boot 3 的 Spring Security 5.7.14 与 Spring WebMVC 6.2.19 不存在可直接应用的公开 OSS 同线安全补丁；Boot 2 对应修复也均为 Enterprise。所有者已于 2026-12-23 决策（ADR-29，ER-527）：2.0 起仅 Boot 4 主线发布，Boot 2/3 转 legacy 冻结；发布物 SBOM/Trivy 扫描范围随之公开收缩为 `config/release/published-modules.txt` 的 13 个受支持模块，legacy 15 条原始发现与 OpenVEX 证据永久保留，不借 VEX 或范围收缩冒充依赖已修复。早期记录的 Security 5.7.16/5.8.18 在 Maven Central 返回 404，不能按不存在版本升级。
3. 真实 PGP 签名、Maven Central staging、远程 CI/required checks、私密漏洞报告渠道、生产 owner/namespace 尚未完成或确认。
4. 真实预生产迁移、Alertmanager 联动、Pod/SIGTERM、容量、滚动升级回滚及备份恢复演练尚未签收。
5. ER-512 的统一不可变双 commit 验收已通过；正式 release 间升级、真实 v2 和预生产滚动证据仍未完成，不能用 Git revision 测试替代这些证据。
6. Trivy secret 独立全严重级别扫描已在当前代码基线实际执行且为 0 finding。漏洞 raw FS 5 条、SBOM 15 条继续作为原始证据保留；OpenVEX 门禁已逐项过滤并有失败关闭测试，RC 不再因“未处置漏洞”阻断，但依赖 EOL/补丁策略和其余发布门禁仍未完成。

漏洞精确清单和证据见[已知漏洞与处置](security/known-vulnerabilities.md)，门禁状态见[发布检查单](release.md)，生产签收项见[生产运行手册](production.md)。

## 制品与校验信息

**尚未生成可发布的 v2.0.0 制品清单。** 以下项目只能在 RC 转为 GO 后填写，不能用 SNAPSHOT 或本地 revision 制品替代：

- 最终版本、groupId、Git tag 和不可变 RC commit；
- 所有发布 JAR、SBOM、ASC 签名及 SHA-256 清单；
- 两次隔离构建的一致性报告和签名验证结果；
- Central staging 关闭/释放结果及发布后仓库查询证据；
- 与 RC 完全一致的 Release Notes、升级指南和已知问题清单。

## 验证记录摘要

最新可本地复验的代码基线 `5b34bdc…` 已完成不可变 ER-512 验收。2026-12-23 的33模块完整质量/Docker构建为1420 tests、0 failure/error、6个已说明跳过，SBOM schema/发布不变量和169/169许可证通过；另有历史1127项测试、四版本Redis四拓扑372项和129制品双构建证据。各数字只属于自己的commit和证据目录，不自动成为最终RC结果；最终发布前仍须完成不可变候选复验。

真实发布操作须由项目所有者另行明确授权。准备本文不代表已上传、已签名、已 staging、已 release 或已公开可用。

## 2.0 基线切换（2026-12-23，ADR-29 / ER-527）

- 版本从 `1.0.0-SNAPSHOT` 升为 `2.0.0-SNAPSHOT`；1.x 从未发布 GA，首个公开 GA 计划直接为 2.0.0（Boot 4 only）。
- 发布模块从 17 收缩为 13（`config/release/published-modules.txt`）：移除 `easy-redis-autoconfigure-boot2`、`easy-redis-spring-boot2-starter`、`easy-redis-autoconfigure-boot3`、`easy-redis-spring-boot3-starter`；四者 `maven.deploy.skip=true`，不再进入 BOM、SBOM、API 兼容比较、可复现构建与 Central 发布。
- 开发 reactor 保留全部模块（含 legacy 与示例），全量单元/Docker 回归矩阵不变；Boot 2/3 既有测试继续作为冻结回归运行。
- 从 Boot 2/3 升级的步骤见[迁移指南第 0 节](migration.md)（JDK 17、Jakarta、starter 坐标、配置/序列化兼容与回滚）。
