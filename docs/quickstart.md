# 快速开始（v0.1）

目标：十分钟左右在 Spring Boot 3 应用里完成第一次读写，并了解多实例与 Pub/Sub 接线。Boot 2.7 差异见文末。

> **占位坐标提醒**：v0.1 之前发布坐标仍是开发占位 `io.github.easyredis`，版本 `1.0.0-SNAPSHOT`；本文示例中的坐标在真实发布时替换为真实 Owner 坐标（见 [release.md](release.md)）。
>
> **前置**：JDK 17+（Boot 3）或 JDK 8+（Boot 2.7）；一个可连的 Redis（本地 `127.0.0.1:6379` 即可，standalone 模式）。

## 1. 引入依赖（Spring Boot 3，主线）

```xml
<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>io.github.easyredis</groupId>
            <artifactId>easy-redis-bom</artifactId>
            <version>1.0.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>

<dependencies>
    <dependency>
        <groupId>io.github.easyredis</groupId>
        <artifactId>easy-redis-spring-boot3-starter</artifactId>
    </dependency>
</dependencies>
```

Starter 已传递 `easy-redis-core` 与默认序列化器 `easy-redis-serializer-jackson`（替换序列化器见第 5 节）。

## 2. 最小配置

`application.yml`：

```yaml
easy:
  redis:
    mode: standalone
    nodes: 127.0.0.1:6379
```

只有这两个键是起步必需的；`mode` 省略时默认 `standalone`。全部属性（默认值、取值范围、脱敏规则）见 [config.md](config.md)。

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
    mode: standalone
    nodes: 127.0.0.1:6379
    instances:
      session:
        mode: standalone
        nodes: 127.0.0.1:6380
    primary-instance: session
```

- 顶层键定义 `default` 实例；`easy.redis.instances.<name>.*` 定义命名实例，**命名实例不继承顶层任何值**（实例名须匹配 `[a-z][a-z0-9-]*`，保留名 `default`、`manager` 不可用）。
- Bean 命名约定：default 实例 → `easyRedisClient`；命名实例 `session` → `sessionRedisClient`。
- 注入命名实例：`@Qualifier("sessionRedisClient") EasyRedisClient redis`。
- `easy.redis.primary-instance=session` 把 `session` 的 bean 标记为 `@Primary` 并追加别名 `easyRedisClient`——未加限定符的注入即路由到 `session`。
- 未显式配置 primary 时，名为 `default` 的实例自动成为 primary；纯命名实例配置下没有 `easyRedisClient`（注入必须带限定符）。

出处：`easy-redis-autoconfigure-boot3` 的 `EasyRedisClientRegistrar`（bean 命名与 primary/别名注册）与 `EasyRedisAutoConfigurationTests`（限定符注入、别名断言）；程序化访问可用 `io.github.easyredis.core.instance.InstanceRegistry`（`get(String)` / `getPrimary()` / `hasPrimary()`）。

## 5. 序列化器

序列化器**不是配置属性**，由 bean/SPI 决定：

- 两个 starter 默认带入 Jackson（自动注册 bean `easyRedisJacksonSerializer`）。
- 换用 fastjson2 或 Kryo：引入对应模块（`easy-redis-serializer-fastjson2` / `easy-redis-serializer-kryo`），并声明自己的 `EasyRedisSerializer` bean 覆盖默认（Kryo 必须通过 `KryoEasyRedisSerializer.builder().register(...)` 显式注册类）。
- 单实例定制：用 `@EasyRedisInstance("session")` 限定符声明实例级 `EasyRedisSerializer` bean。
- 类路径上没有任何序列化器时启动 fail fast，并提示添加序列化模块（`EasyRedisClientFactoryBean`）。

注意：设计文档中的 `serializer: jackson` 示意行**不是**有效配置键，v0.1 没有该属性。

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

关键实例（`critical=true`，默认）探活 `DOWN`/`UNKNOWN` 时 readiness 返回 503；`DEGRADED` 或非关键实例失败保持 200。easy-redis 不会自动加入任何 health group。排查路径见 [observability/runbook.md](observability/runbook.md)。

## 8. Spring Boot 2.7 差异

| 维度 | Boot 3（主线） | Boot 2.7 |
|---|---|---|
| Starter | `easy-redis-spring-boot3-starter` | `easy-redis-spring-boot2-starter` |
| JDK 基线 | 17 | 8 |
| 注解包 | `io.github.easyredis.autoconfigure.boot3.RedisListener` | `io.github.easyredis.autoconfigure.boot2.RedisListener`（属性相同） |
| 装配注册 | `@AutoConfiguration` + `AutoConfiguration.imports` | `@Configuration` + `META-INF/spring.factories` |
| 配置键 | 完全相同（同一 `easy.redis` 树、`EasyRedisSpec` 绑定） | 相同 |

用法（配置、注入、`@RedisListener`、多实例）两条线一致。Spring Boot 4 首版明确不支持（见 [limitations.md](limitations.md)）。

## 9. 验证环境的最小烟雾示例

仓库自带 smoke 模块（`examples/boot3-smoke`、`examples/boot2-smoke`）用于装配烟雾验证；含真实 Redis 的可运行示例（多实例、Cluster、Pub/Sub、Pipeline、优雅停机）是 ER-150 的交付物，随四模式 TCK 一起提供。
