---
title: 第三方与许可证
description: 外部依赖来源、NOTICE 归属与许可证复核要求
---

# 第三方与许可证

主项目使用 Apache License 2.0；源码头由 Mycila License 插件校验，发布 JAR 携带 `META-INF/LICENSE`、`META-INF/NOTICE` 和 `META-INF/THIRD-PARTY-NOTICES.md`。完整许可见根目录 [LICENSE](../../LICENSE)，版权声明见 [NOTICE](../../NOTICE)，直接依赖归属与上游来源见 [THIRD-PARTY-NOTICES.md](../../THIRD-PARTY-NOTICES.md)。

## 主要外部来源

- Spring Boot / Spring Framework：构建与自动装配兼容目标，许可证以其发行制品为准。
- Lettuce：Redis 客户端与 Netty 传输；core 的编译基线由构建属性精确管理。
- Testcontainers、Toxiproxy：仅用于非发布测试设施。
- Spring Java Format、Checkstyle、ArchUnit、Revapi、CycloneDX、Trivy：质量、兼容与供应链工具。

这里不是完整依赖 NOTICE 或 SBOM 的替代品。每次发布以 CycloneDX SBOM、Maven 依赖树和各依赖发行制品中的许可证为准确认再分发义务；不得仅因依赖采用常见许可证就省略检查。
