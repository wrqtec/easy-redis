---
title: Release Notes（2.0.0）
description: 2.0.0 新特性、兼容说明、依赖基线与发布验证摘要
---

# Release Notes（2.0.0）

> **状态：2.0.0 GA 已正式发布（2026-12-31）。** 正式发布坐标 `io.github.wrqtec`、GitHub `wrqtec`、tag `v2.0.0`（commit `1744e9e8a4dc3993465c2d0f33b07c836d777026`）与 Maven Central GA `2.0.0`（deploymentId `a9ea25db-f884-4fb1-a50c-ec12bae25949`）均已公开生效；`release.yml` run `52929937879` 全部门禁（含正式性能、SBOM/Trivy 与 OpenPGP 签名）通过。发布证据与风险接受背景见 [发布就绪状态](readiness.md)。
>
> 文档证据基线：当前候选 `b787c9ff8293abee8f69773b8849e23e91774c98` 及下述复验结果。完整 Docker 与 24 小时 soak 已通过，正式性能门禁三次失败；该候选仍不是已冻结的 RC，也不证明其他 commit 已经通过复验。

## 计划交付内容

- Lettuce-only Redis 客户端封装，统一 Standalone、Master/Replica、Sentinel 和 Cluster 配置与 Ops。
- 多实例客户端、分布式锁、限流、幂等、Bloom Filter、缓存，以及明确的超时、取消、未知结果和资源关闭语义。
- Jackson、Fastjson2、Kryo 独立序列化模块；默认不启用 JDK 原生序列化。
- Micrometer 指标、慢日志、Prometheus 告警、Grafana 模板和默认关闭、强制鉴权的只读监控控制台。
- 2.0 起发布 Spring Boot 2.7.18 / 3.5.16 / 4.2.0 三条独立装配与 starter（ADR-30），共享 core；Boot 4 是新项目推荐线，但不强制 Boot 2/3 用户迁移。ER-528 本地实施与验收已完成，当前发布清单为 BOM + 17 个模块；这不等同发布 GO。
- SBOM、许可证、依赖扫描、可复现构建、兼容与故障验证入口，以及迁移、生产运行和回滚手册。

## 当前认证边界

| 范围 | 已有本地证据 | 不得外推 |
| --- | --- | --- |
| Spring Boot 2（ADR-30 发布线） | 既有 Boot 2.7.18 自动发现、配置和 consumer 回归保留；Core/Boot 2 为 Java 8 字节码。新工作区 consumer `clean verify` 已通过：JDK 17 编译 release 8、context 启动、1 test，依赖树互斥与 Web/Security optional 排除断言通过；trailing-slash 授权负例 2 项通过 | 33 项目 install 与 20 项目质量/发布构建通过；当前候选完整 Docker 已通过；API 首版 BOOTSTRAP 已执行（非跨版本 Revapi PASS），boot 故障矩阵通过；不替代真实签名/staging 或预生产验收 |
| Spring Boot 3（ADR-30 发布线） | 既有 Boot 3.5.16 / Java 17 装配、AOT、consumer 与真实 Redis 回归保留。新工作区 consumer `clean verify` 已通过：JDK 17、AOT test、context 启动，依赖树互斥与 Web/Security optional 排除断言通过；trailing-slash 授权负例 2 项通过 | 33 项目 install 与 20 项目质量/发布构建通过；当前候选完整 Docker 已通过；API 首版 BOOTSTRAP 已执行（非跨版本 Revapi PASS），boot 故障矩阵通过；不自动认证所有 3.x minor、其他 JDK 或 native-image |
| Spring Boot 4（推荐线） | 仅 4.2.0 / Java 17 / Lettuce 7.8.0.RELEASE 独立 starter；当前候选完整 Docker 与历史基线的四拓扑、AOT 均已执行 | 不支持其他 Boot starter 混入，不外推其他 4.x、JDK 或 native-image；不替代真实签名/staging 或预生产验收 |
| Redis | 2026-12-26 在 `b334209…` 补跑 Redis 5.0.14、6.2.14、7.4.2、8.0.3 的固定 digest 四拓扑矩阵：每版本 93 tests（core 74、test-support 15、Boot 4 starter 4），合计 372 tests、0 failure/error/skipped，全部 PASS；当前候选默认 Redis 的完整 Docker 也已通过 | 不等于所有 Redis 发行版、托管服务或云网络环境已认证 |
| 升级与回滚 | `9180b2a… → 5b34bdc…` 的统一不可变验收已通过：Boot 2 Standalone 三阶段、Boot 3 Standalone/Sentinel/Cluster 五阶段，覆盖双向读写、缓存/Bloom、配置 expand-contract 和全新旧 JVM 回滚 | 不替代正式 v1/v2 release、Linux 或预生产滚动升级 |
| 可复现构建 | 当前 ER-528 工作区：`verify-reproducible.sh` 最终 `PASS: 78 artifacts are byte-for-byte reproducible.`；历史 `5b34bdc…` 另有 129 制品双构建证据 | 不替代跨平台、真实签名或 staging 验证 |

