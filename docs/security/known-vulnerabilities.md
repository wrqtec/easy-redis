---
title: 已知漏洞与供应链安全
description: 依赖漏洞处置政策、OpenVEX 边界与 SBOM/Trivy 门禁说明
---

# 已知漏洞与供应链安全

easy-redis 对所有发布物执行 SBOM 生成、Trivy 漏洞/密钥/许可证扫描和 OpenVEX 可达性门禁，不通过缩小扫描范围掩盖风险。完整的供应链安全实践见 [安全指南](index.md)。

## 处置原则

- **公开补丁优先**：发现依赖存在可用且兼容的公开修复版本时优先升级；只有在本仓库不存在可用公开同线补丁、且经过源码可达性核实时，才为对应 CVE 编写 OpenVEX `not_affected` 陈述，并写明成立所需的代码条件。
- **原始与过滤报告同时保留**：Trivy 原始扫描结果（`fs.sarif`、`sbom.sarif`）和 VEX 过滤后的结果同时归档上传，VEX 过滤不删除原始证据，也不代表风险被“修复”。
- **依赖与调用条件变化即复审**：依赖版本升级、相关代码调用链改变或消费者使用方式变化时，必须重新评估并更新 `docs/security/easy-redis.openvex.json`。
- **组件边界透明**：Boot 2/Boot 3 autoconfigure 中的 `spring-web`、`spring-webmvc`、`spring-security-config`、`spring-security-web` 均为 optional，starter 不直接传递这些 Web/Security 依赖；消费端隔离测试通过 `dependency-tree` 负断言校验消费树不含它们。`spring-core`、`spring-expression` 等核心必需依赖仍保留完整扫描与处置记录。
- **支持版本与无商业支持声明**：当前维护 Boot 2.7.18、3.5.16、4.2.0 三条发布线，共享 core、独立装配与 starter。项目不提供商业支持，EOL 线与维护窗口规则见 [维护与安全响应政策](../development/maintenance.md)。

## 查看当前漏洞结论与文件

- OpenVEX 文档：[easy-redis.openvex.json](easy-redis.openvex.json)（仓库内权威路径 `docs/security/easy-redis.openvex.json`，发布 SBOM 与扫描报告随 GitHub Actions / Release 产物提供）。
- 许可证白名单策略：[许可证策略](license-policy.md)。
- 安全公告与漏洞私密报告入口：[GitHub Security Advisories](https://github.com/wrqtec/easy-redis/security)（见根目录 `SECURITY.md`）。

## 门禁复现

```bash
./scripts/verify-trivy.sh target/easy-redis-sbom.json target/trivy
python scripts/verify-vex.py docs/security/easy-redis.openvex.json \
  --raw target/trivy/fs.sarif --raw target/trivy/sbom.sarif \
  --filtered target/trivy/fs.vex.sarif --filtered target/trivy/sbom.vex.sarif
```

脚本缺失 VEX、SARIF 解析失败或存在未经评估的高危/严重项时均以非零退出失败关闭。
