---
title: 兼容性矩阵
description: JDK、Spring Boot、Lettuce、Netty 与 Redis 服务端认证版本基线
---

# 兼容性矩阵

easy-redis 采用共享 `easy-redis-core` 加三条独立 Spring Boot 自动装配线的结构。下表为 2.0.0 发布物正式认证基线；未列入的组合不应推断为已认证。

## 运行时与框架基线

| 维度 | Boot 2 发布线 | Boot 3 发布线 | Boot 4 发布线（推荐） |
| --- | --- | --- | --- |
| Spring Boot | `2.7.18` | `3.5.16` | `4.2.0`（Framework `7.1.0`） |
| Starter | `easy-redis-spring-boot2-starter` | `easy-redis-spring-boot3-starter` | `easy-redis-spring-boot4-starter` |
| 自动装配模块 | `easy-redis-autoconfigure-boot2` | `easy-redis-autoconfigure-boot3` | `easy-redis-autoconfigure-boot4` |
| 最低 JDK | Java 8（字节码 class major 52） | Java 17（字节码 class major 61） | Java 17（字节码 class major 61） |
| CI 附加 JDK 验证 | JDK 8 / 17 | JDK 17 / 21 / 25 | 基线 JDK 17，CI 附加 21 / 25 |
| Lettuce 版本 | `6.1.10.RELEASE`（Netty `4.1.137.Final`） | `6.1.10.RELEASE`（Netty `4.1.137.Final`） | `7.8.0.RELEASE`（Netty `4.2.20.Final`） |
| 注解扫描与装配方式 | `META-INF/spring.factories` | `@AutoConfiguration` + `AutoConfiguration.imports` | `@AutoConfiguration` + `AutoConfiguration.imports` |

## Redis 服务端矩阵

| 部署模式 | Redis 5 | Redis 6 | Redis 7 | Redis 8 |
| --- | --- | --- | --- | --- |
| Standalone | 支持 | 支持 | 支持 | 支持 |
| Master-Replica / Sentinel | 支持 | 支持 | 支持 | 支持 |
| Cluster | 支持 | 支持 | 支持 | 支持 |
| ACL（`username` + `password`） | 不支持（Redis 5 无 ACL，仅 `password`） | 支持 | 支持 | 支持 |

CI 在每次 PR、Nightly 与 Release 流水线中对 Redis `5 / 6 / 7 / 8` 四条线执行真实容器矩阵测试，并额外验证 ACL、Lua 脚本和拓扑故障注入。

## Lettuce 双版本与互斥约束

- Boot 2 / Boot 3 默认编译与认证基线为 Lettuce `6.1.10.RELEASE`；同时通过隔离 consumer 脚本 `scripts/verify-lettuce-compatibility.sh` 对 Lettuce `7.x`（核心兼容线）进行验证。普通用户不要自行覆盖单个 Lettuce 版本而不跑兼容验证。
- Boot 4.2.0 认证组合为 `4.2.0 / Lettuce 7.8.0.RELEASE / Netty 4.2.20.Final`。Boot 4 **不外推**到其他 `4.x` minor 版本。
- **Boot 2 / Boot 3 / Boot 4 starter 互斥**：不可同时依赖多个 Boot starter，也不可只靠排除某一个版本属性“升级” Boot 大版本。跨 Boot 线迁移请按 [迁移指南](../features/migration.md) 和 [Boot 兼容性基线](../development/build.md#4-api-兼容基线) 操作。

## 向后兼容承诺

2.x 系列遵循语义化版本与公开 API 基线检查（Revapi 等构建门禁），2.0 到 1.x 的不兼容变更与逐项迁移方式见 [迁移指南](../features/migration.md)。