完整支持范围和语义边界以[已知限制](../introduction/limitations.md)、[部署指南](../operations/deployment.md)、[配置全集](../configuration/index.md)和 Boot 4 评估为准。

## 升级与迁移

- 新接入或从其他客户端迁移，先阅读[快速开始](../getting-started/quickstart.md)与 [Spring Data Redis/Jedis 迁移指南](../features/migration.md)。
- 序列化 envelope、普通文本、Fastjson2 和 Kryo 不能直接互换；按[序列化迁移指南](../features/serializer-migration.md)执行双读、灰度、回滚和清理。
- 锁、幂等、限流和 Bloom 的正确性 keyspace 必须独立于可驱逐业务缓存，并使用 `noeviction`。
- 跨进程缓存只承诺文档声明的最终一致性；需要旧值防护时显式使用 versioned 模式、currentVersion 和 tombstone。
- 当前没有正式 v1/v2 发布制品，因此不得把 Git revision 兼容测试写成已发布版本之间的升级承诺。

## 安全与发布阻断

截至 2026-12-26，RC 仍为 **NO-GO**：

1. 2026-12-23 的历史 Trivy 0.58.1 原始报告保留 FS 5条 HIGH、SBOM 15条 HIGH/CRITICAL（14个 CVE；Boot 2 线13条、Boot 3 线2条），FS 5条为SBOM子集。当时的官方条件与源码调用链审计登记为 OpenVEX `not_affected`，历史 VEX 过滤后 FS 0 / SBOM 0；CVE-2026-22732 的 Boot 2 monitor 专用链另有官方 eager headers 缓解。这些记录不构成当前工作区的复验或依赖修复证明，也不覆盖消费者应用代码。
2. 所有者已于 2026-12-23 以 ADR-30 取代 ADR-29：2.0 恢复并维护 Boot 2/3/4 三条发布线，发布清单恢复为 `config/release/published-modules.txt` 的 18 个条目（BOM + 17 个模块）。项目不购买商业支持；公开兼容安全补丁优先，无公开补丁时按依赖移除、可选能力隔离、可审计源码修复、剩余风险披露处理。ER-528 当前固定 Trivy 0.58.1 门禁 PASS：raw FS 0、SBOM 18 条（16 CVE / 18 组件），新增 CVE-2026-47889、CVE-2026-59414（Boot 2/3 各一条）；OpenVEX v2 共16 statements精确覆盖18组件，filtered FS/SBOM 0，secret 0。新CVE已核查官方公告和源码，Boot2/3 trailing-slash授权负例各2项通过；无公开同线升级，未伪造依赖修复，不借 VEX、依赖隔离或缩减发布物冒充清零。
3. 真实 PGP 签名、Maven Central staging、远程 CI/required checks、私密漏洞报告渠道、生产 owner/namespace 尚未完成或确认。
4. 真实预生产迁移、Alertmanager 联动、Pod/SIGTERM、容量、滚动升级回滚及备份恢复演练尚未签收。
5. ER-512 的统一不可变双 commit 验收已通过；正式 release 间升级、真实 v2 和预生产滚动证据仍未完成，不能用 Git revision 测试替代这些证据。
6. 当前 33 项目全 reactor JDK 17 `clean install`（未加 quality）与 20 项目 `-Pquality,release-artifacts clean verify` 全部 SUCCESS；完整 SBOM 168 components，官方 CycloneDX 1.6 schema/invariants PASS，许可证 169/169 PASS；可复现验证最终为 `PASS: 78 artifacts are byte-for-byte reproducible.`。
7. API compatibility 已执行 exit 0，为首版 `BOOTSTRAP: Revapi NOT RUN`，不是跨版本 Revapi PASS；`verify-failure-matrix.sh boot` PASS（3 real test reports），Boot 2/3/4 `EasyRedisGenerationRefreshIT` 各 1 test、0 failure/error/skipped。当前候选完整 Docker 与 24 小时 soak 已通过，但正式性能矩阵三次均未通过 `sync-1/64` 的 5% 开销门槛：第一次吞吐 0.259% / p50 5.598%，第二次吞吐 48.872% / p50 44.599%，第三次吞吐 5.387% / p50 2.293%；任一指标达到 5% 即失败，必须在干净 CI runner 重跑。ER-528 本地实施与验收已完成，但不等同发布 GO；ER-510 仍因真实签名/Central staging 等未执行不能销账，ER-520/RC 仍因上述硬门禁、外部治理与预生产未完成而保持 NO-GO。

漏洞精确清单和证据见[已知漏洞与处置](../security/known-vulnerabilities.md)，门禁状态见[发布检查单](guide.md)，生产签收项见[生产运行手册](production-checklist.md)。

## 制品与校验信息

**尚未生成可发布的 v2.0.0 制品清单。** 以下项目只能在 RC 转为 GO 后填写，不能用 SNAPSHOT 或本地 revision 制品替代：

- 最终版本、groupId、Git tag 和不可变 RC commit；
- 所有发布 JAR、SBOM、ASC 签名及 SHA-256 清单；
- 两次隔离构建的一致性报告和签名验证结果；
- Central staging 关闭/释放结果及发布后仓库查询证据；
- 与 RC 完全一致的 Release Notes、升级指南和已知问题清单。

