# 迁移说明

> 当前没有已发布版本，也没有生产 API，因此尚不存在可执行的版本迁移路径。

迁移文档从首个稳定版本开始维护，至少区分：

1. Spring Data Redis / Jedis / Redisson 到 Easy Redis 的依赖与 API 迁移；
2. Boot 2.7 与 Boot 3.x 的依赖线选择；
3. key 前缀、序列化格式、null 与异常语义差异；
4. 锁、幂等和缓存状态的数据兼容与回滚边界；
5. 每个版本的 expand-migrate-contract 步骤及 Revapi 报告链接。

禁止通过静默修改序列化格式、Bean 名称、默认一致性或跨 slot 语义完成“迁移”。具体设计约束见 [design.md](design.md)，兼容任务见 [tasks.md](tasks.md)。
