---
title: 安全政策
description: 支持版本范围与私密漏洞报告渠道
---

# 安全政策

感谢你帮助提升 easy-redis 的安全性。请勿通过公开 Issue、Pull Request、Discussion 或社交媒体公开未修复漏洞的利用细节、PoC、凭据或受影响生产环境信息。

## 支持版本

当前维护范围以 [维护、EOL 与安全响应政策](docs/development/maintenance.md) 为权威依据：

| 发布线 | Spring Boot 基线 | 支持状态 |
| --- | --- | --- |
| `2.0.x`（2.x 最新维护线） | Boot 2.7.18 / 3.5.16 / 4.2.0（各自独立 Starter） | 支持缺陷与安全修复；Boot 4 推荐但不强制迁移 |
| 更早 minor（非最新） | 同上一 minor | 自新 minor GA 起 90 个自然日内仅提供严重缺陷与安全修复，届满 EOL |

## 报告漏洞

本项目已在 GitHub 启用 **Private Vulnerability Reporting**。请通过以下私密渠道提交报告：

- **GitHub Security Advisory 新建页**：<https://github.com/wrqtec/easy-redis/security/advisories/new>

报告时请在确保不泄露真实生产凭据的前提下提供：

1. 受影响的 easy-redis 版本、Spring Boot 版本与 JDK 版本；
2. 涉及的配置（脱敏后的 `easy.redis.*`）、拓扑模式（Standalone/Sentinel/Cluster）和 Redis 服务端版本；
3. 最小可复现代码、触发条件、影响范围分析与你的修复建议（如有）；
4. 期望的联系/署名方式（可选择匿名）。

## 响应目标与披露流程

安全负责人由项目所有者 `David Wu` 担任，项目不宣称 7×24 值守。计时从收到包含受影响版本、复现步骤与影响分析的可分析报告开始：

| 严重度 | 首次确认目标 | 后续处理目标 |
| --- | --- | --- |
| 严重 | 1 个工作日（UTC+8 工作日） | 7 个自然日内形成可执行缓解方案为目标 |
| 高危 | 3 个工作日 | 30 个自然日内完成代码修复为目标 |

- 信息不足时我们会通过 Security Advisory 请求补充，严重度调整会说明依据。
- 修复经验证后，会通过 GitHub Security Advisory 协调披露，并视情况申请 CVE；未修复前不公开可利用细节。
- 中低危问题按维护窗口和正常版本计划处理。

## 供应链与依赖安全

- 发布到 Maven Central 的全部制品均通过 GPG 签名，附 CycloneDX SBOM。
- PR、Nightly 和 Release 流水线执行 Trivy 漏洞/密钥/许可证扫描与 OpenVEX 可达性校验，许可证采用显式白名单。
- 详细策略见 [安全指南](docs/security/index.md)、[已知漏洞与供应链安全](docs/security/known-vulnerabilities.md) 与 [许可证策略](docs/security/license-policy.md)。
