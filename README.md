# easy-redis

面向 Spring Boot 2.7 / 3.x 的 Lettuce-only Redis starter，目标是统一 Standalone、Sentinel、Cluster 与 Master/Replica，并提供明确失败语义的多实例客户端、锁、限流、幂等、Bloom Filter 和缓存组件。

## 当前状态

当前处于 **M1 收尾 / v0.1 发布候选准备**（ER-152）。Core 已实现：四种部署模式（Standalone、Sentinel、Cluster、Master/Replica）的连接与配置模型、按数据结构分组的 Ops、pipeline、单 slot 约束的 Cluster 事务、SCAN 会话、脚本、Pub/Sub、容量背压、慢日志、Micrometer 指标目录 v2、健康检查与优雅停机；Boot 2.7 / 3.x 自动装配、readiness 与 `@RedisListener` 已落地；序列化提供 Jackson（默认）、fastjson2、Kryo 三种实现。锁/缓存/监控组件仍是空壳（M2+）。设计见 [docs/design.md](docs/design.md)，实施任务见 [docs/tasks.md](docs/tasks.md)。

- 快速开始：[docs/quickstart.md](docs/quickstart.md)；配置全集：[docs/config.md](docs/config.md)；已知限制：[docs/limitations.md](docs/limitations.md)。
- Core 与 Boot 2.7：Java 8 字节码基线。
- Boot 3.x：Java 17 字节码基线。
- 主构建：JDK 17；额外 CI 使用 JDK 21 和 JDK 25。
- Spring Boot 4：首版明确不支持。
- 开发坐标：`io.github.easyredis`；正式发布前必须替换为真实 GitHub Owner 对应的坐标。发布检查单与门禁状态见 [docs/release.md](docs/release.md)。

## 构建

```bash
JAVA_HOME=/path/to/jdk-17 ./mvnw clean verify
```

Windows 使用 `mvnw.cmd`。首次构建需要访问 Maven Central。默认启用 `quality`；`-Pjava17-modules` 自动在 JDK 17+ 激活 Boot 3 和对应示例。

```bash
# 只编译、不运行测试（不能作为质量验收通过）
./mvnw clean verify -DskipTests

# 启用真实 Redis 集成测试（需要可用 Docker）
./mvnw -Pdocker-verify verify
```

详细质量、发布和消费端契约见 [docs/build.md](docs/build.md)。`examples/` 下的 smoke 模块只做装配烟雾验证；含真实 Redis 的可运行示例随 ER-150（四模式 TCK）交付。

## 许可

Apache License 2.0，见 [LICENSE](LICENSE)。真实版权 Owner、GitHub URL、SCM 与 Maven Central namespace 仍是外部发布参数，不会用虚构身份替代。
