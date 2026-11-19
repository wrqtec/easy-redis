# M0 示例边界

示例用于验证依赖、配置键和 Boot 2/3 类路径分线，不代表 M0 已存在 Redis 客户端。

- `easy-redis-example-boot2-smoke`：Java 8 / Spring Boot 2.7。
- `easy-redis-example-boot3-smoke`：Java 17 / Spring Boot 3.x。
- `boot2-starter` 不能出现在 Boot 3 示例；反之亦然。
- 示例不复制内部实现类，不依赖 `easy-redis-redis` 或测试设施。
- M1 自动配置完成后，示例必须增加最小应用启动和真实 Redis 烟雾测试。
