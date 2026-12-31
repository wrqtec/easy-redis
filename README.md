# easy-redis

[![CI](https://github.com/wrqtec/easy-redis/actions/workflows/pr.yml/badge.svg?branch=release%2F2.0.x)](https://github.com/wrqtec/easy-redis/actions/workflows/pr.yml)
[![Maven Central](https://img.shields.io/maven-central/v/io.github.wrqtec/easy-redis-core.svg?label=Maven%20Central)](https://central.sonatype.com/artifact/io.github.wrqtec/easy-redis-core)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)

**easy-redis** 是面向企业应用的 Spring Boot Redis 集成组件：以共享核心 `easy-redis-core` 封装连接池、命令执行、结果未知语义、背压和可观测性，为 **Spring Boot 2.7、3.x 和 4.2** 分别提供独立自动装配与 Starter，并内置分布式锁、限流、幂等、Bloom Filter 和多级缓存组件。

> 语言：文档与示例注释以中文为主，配置键、类名与代码保持英文原文。项目当前采用单人维护者治理模式（详见 [维护与安全响应政策](docs/development/maintenance.md) 与 [生产上线验收清单](docs/release/production-checklist.md)）。

## 核心特性

- **多拓扑统一入口**：支持 Standalone、Master-Replica、Sentinel、Cluster 四种模式；提供分组类型安全的 `EasyRedisClient`（`string()`、`hash()`、`list()`、`set()`、`zset()` 等）以及异步 API 与 `@RedisListener` Pub/Sub。
- **多实例与隔离**：支持命名实例 `easy.redis.instances.<name>`、`@Primary` 路由、`@Qualifier` 精确注入与实例级序列化器定制。
- **诚实的结果语义**：区分同步失败、`UNKNOWN`（超时后结果未知）、背压拒绝和正常业务拒绝；分布式事务返回逐命令真实结果，绝不假装 Redis `EXEC` 回滚。
- **弹性与容量保护**：有界连接池、准入控制背压、超时分级预算、L1 本地缓存与实例级故障隔离（关键实例与非关键实例分离 Readiness）。
- **完整分布式组件**：分布式锁（含 fencing token）、注解式限流、幂等状态机、布隆过滤器、多级缓存（`@EasyCacheable`）与 Resilience4j 集成。
- **可观测性与生命周期**：Micrometer 指标目录、Prometheus 告警规则、Grafana 看板与 Runbook；优雅停机按阶段停止接收、排空在途命令并释放连接。
- **供应链安全与可复现**：发布产物含 GPG 签名、CycloneDX SBOM、OpenVEX 可达性陈述、Trivy 扫描和双隔离构建逐字节一致性校验。

## 模块概览

| 模块 | 作用 |
| --- | --- |
| `easy-redis-core` | 客户端核心、四种拓扑 Ops、连接管理、背压、慢日志、指标与优雅停机（Java 8+ 字节码） |
| `easy-redis-autoconfigure-boot2/3/4` | 对应 Spring Boot 2.7.18 / 3.5.16 / 4.2.0 的独立自动装配、属性绑定与 `@RedisListener` |
| `easy-redis-spring-boot2/3/4-starter` | 各 Boot 版本的一键 Starter（内置 Jackson 序列化） |
| `easy-redis-bom` | 统一版本管理的 Maven BOM（管理 core、starter、组件与序列化模块） |
| `easy-redis-serializer-jackson` / `fastjson2` / `kryo` | 三种可选序列化实现 |
| `easy-redis-lock` / `ratelimit` / `idempotency` / `bloom` / `cache` / `resilience4j` | 分布式功能组件 |
| `easy-redis-monitor` | 默认关闭、强制角色鉴权的只读监控 API 与本地 SPA（单进程视图） |
| `easy-redis-test-support` | 测试辅助工具 |

## 快速开始

以 Spring Boot 4.2.0 为例（Boot 3.5.16 或 Boot 2.7.18 项目只需把 starter 换成对应的 `easy-redis-spring-boot3-starter` 或 `easy-redis-spring-boot2-starter`，切勿混用）：

1. 引入 BOM 与 Starter：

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

2. 配置 `application.yml`（需要 Redis 6+ ACL 时填写 `username` / `password`）：

```yaml
easy:
  redis:
    mode: standalone
    nodes: 127.0.0.1:6379
```

3. 注入客户端读写数据：

```java
import io.github.easyredis.core.ops.EasyRedisClient;
import org.springframework.stereotype.Service;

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

完整多实例、序列化、Pub/Sub 与 Readiness 配置见 [快速开始](docs/getting-started/quickstart.md)。

## 本地构建

- JDK 17（主构建；Core 与 Boot 2 通过 `release=8` 产出 Java 8 字节码），Docker 仅在执行真实 Redis 测试时需要。
- 质量门禁：`./mvnw clean verify`
- 含 Docker 四拓扑 TCK 与故障验收：`./mvnw -Pquality,docker-verify clean verify`
- 详细 Profile、兼容测试与打包说明见 [工程构建](docs/development/build.md)。

## 文档导航

- [文档首页](docs/README.md)
- [组件与功能概览](docs/introduction/overview.md) · [兼容性矩阵](docs/introduction/compatibility.md) · [限制说明](docs/introduction/limitations.md)
- [快速开始](docs/getting-started/quickstart.md)
- [配置参考](docs/configuration/index.md)
- [迁移指南](docs/features/migration.md) · [序列化迁移](docs/features/serializer-migration.md)
- [部署指南](docs/operations/deployment.md) · [监控与告警](docs/operations/monitoring.md) · [指标目录](docs/operations/metrics-catalog.md) · [故障排查](docs/operations/troubleshooting.md) · [FAQ](docs/operations/faq.md)
- [安全指南](docs/security/index.md) · [已知漏洞与供应链安全](docs/security/known-vulnerabilities.md) · [许可证策略](docs/security/license-policy.md)
- [工程构建](docs/development/build.md) · [维护与安全响应政策](docs/development/maintenance.md)
- [Release Notes](docs/release/release-notes.md) · [发布指南](docs/release/guide.md)

## 参与贡献与安全

- 贡献流程、代码风格与 PR 门禁见 [CONTRIBUTING.md](CONTRIBUTING.md)。
- 请勿在公开 Issue 中披露未修复的安全漏洞，报告渠道见 [SECURITY.md](SECURITY.md)。

## 许可证

本项目基于 [Apache License 2.0](LICENSE) 开源。再分发时请同时保留 [NOTICE](NOTICE) 与 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) 中的第三方声明。
