---
title: 快速开始
description: 在 Spring Boot 2.7 / 3.x / 4.x 中快速接入 easy-redis 并完成第一次读写
---

# 快速开始

目标：十分钟左右在 Spring Boot 4.2.0 推荐线应用里完成第一次读写，并了解多实例与 Pub/Sub 接线。Boot 2.7.18 / 3.5.16 也是 2.x 发布线，差异见文末；选择迁移到 Boot 4 时见 [迁移指南](../features/migration.md) 第 0 节。

> **前置**：JDK 17+（Boot 4 推荐线）；Boot 3.5.16 同为 JDK 17、Boot 2.7.18 为 JDK 8+；一个可连的 Redis（本地 `127.0.0.1:6379` 即可，standalone 模式）。

## 1. 引入依赖（Spring Boot 4.2.0，推荐线）

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.wrqtec</groupId>
            <artifactId>easy-redis-bom</artifactId>
            <version>2.0.0</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.wrqtec</groupId>
        <artifactId>easy-redis-spring-boot4-starter</artifactId>
    </dependency>
</dependencies>
```

Starter 已传递 `easy-redis-core` 与默认序列化器 `easy-redis-serializer-jackson`（替换序列化器见第 5 节）。Boot 3.5.16 / 2.7.18 的 starter（`easy-redis-spring-boot3-starter` / `easy-redis-spring-boot2-starter`）同属 2.x 发布与维护范围，通过同一 BOM 管理版本；Boot 4 推荐但不强制迁移。不要同时引入多个 Boot starter。

## 2. 最小配置

`application.yml`：

```yaml
easy:
  redis:
    mode: standalone
    nodes: 127.0.0.1:6379
```

只有这两个键是起步必需的；`mode` 省略时默认 `standalone`。全部属性（默认值、取值范围、脱敏规则）见 [配置参考](../configuration/index.md)。

## 3. 第一次读写

注入 `io.github.easyredis.core.ops.EasyRedisClient`（默认实例的 bean 名为 `easyRedisClient`）：

```java
import io.github.easyredis.core.ops.EasyRedisClient;

@Service
public class GreetingService {

    private final EasyRedisClient redis;

    public GreetingService(EasyRedisClient redis) {
        this.redis = redis;
    }

    public String roundTrip() {
        redis.string().set("greeting", "hello");
        return redis.string().get("greeting", String.class);
    }
}
```

签名出处：`io.github.easyredis.core.ops.StringOps`（`easy-redis-core`）——`<T> T get(String key, Class<T> type)`（未命中返回 `null`）、`void set(String key, Object value)`、`void set(String key, Object value, Duration ttl)`。

操作分组（不是 `opsForValue()` 风格）：`string()`、`hash()`、`list()`、`set()`、`zset()`、`geo()`、`hyperLogLog()`、`script()`、`pubSub()`、`scan()`、`keys()`，以及 `healthChecker()` 和 `async()`（`io.github.easyredis.core.ops.EasyRedisClient`）。

## 4. 多实例与 primary 别名

```yaml
easy:
  redis:
    instances:
      session:
        mode: standalone
        nodes: 127.0.0.1:6380
    primary-instance: session
```

- `easy.redis.instances.<name>.*` 定义命名实例，**命名实例不继承顶层任何值**（实例名须匹配 `[a-z][a-z0-9-]*`，保留名 `default`、`manager` 不可用）。顶层 `nodes` 等连接键才会创建 `default` 实例；本例只有 `session`。
- Bean 命名约定：default 实例 → `easyRedisClient`；命名实例 `session` → `sessionRedisClient`。
- 注入命名实例：`@Qualifier("sessionRedisClient") EasyRedisClient redis`。
- `easy.redis.primary-instance=session` 把 `session` 的 bean 标记为 `@Primary`，并在名称未占用时追加别名 `easyRedisClient`——未加限定符的注入即路由到 `session`。
- **不要同时配置顶层 `nodes` 和 `primary-instance: session`**：前者已经占用 `easyRedisClient`，Boot 2/3/4 都会因别名冲突 fail-fast。需要 default Primary 时省略 `primary-instance`，并用限定符注入 `sessionRedisClient`。
- 未显式配置 primary 时，default 自动成为 primary；纯命名实例且未指定 primary 时没有 `easyRedisClient`，注入必须带限定符。

出处：`easy-redis-autoconfigure-boot3` 的 `EasyRedisClientRegistrar`（bean 命名与 primary/别名注册）与 `EasyRedisAutoConfigurationTests`（限定符注入、别名断言）；程序化访问可用 `io.github.easyredis.core.instance.InstanceRegistry`（`get(String)` / `getPrimary()` / `hasPrimary()`）。

## 5. 序列化器

序列化器**不是配置属性**，由 bean/SPI 决定：

- 三个 starter 默认带入 Jackson（自动注册 bean `easyRedisJacksonSerializer`）。
- 换用 fastjson2 或 Kryo：引入对应模块（`easy-redis-serializer-fastjson2` / `easy-redis-serializer-kryo`），并声明自己的 `EasyRedisSerializer` bean 覆盖默认（Kryo 必须通过 `KryoEasyRedisSerializer.builder().register(...)` 显式注册类）。
- 单实例定制：用 `@EasyRedisInstance("session")` 限定符声明实例级 `EasyRedisSerializer` bean。
- 类路径上没有任何序列化器时启动 fail fast，并提示添加序列化模块（`EasyRedisClientFactoryBean`）。

注意：`serializer: jackson` 不是有效配置键，更换序列化器应通过依赖和 `EasyRedisSerializer` Bean。

## 6. Pub/Sub：`@RedisListener`

```java
import io.github.easyredis.autoconfigure.boot3.RedisListener;

