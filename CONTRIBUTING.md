---
title: 贡献指南
description: 如何搭建开发环境、遵守代码风格并提交 PR
---

# 贡献指南

感谢关注 easy-redis。本仓库采用公开 PR 与自动化硬门禁驱动的协作方式，所有合并到 `release/*` 或 `master` 的变更都必须经过 CI 验证。

## 开发环境

- **JDK 17**：主构建必须显式设置 `JAVA_HOME` 指向 JDK 17；Core 与 Boot 2 模块通过 `--release 8` 生成 Java 8 字节码，Boot 3 / Boot 4 模块要求 JDK 17+。
- **Maven**：无需预装，使用仓库自带的 `./mvnw`（Windows 为 `mvnw.cmd`）。
- **Docker**：仅在运行 `-Pdocker-verify`（真实 Redis Standalone / Master-Replica / Sentinel / Cluster 测试与故障注入）时需要；Docker 不可用时应如实说明未执行，不得静默跳过冒充通过。

## 模块与代码结构

源码模块划分见 [组件与功能概览](docs/introduction/overview.md) 和根 `pom.xml`。本仓库维持如下分层约束：

- `easy-redis-core` 不依赖任何 Spring Boot 自动装配模块，也不绑定 Web 框架。
- Boot 2 / 3 / 4 三个 autoconfigure 模块相互隔离、共享 `easy-redis-core`，不允许混用 starter。
- 源文件必须带 Apache-2.0 许可证头（由 Mycila License 插件校验），格式遵循 Spring Java Format。

## 本地验证命令

提交前请在本地运行（将 `<boot>` 替换为你改动的模块，如 `easy-redis-core`）：

```bash
# 格式化与许可证头整理（修改格式前先运行）
./mvnw -Pquality spring-javaformat:apply
./mvnw -Pquality license:format

# 指定模块测试（含其依赖模块）
./mvnw --batch-mode --no-transfer-progress -pl <boot> -am test

# 完整质量门禁（Checkstyle/PMD/SpotBugs/ArchUnit/Revapi/Invoker 消费测试等）
./mvnw --batch-mode --no-transfer-progress -Pquality clean verify

# 含 Docker 的真实 Redis 集成测试
./mvnw --batch-mode --no-transfer-progress -Pquality,docker-verify clean verify
```

更多 Profile 边界与 Lettuce 兼容矩阵说明见 [工程构建与质量门禁](docs/development/build.md)。

## 提交 PR 规则

1. 从目标发布分支（当前为 `release/2.0.x`）或主干分支拉出 `fix/<issue>-<topic>` 或 `docs/<topic>` 分支，禁止直接向 `master` 或受保护的 `release/*` 推送。
2. Commit message 使用清晰的类型前缀（`fix:`、`feat:`、`docs:`、`chore:` 等），并在描述中写明改动原因、测试执行结果与未执行的验证项。
3. PR 必须关联 Issue（安全漏洞请走 [SECURITY.md](SECURITY.md) 的私密渠道，不要开公开 Issue）。
4. 目标为 `release/*` 的 PR 启用 **11 项 required status checks**（strict 模式），全部通过后方可合并；目标为 `master` 的 PR 还须满足独立分支保护审批规则。规则不允许通过绕过或临时放宽门禁合入失败变更。
5. 若 CI 因 Maven Central 下载失败等外部瞬时原因失败，须在对应 workflow run 已结束后重跑失败 job，并如实记录；真实断言失败不得以重跑掩盖。

## 文档约定

- 用户文档位于 `docs/` 分层目录，入口为 [docs/README.md](docs/README.md)，风格遵循 [README.md](README.md) 中的“标题 + 一句话定位 + 表格/代码”结构。
- 所有内部相对链接和锚点必须真实存在；已发布的配置键、指标名称和错误码变更必须同步更新对应参考文档。
