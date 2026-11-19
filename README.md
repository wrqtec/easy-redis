# easy-redis

面向 Spring Boot 2.7 / 3.x 的 Lettuce-only Redis starter，目标是统一 Standalone、Sentinel、Cluster 与 Master/Replica，并提供明确失败语义的多实例客户端、锁、限流、幂等、Bloom Filter 和缓存组件。

## 当前状态

当前处于 **M0 工程与质量基础设施阶段**。发布模块目前只有模块、依赖和制品契约，**尚无生产 API、连接功能或组件实现**。设计见 [docs/design.md](docs/design.md)，实施任务见 [docs/tasks.md](docs/tasks.md)。

- Core 与 Boot 2.7：Java 8 字节码基线。
- Boot 3.x：Java 17 字节码基线。
- 主构建：JDK 17；额外 CI 使用 JDK 21 和 JDK 25。
- Spring Boot 4：首版明确不支持。
- 开发坐标：`io.github.easyredis`；正式发布前必须替换为真实 GitHub Owner 对应的坐标。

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

详细质量、发布和消费端契约见 [docs/build.md](docs/build.md)。M0 没有把示例宣称为可运行 Redis 客户端；示例将在 M1 自动配置完成后获得上下文与最小 Redis 烟雾测试。

## 许可

Apache License 2.0，见 [LICENSE](LICENSE)。真实版权 Owner、GitHub URL、SCM 与 Maven Central namespace 仍是外部发布参数，不会用虚构身份替代。
