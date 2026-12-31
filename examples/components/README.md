# easy-redis-example-components

Spring Boot 3 / Java 17 示例，使用同一个独立 Redis 客户端演示分布式锁、限流、幂等、Bloom 过滤器和二级缓存。生产代码 `ComponentsDemo` 同时是文档 API 的编译门禁，不是 Markdown 中无法验证的伪代码。

## 运行

先启动独立 Redis（默认 `127.0.0.1:6379`），再执行：

```bash
./mvnw -pl examples/components -am -DskipTests install
./mvnw -pl examples/components spring-boot:run
```

也可用 `REDIS_NODES=host:port` 指定地址。示例每次生成独立运行标识，避免重复运行相互污染。

## 验收

```bash
# 无 Docker：验证自动配置骨架、惰性客户端装配与相关模块质量门禁
./mvnw -pl examples/components -am -Pquality verify

# 真实 Redis：先安装当前工作树依赖，再定向执行示例；Docker 不可用必须失败
./mvnw -pl examples/components -am -DskipTests install
./mvnw -pl examples/components -Pquality,docker-verify verify
```

`ComponentsExampleIT` 验证：锁可获取并释放；容量为 2 的令牌桶允许前两次并拒绝第三次；相同幂等请求不会重复获得执行权且保存的结果可以回放；Bloom 对刚加入的成员返回 `mightContain=true`；缓存写入后可以读取。

## 适用边界

本示例只覆盖 **Standalone Redis + Boot 3**。它不证明 Cluster/Sentinel 组件行为、RedLock、多副本强一致、Exactly-once、分布式事务或 TLS/mTLS。生产使用限制见 [组件文档](../../docs/introduction/overview.md) 与 [部署指南](../../docs/operations/deployment.md)。
