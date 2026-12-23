# v2.0.0 RC 硬门禁评审

> **结论：NO-GO，未发布。** 本文是 2026-12-23 的 RC 评审准备稿，不是风险接受、RC 通过或发布授权。当前仍为 `2.0.0-SNAPSHOT`，最终候选 commit、真实 groupId/Owner、tag、签名和 staging 均未确定。

## 1. 当前门禁状态

历史结果只证明其对应 commit；新增源码、脚本或文档后必须在唯一候选 commit 上重跑受影响门禁。

| 门禁 | 当前状态 | 证据与阻断 |
| --- | --- | --- |
| 完整质量/API/装配 | PASS（分 commit 留证） | `5cd27b1…` 33模块完整Docker构建1420 tests、0 failure/error、6个已说明跳过；`5b34bdc…` 仓库外质量/发布双构建通过，后续仅测试与文档变化 |
| Redis 版本/拓扑/故障 | 已有分 commit 证据 | `5cd27b1…` 完整 Docker 构建通过；Redis 5/6/7/8 四拓扑属于更早对应 commit，性能/soak 专项未启用 |
| 升级、回滚、混合版本 | 不可变双 commit PASS；正式发布待验 | `9180b2a… → 5b34bdc…`：Boot 2 Standalone 三阶段与 Boot 3 三拓扑五阶段全 PASS，证据 `target/upgrade-compatibility/20261223T104127Z-5854/`；正式 release、Linux/预生产仍未完成 |
| 漏洞处置 | PASS（OpenVEX 源码处置；依赖未修复） | 14 CVE / 15 组件命中均有精确 PURL 的 not_affected 结论；raw FS 5 / SBOM 15 保留，VEX 过滤后 FS 0 / SBOM 0。新增、过期或不匹配 VEX 失败关闭；CVE-2026-22732 仅为 Boot 2 monitor 链局部缓解，不是消费者通用保证 |
| 密钥泄露 | PASS（当前代码基线） | 2026-12-23 最终候选复扫实际执行，`secret.sarif` 0 finding；SHA-256 与此前报告一致，不替代外部密钥管理审查 |
| SBOM / 许可证 | PASS（当前代码基线） | 2026-12-23 最终候选重建：SBOM schema/发布不变量通过，169/169 许可证 PASS；SBOM SARIF 与此前15条报告逐字节一致 |
| 可复现构建 | PASS（当前代码基线） | `5b34bdc…` 仓库外 archive 双构建、129 制品逐字节一致；`target/reproducible-5b34bdc-20261223T105303Z/report/`；不替代跨平台或签名 |
| PGP / SBOM 签名 | 未执行 | 无真实签名和验签报告；fail-closed 脚本不是签名 |
| Central staging | 未执行 | `autoPublish=false`；无真实 staging 关闭/释放证据 |
| 迁移与生产演练 | 未执行 | GO-01～GO-16、Alertmanager、Pod/SIGTERM、容量、滚动升级、备份恢复和 A/B 签收均未完成 |
| 发布治理 | 未执行 | 外部 required checks、私密漏洞渠道和真实 owner/namespace 未确认 |
| Release Notes / 升级指南 | 草案已准备 | [v2.0.0 Release Notes 草案](release-notes-v2.0.md)（含 Boot 2/3 → Boot 4 迁移指南），不是正式公告 |
| 基线切换（ADR-29 / ER-527） | 已决策，本地验证通过 | 2.0 起仅 Boot 4 主线发布（14 模块含 BOM，`config/release/published-modules.txt`）；JDK 17 全量 33 项目与发布物收缩 16 项目构建通过，SBOM 无 legacy 模块与旧漏洞版本；Boot 2/3 legacy 冻结不进发布物，15 条原始发现与 OpenVEX 证据永久保留；发布物原始扫描须在新候选 commit 复验（本机无 Trivy，待 CI） |

## 2. 发布 workflow 的强制边界

`.github/workflows/release.yml` 的签名 job 依赖质量/供应链、可复现构建和升级兼容 job。升级 job 要求两个完整 40 位 commit，new 必须等于不可变 release tag commit，并执行 Boot 2 Standalone 三阶段与 Boot 3 三拓扑五阶段。workflow 尚未在 GitHub 实际运行，静态接线不能记为 CI 通过。

即使 workflow 全绿，本文列出的预生产和外部治理项仍需实际证据；本地文件、口头确认或自动生成的“PASS”不能替代项目所有者授权。

## 3. 转为 GO 的必要条件

1. 所有硬门禁在同一不可变 RC commit 上通过；任何例外必须关联具体 finding、影响、补偿措施、具名风险接受人、到期日和后续任务。
2. 真实版本、groupId、GitHub Owner、Central namespace、GPG 和 Central 凭据已配置并通过 fail-closed 预检。
3. 签名、验签、SBOM、许可证、可复现、升级/回滚、故障、性能、soak 和 staging 证据与 RC 摘要一致。
4. 目标预生产演练由执行人 A、独立复核人 B 和业务负责人签收；外部 required checks 与私密漏洞渠道实际可用。
5. Boot 2/3 的 EOL 策略已由所有者决策（2026-12-23，ADR-29：legacy 冻结、不再发布）；OpenVEX 只处置当前源码可达性，不能替代长期依赖维护或消费者应用审查。
6. 项目所有者明确授权发布；未获得授权前不得运行真实签名、上传、staging 或公开发布。

## 4. 仍需要外部提供的输入

- 最终版本、真实 groupId/Owner/SCM/Central namespace；
- GPG、Central、发布环境和受保护分支/required check 配置；
- 目标预生产环境、变更单、执行人 A/B、业务负责人及验收阈值；
- Boot 2/3 的 EOL 决策已完成（ADR-29：legacy 冻结）；当前 VEX 只覆盖已审计源码路径，不覆盖消费者扩展或应用自身代码；
- 正式发布指令。本文不会代填这些输入，也不会代替所有者批准。
