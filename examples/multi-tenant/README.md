# 多租户完整示例

演示同一业务 key 在 alpha、beta 两个租户下的 Redis/H2 隔离、REST 租户校验、缓存 TTL，以及异步线程的显式租户传播。示例固定只允许 `alpha` 和 `beta`，不会把请求头直接拼进 SQL 或 Redis key。

## 运行

需要 JDK 17+ 和本地 Redis `127.0.0.1:6379`：

```bash
./mvnw -pl examples/multi-tenant -am spring-boot:run
```

默认不运行 demo；追加 `-Dspring-boot.run.arguments=--example.multitenant.demo.enabled=true` 时，启动会写入两个租户的 `record:1`。默认只创建一个名为 `shared` 的 client，`@EasyRedisInstance("shared")` 限定动态 `KeyPrefixStrategy` 仅应用于该实例；每次命令编码时从 `TenantContext` 解析物理前缀：

```text
tenant:alpha:record:1
tenant:beta:record:1
```

REST 边界要求 `X-Tenant-ID`，缺失或不在白名单内返回 HTTP 400：

```bash
curl -X PUT -H 'Content-Type: application/json' -H 'X-Tenant-ID: alpha' \
  -d '{"value":"alpha-value"}' http://localhost:8080/api/records/42
curl -H 'X-Tenant-ID: alpha' http://localhost:8080/api/records/42
curl -H 'X-Tenant-ID: beta'  http://localhost:8080/api/records/42
curl -H 'X-Tenant-ID: alpha' http://localhost:8080/api/records/42/async
```

`save` 先更新该租户全限定 H2 表，再以 5 分钟 TTL 覆盖缓存；`find` 使用 cache-aside 读取。H2 表为 `tenant_alpha.records` 和 `tenant_beta.records`，表名由 enum 白名单选择，不接受任意 SQL namespace。

## 独立实例模式

```bash
./mvnw -pl examples/multi-tenant -am spring-boot:run \
  -Dspring-boot.run.profiles=instance-isolated
```

此 profile 创建 `alphaRedisClient` 和 `betaRedisClient`，分别配置固定 `tenant:alpha:`、`tenant:beta:` 前缀，`InstanceTenantCache` 按当前租户选择 client。动态 shared client 仍由应用配置保留，但不参与该模式的业务缓存读写。命名实例的新增、移除、拓扑、序列化器和隔离模式变更均通过**重启应用**完成，不宣称运行时在线迁移。

## 异步与线程边界

`@Async` 方法显式接收提交线程捕获的 `Tenant`，在有界 `tenantTaskExecutor` 线程中 `open` 并在 finally/try-with-resources 中恢复上下文。示例没有安装自动继承 ThreadLocal 的 decorator；调用方漏传 tenant 会失败，而不是复用池线程中的旧租户。

## 验证

```bash
# 无 Redis：上下文、租户白名单和异步传播
./mvnw -pl examples/multi-tenant test

# 真实 Docker Redis：物理 key、租户隔离、TTL、两种模式
./mvnw -pl examples/multi-tenant -am install -DskipITs
./mvnw -Pdocker-verify -pl examples/multi-tenant verify
```

Docker 不可用时集成测试 fail closed，不能当 skip。Linux 等环境可能需要在 Maven 命令前加 `sudo`。

## 边界

- key/channel prefix 只减少误写和 key 冲突，**不是认证、授权或加密边界**；请求头必须由可信网关或应用鉴权流程验证。
- 同一 Redis 中的不同 database 也不是强租户隔离；独立 client 不代表独立 ACL。强隔离需要独立部署、凭据和授权策略。
- 动态 `KeyPrefixStrategy` 不会自动隔离 Pub/Sub channel；有跨租户 channel 需求时必须配置匹配的动态 `ChannelPrefixStrategy` 并单独验证。
- 本示例 cache-aside 和 5 分钟 TTL 用于演示，不宣称数据库/缓存强一致。
