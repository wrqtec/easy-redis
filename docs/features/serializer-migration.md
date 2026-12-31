---
title: 序列化迁移
description: Jackson、Fastjson2 与 Kryo 序列化格式契约及滚动升级兼容策略
---

# 序列化迁移

## 格式与契约

所有内置序列化实现写入统一的 envelope：`{"v":<formatVersion>,"s":"<serializerId>","t":<受控类型元数据>,"p":<payload>}`（Kryo 的 `p` 为 Base64 编码的二进制负载）。固定契约：

- 读者拒绝不在读白名单内的格式版本，**永不猜测**未知格式；
- `s` 锁定 serializerId，禁止热切换序列化器（读到异构 id 直接报错）；
- 缓存穿透 NULL 是带版本的专用 envelope（`"n":true`，见 `CacheNullEnvelope`），与缺失值、业务空对象、非法 null 输入严格区分；
- Jackson、Fastjson2、Kryo 各自在 `src/test/resources/compatibility/serializer-v1.properties` 保存固定 v1 envelope 字节；测试同时验证当前 writer 逐字节一致和当前 reader 直接读取静态样本。core 的 CacheNull 也有独立 v1 fixture，fixture 只能随代码评审显式更新，不能由测试自动重写。

当前只有 v1 静态 golden；这不表示已经存在 v2 writer，也不表示跨 release 的旧读新写/新读旧、双格式滚动升级或降格式迁移已经执行。`scripts/verify-upgrade-compatibility.sh` 现可显式指定两个不同的完整 Git commit hash，以隔离 classpath 和真实 Standalone Redis 重跑 v1 双向读写、Boot3 expand-contract、混部与回滚；脚本不提供可能选错验证对的 `HEAD^/HEAD` 默认值。这些是 Git-revision artifacts 而非正式发布版本；实际结果和受影响历史制品的滚动升级阻断见 [发布验收记录](../release/guide.md)。真实 v2 迁移、其他 Redis 拓扑和预生产滚动发布仍未完成。

## 升级（expand-contract）

1. **Expand（部署新读者）**：新版本先通过 `SerializerMigrationPolicy.migrating(writeVersion, readVersions, listener)` 打开迁移窗口——写入版本不变或升级，读白名单显式包含新旧两个版本。白名单必须包含写入版本，否则启动期配置校验失败。
2. **观察**：由应用显式实现并接线 `SerializerMigrationListener`，把 `onLegacyFormatRead` 与 `onRejectedFormat` 回调转成 Micrometer 指标或审计事件，用于观察存量旧格式读取和未知格式拒绝。库不会自动注册这些 meter；没有 listener 接线时不得宣称迁移指标已经生效。
3. **Contract（收敛）**：旧格式读取量归零并完成存量数据迁移（读改写）后，将读白名单收敛回 `strict(writeVersion)`。

## 回滚

- **只允许回滚到读白名单覆盖当前线上数据格式的构建**。一旦新版本已写入 v2 数据，禁止直接回滚到 `strict(1)` 的旧构建——旧读者会显式拒绝 v2（有专项测试钉死该行为）。
- 回滚前必须执行**降格式迁移**：用支持双格式的构建把存量数据读改写回旧格式，确认 `onRejectedFormat` 为零后再回滚。
- 没有格式兼容能力的自定义实现不得声明支持在线升级（`SelfDescribingRedisSerializer` 能力与 envelope 版本是前提）。

## 指标清单

| 指标 | 来源 | 用途 |
|---|---|---|
| `onLegacyFormatRead(serializerId, version)` | 迁移窗口内的旧格式读取 | 迁移进度：归零才可收敛/回滚 |
| `onRejectedFormat(serializerId, version)` | 白名单外版本被拒 | 发现未知格式数据或错误回滚 |
