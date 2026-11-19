# 组件说明

> 当前为 M0：没有锁、限流、幂等、布隆过滤器、缓存或监控生产实现。

组件规划及依赖顺序见 [design.md](design.md) 与 [tasks.md](tasks.md)：先完成 core 的 KeyCodec、Lua、WorkScope、背压与生命周期，再实现锁和限流，随后实现幂等、布隆过滤器和版本化缓存。

后续每个组件文档必须包含：适用一致性边界、key/TTL 参数、失败与 UNKNOWN 语义、Cluster 限制、指标、停机行为、可执行示例和对应契约测试。未通过真实 Redis 与故障测试的能力不得标为可用。
