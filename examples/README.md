# Easy Redis 示例

示例是可实际启动的 Spring Boot 3 应用（Java 17），展示 Easy Redis 的核心用法。每个示例包含：

- `src/main/resources/application.properties`：面向本地 Redis 的默认配置；
- 一个启动时运行的 demo（`ApplicationRunner`）；
- 冒烟测试（surefire，无需 Redis）：context 骨架可起 + 装配 bean 存在；
- 集成测试 `*IT`（failsafe，`-Pdocker-verify`）：对 Testcontainers 真实 Redis 端到端验证。**Docker 缺席时 fail closed**（报错并提示安装 Docker），绝不 skip/mock。

## 示例清单

| 模块 | 场景 | 关键点 |
| --- | --- | --- |
| `simplest` | 最简单实例：单实例 string 读写 | `easy.redis.mode/nodes/key-prefix`，注入 primary `EasyRedisClient` |
| `named-multi-instance` | 命名多实例 + primary 别名 | `easy.redis.instances.{cache,analytics}.*`、`primary-instance=cache`、`@EasyRedisInstance("cache")` 注入、按实例 key-prefix 隔离 |
| [`multi-tenant`](multi-tenant/README.md) | 动态租户前缀 / 独立命名实例 | alpha/beta 白名单、REST/H2/Redis 隔离、显式异步传播、TTL、真实 Redis 两种模式验收 |
| `cluster` | Cluster 模式读写 + 跨 slot 显式 API | `mode=cluster`、hash tag 同 slot 批量、隐式跨 slot 拒绝（`CrossSlotException` / `ER-CMD-003`）、`multiSetAcrossSlots` |
| `pubsub` | `@RedisListener` 收消息 | `channel-prefix` 逻辑通道、专用 Pub/Sub 连接、at-most-once 语义下的重试发布演示 |
| `pipeline` | 回调式 pipeline 批量 | `client.pipeline(commands -> ...)`、`PipelineResult` per-handle outcome、`isFullyResolved` |
| `graceful-shutdown` | SmartLifecycle 停机演示 | `openScope()` 心跳、`easyRedisClientLifecycle` 优雅停机（停收新命令 → 排干 → 关连接）、`shutdown.drain-timeout` |
| [`components`](components/README.md) | 锁、限流、幂等、Bloom、Cache | 同一真实 Standalone Redis 执行五组件并断言结果 |
| [`migration`](migration/README.md) | Spring Data raw value 向独立新 namespace 迁移 | `StringRedisTemplate` 读取旧值/PTTL、应用转换、`EasyRedisClient` 写新值，旧源不变 |

另有 M0 遗留的最小骨架示例 `boot2-smoke`（Java 8 / Boot 2.7）与 `boot3-smoke`（Java 17 / Boot 3.x），仅验证 starter 在两条 Boot 线上的类路径装配。

## 启动方式

前置：本地有可达的 Redis（示例默认 `127.0.0.1:6379`；cluster 示例默认 `127.0.0.1:16379-16381` 三主集群，按实际环境改 `application.properties` 的 `easy.redis.nodes`）。

```bash
# 构建后运行任一示例（以 simplest 为例）
./mvnw -q -pl examples/simplest -am install -DskipTests
cd examples/simplest && ../../mvnw spring-boot:run
# 或：java -jar target/easy-redis-example-simplest-2.0.0-SNAPSHOT.jar
```

启动日志中可看到各 demo 的读写结果；`graceful-shutdown` 示例在收到 SIGTERM 时演示优雅排干。

## 测试

```bash
# 冒烟测试（无需 Docker）
./mvnw -pl examples/simplest test

# 集成测试（需要 Docker；缺席即报错 fail closed）
./mvnw -Pdocker-verify -pl examples/simplest verify
```

每个 demo runner 都有开关（默认开启），便于只验证装配：`example.simplest.demo.enabled`、`example.multi.demo.enabled`、`example.cluster.demo.enabled`、`example.pubsub.publisher.enabled`、`example.pipeline.demo.enabled`、`example.shutdown.demo.enabled`、`example.migration.demo.enabled`。

## 边界与已知缺口

- 示例不复制内部实现类，只消费 starter 的公共 API 与自动配置。
- Boot 线：上述场景示例以 Boot 3 为主；`boot2-smoke` 保持 Boot 2.7 类路径验证。boot2-starter 不能出现在 Boot 3 示例，反之亦然。
- **已知缺口（autoconfigure）**：Testcontainers 的 Cluster/Sentinel 容器对客户端 announce 的是容器网络别名（`alias:6379`），宿主机不可解析。core 侧通过 lettuce `ClientResources` 的 `SocketAddressResolver` 映射（见 `easy-redis-core` TCK）；autoconfigure 目前**没有**注入自定义 `ClientResources`/`SocketAddressResolver` 的扩展点，因此 `cluster` 示例的 IT 只验证 cluster 模式装配与启动（demo 关闭），真实 cluster 读写与跨 slot 行为由 core TCK（`ClusterCoreClientContractIT`）端到端覆盖。