@Component
public class EventListeners {

    @RedisListener(channels = "events")
    void onMessage(String payload) {
        // String 收 UTF-8 文本；byte[] 收原始字节；其他类型走实例序列化器
    }
}
```

- 属性：`value`/`channels`（互为别名，至少一个）、`instance`（空 = primary 实例；`"default"` 显式选 default 实例）。
- 方法必须返回 `void`；参数可为反序列化负载、`PubSubMessage`，或二者兼有。
- 语义：**at-most-once**——离线/重连期间发布的消息丢失，无确认与重投；单监听器异常被隔离，同 channel 保序。
- 接线：Boot 层注册静态 `RedisListenerAnnotationBeanPostProcessor`（bean 名 `easyRedisListenerAnnotationBeanPostProcessor`），经 `client.pubSub().subscribe(...)` 订阅，不需要 container factory。

出处：`easy-redis-autoconfigure-boot3` 的 `RedisListener`、`RedisListenerAnnotationBeanPostProcessor` 与其装配测试。

## 7. Readiness（可选但推荐）

```yaml
management:
  endpoint:
    health:
      group:
        readiness:
          include: readinessState,easyRedis
```

关键实例（`critical=true`，默认）探活 `DOWN`/`UNKNOWN` 时 readiness 返回 503；`DEGRADED` 或非关键实例失败保持 200。easy-redis 不会自动加入任何 health group。排查路径见 [observability/runbook.md](../observability/runbook.md)。

## 8. Spring Boot 版本差异

| 维度 | Boot 4.2.0（推荐线） | Boot 3.5.16（发布线） | Boot 2.7.18（发布线） |
|---|---|---|---|
| Starter | `easy-redis-spring-boot4-starter` | `easy-redis-spring-boot3-starter` | `easy-redis-spring-boot2-starter` |
| JDK 基线 | 17 | 17 | 8 |
| 注解包 | `io.github.easyredis.autoconfigure.boot4.RedisListener` | `io.github.easyredis.autoconfigure.boot3.RedisListener` | `io.github.easyredis.autoconfigure.boot2.RedisListener`（属性相同） |
| 装配注册 | `@AutoConfiguration` + `AutoConfiguration.imports` | 同左 | `@Configuration` + `META-INF/spring.factories` |
| 配置键 | 完全相同（同一 `easy.redis` 树、`EasyRedisSpec` 绑定） | 相同 | 相同 |

用法（配置、注入、`@RedisListener`、多实例）三条线一致。Boot 4 只认证 **4.2.0 / Java 17 / Lettuce 7.8.0.RELEASE** 的独立 starter 组合；Boot 2/3/4 starter 互斥，不能通过混用 starter 或只覆盖一个版本属性升级（见 [限制说明](../introduction/limitations.md)）。三条线均纳入 2.x 发布与维护范围（ADR-30），Boot 4 推荐但不强制迁移；2.0.0 的发布与维护窗口以正式制品在 Maven Central 公开可用为准。

## 9. 可运行示例

以下示例由 JDK 17 reactor 构建；Surefire 验证无 Redis 装配，Failsafe 通过 Testcontainers 执行真实 Redis 集成测试：

```bash
# 全量非 Docker 门禁
./mvnw --batch-mode --no-transfer-progress -Pquality clean verify

# 全量真实 Redis 验收；Docker 不可用时 fail-closed
./mvnw --batch-mode --no-transfer-progress -Pquality,docker-verify clean verify
```

- [simplest](../../examples/simplest)：最小 Boot 3 客户端与 String/JSON。
- [named-multi-instance](../../examples/named-multi-instance)：命名实例、限定符和 Primary。
- [pubsub](../../examples/pubsub)：Pub/Sub 在线发布订阅。
- [pipeline](../../examples/pipeline)：批量命令及完全解析结果。
- [components](../../examples/components/README.md)：锁、限流、幂等、Bloom、Cache 的真实调用和断言。
- [graceful-shutdown](../../examples/graceful-shutdown)：优雅退出。

Cluster 示例目前只验证装配；真实 Cluster CRUD 由 core 的 `ClusterCoreClientContractIT` 覆盖，不要把示例 wiring 测试称为完整 Cluster 功能验收。文档中的 Java 短片段不是独立编译门禁；上述真实 Java 示例源码由 Maven 编译和测试。

更多配置见 [配置参考](../configuration/index.md)，组件语义见 [组件指南](../introduction/overview.md)，生产部署见 [部署指南](../operations/deployment.md)，异常定位见 [排障指南](../operations/troubleshooting.md)。