## 验证记录摘要

当前 ER-528 工作区已完成：33 项目全 reactor JDK 17 `clean install`（未加 quality）与 20 项目 `-Pquality,release-artifacts clean verify` 全部 SUCCESS；完整 SBOM 168 components、官方 CycloneDX 1.6 schema/invariants PASS、许可证 169/169 PASS；78 个制品双构建逐字节一致；固定 Trivy 0.58.1 raw FS 0 / SBOM 18（16 CVE / 18 组件），OpenVEX v2 过滤后 FS/SBOM 0，secret 0。API compatibility 已执行 exit 0，为首版 `BOOTSTRAP: Revapi NOT RUN`，不是跨版本 Revapi PASS；`verify-failure-matrix.sh boot` PASS（3 real test reports）。

2026-12-25，候选 `b787c9f…` 的完整 `-Pquality,release-artifacts,docker-verify clean verify` 为 33 模块 BUILD SUCCESS，耗时 20:35；242 份 XML 共 1417 tests、0 failure/error、6 个已说明跳过，2026-12-26 又在 `b334209…` 补跑四个 Redis major 的固定 digest 四拓扑矩阵，每版本 93 tests，合计 372 tests、0 failure/error/skipped，全部 PASS。同日在 `a4c677c…` 执行完整故障矩阵，core/components/Boot 分别 3/5/3 份真实报告，共 26 tests（9/14/3）、0 failure/error/skipped，全部 PASS。随后在 `9eb4a62…` 以真实 Chrome 补跑 Boot 3/4 浏览器冒烟，各 1 test、0 failure/error/skipped，BUILD SUCCESS，SPA 渲染、鉴权与零浏览器异常断言通过。2026-12-26，24 小时 soak 真实完成并 PASS：actual=86,403,024ms，四进程 358,289,059 次成功操作、287 次经验证的断连重连、11,380 次采样，JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为 0。正式性能矩阵三次失败：第一次 `sync-1/64` 吞吐 0.259% / p50 5.598%，第二次吞吐 48.872% / p50 44.599%，第三次吞吐 5.387% / p50 2.293%；任一指标达到 5% 即失败。六个 JMH 结果条目已产生，但整体性能门禁仍为 FAIL，须在干净 CI runner 重跑，不以反复重跑挑选通过样本。

历史基线 `5b34bdc…` 已完成不可变 ER-512 验收；2026-12-23 的33模块完整质量/Docker构建为1420 tests、0 failure/error、6个已说明跳过，另有历史1127项测试、四版本Redis四拓扑372项和129制品双构建证据。历史 14 CVE / 15 组件、FS 5 / SBOM 15 与上述数字只属于自己的commit和证据目录，不回改、不外推；最终发布前仍须完成不可变候选复验。

真实发布操作须由项目所有者另行明确授权。准备本文不代表已上传、已签名、已 staging、已 release 或已公开可用。

## 发布范围调整记录（2026-12-23）

### 历史：ADR-29 / ER-527 Boot 4-only（已被 ADR-30 取代）

以下实施与结果仅保留为当时基线的历史证据，不再描述当前发布范围：

- 版本从 `1.0.0-SNAPSHOT` 升为 `2.0.0-SNAPSHOT`；1.x 从未发布 GA，首个公开 GA 计划直接为 2.0.0（当时为 Boot 4 only）。
- 发布模块曾从 17 收缩为 13（`config/release/published-modules.txt`）：移除 `easy-redis-autoconfigure-boot2`、`easy-redis-spring-boot2-starter`、`easy-redis-autoconfigure-boot3`、`easy-redis-spring-boot3-starter`；四者当时设置 `maven.deploy.skip=true`，不进入 BOM、SBOM、API 兼容比较、可复现构建与 Central 发布。
- 当时开发 reactor 保留全部模块（含 legacy 与示例），全量单元/Docker 回归矩阵不变；Boot 2/3 既有测试作为冻结回归运行。

### 当前：ADR-30 / ER-528 三线恢复（本地实施与验收完成，发布仍 NO-GO）

- 2.0.0 尚未发布 GA；Boot 2.7.18 / 3.5.16 / 4.2.0 三条独立 starter 均恢复发布与维护，Boot 4 推荐但不强制迁移。
- 发布清单已恢复 18 项（BOM + 17 个模块），BOM 已恢复 17 项；四个 Boot 2/3 模块已移除本地 deploy.skip，三条 consumer 已进入 workflow，Boot 2/3 consumer 已恢复 BOM import。
- 本轮 33/20 项目构建、完整 SBOM/许可证、78 制品可复现、Trivy/OpenVEX/secret、Boot 2/3 consumer、API 首版 BOOTSTRAP 与 Boot 故障矩阵已复验通过；当前候选完整 Docker 与 24 小时 soak 已通过，正式性能门禁三次失败，须在干净 CI runner 重跑。ER-528 本地实施与验收已完成，但不等同发布 GO；历史证据不回改，ER-510 的真实签名/Central staging 等仍未完成，ER-520 与 RC NO-GO 保持。
