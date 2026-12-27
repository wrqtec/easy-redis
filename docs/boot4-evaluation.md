# Spring Boot 4 独立评估（ER-523）

> 历史评估日期：2026-12-16
> 历史结论：**当时直接依赖升级不通过，因此未支持 Spring Boot 4。** 该 NO-GO 只针对直接升级；后续独立装配的 ER-526 验收结果见下节，不回写或美化历史探针。

## ER-526 独立实现验收（2026-12-23）

**本节结论：ER-526 的本地独立实现与认证已完成。** 所有者已解除独立实现暂停；认证范围仅为 Windows 11 + JDK 17 + Boot 4.2.0 / Framework 7.1.0，Lettuce 7.8.0.RELEASE / Netty 4.2.20.Final。新增独立 autoconfigure/starter/smoke 和正/负向 consumer，Boot 2/3 默认版本不变。

- 33 模块 `-Pquality clean verify` 与 `-Pquality,release-artifacts clean verify` 均通过；真实 Chrome 全量复验为 1127 tests、0 failure/error、仅 1 个 Docker 负例环境条件跳过。配置绑定、metadata、自动发现、Jackson2 envelope 与 Jackson3 共存、refresh、AOT、普通启动及 Boot 3/4 互斥均通过。
- Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 的 Boot 4 starter 四拓扑矩阵共 372 tests、0 failure/error/skipped；Boot 2/3/4 refresh 故障组也通过。证据在 `target/er526-final/`。
- 许可证 168/168、官方 CycloneDX 1.6 schema 和 129 个制品双隔离字节比较通过。Trivy 仍是既有 FS 0 / SBOM 15，ER-510/ER-520 没有被关闭；可复现验证使用预置共享 Maven 缓存，未把冷缓存脚本超时写成 PASS。

本轮同时修复共享 core 的 lambda gauge 弱引用问题、Boot 4 测试的 Lettuce 6 setter 残留和 Testcontainers/docker-java 混线；失败日志与修正后结果分开记录。Boot 4.0/4.1、其他 JDK、native-image、GitHub Linux runner、真实签名/staging 和预生产签收仍未执行，完整命令与限制见 `docs/build.md`。

以下 ER-523 内容是历史直接升级 NO-GO 证据，不代表 ER-526 独立实现的最终结论。

## 1. 评估边界

候选版本以官方稳定线和 Boot BOM 为准，不外推到其他 minor、JDK 或部署形态：

| 项目 | 本轮精确版本 |
| --- | --- |
| Spring Boot / Framework | 4.2.0 / 7.1.0 |
| Java / Servlet | 17 / 6.1 |
| Spring Data Redis | 4.2.0 |
| Lettuce / Netty | 7.8.0.RELEASE / 4.2.20.Final |
| Jackson 3 / Jackson 2 | 3.1.8 / 2.21.8 |
| Micrometer | 1.18.0 |

官方依据：[Boot 系统要求](https://docs.spring.io/spring-boot/system-requirements.html)、[Boot 4.0 迁移指南](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)、[Boot 4.2.0 BOM](https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom)。

所有候选改动都在 `git archive HEAD` 生成的隔离副本和独立 Maven consumer 中，未写入主工作树生产源码。真实 Redis 使用 Docker Server 29.2.1 和 Redis 7.4.2；Testcontainers 1.21.4、docker-java 3.4.2 只是沿用当前测试工具链，不是候选运行时依赖。Boot 4 不管理 Resilience4j 时，consumer 显式使用 1.7.0，亦不构成新的运行时管理承诺。

本轮不认证 native-image、其他 Boot 4 minor、JDK 18–27、生产滚动升级或完整配置 metadata 兼容性。唯一版本 `4.2.0-ER523-SNAPSHOT` / `3.5.16-ER523-SNAPSHOT` 仅用于隔离探针，不是发布版本。

## 2. 编译与装配结果

### 2.1 未适配源码不能直接升级

- Boot 4 不再管理现有 `spring-jcl` 依赖，首次编译因缺少版本失败。
- Lettuce 7.8 删除当前使用的 `RedisURI.setUsername`、`setPassword` 和 `ClientOptions.setDefaultTimeout`；现有 core 与事务池不能直接编译。
- 旧测试还使用已删除的 `RedisURI.getUsername/getPassword/getDefaultTimeout`，`FakeConnection` 也缺少新增的 `getCodec()`。这些是迁移工作量证据，不被误记为运行时测试失败。

隔离副本验证了 Lettuce 6/7 共有替代 API，包括 Builder 凭据/Sentinel 构造、`TimeoutOptions`、`ClientOptions.mutate()` 和 `ClusterClientOptions.builder(ClientOptions)`。这些共有签名只是后续设计起点，尚未证明两种 Lettuce 运行语义一致。

### 2.2 临时适配后的生产源码编译

完成临时 core/monitor 适配及 Boot 壳层调整后，11 个相关 reactor 模块生产源码编译成功。Boot 4 需要的主要变化包括：

- Health 迁移到 `org.springframework.boot.health.contributor`；
- Security 自动配置迁移到 `org.springframework.boot.security.autoconfigure`，CSP 配置适配 Security 7；
- graceful shutdown 类型迁移到 `org.springframework.boot.web.server.context`，原 `SMART_LIFECYCLE_PHASE` 不再存在；
- Observation 自动配置迁移到 `org.springframework.boot.micrometer.observation.autoconfigure`；
- Boot 模块需要新的 health、web-server、security 可选依赖；
- Jackson 2 依赖作用域必须保证 main compile 能看到 `jackson-annotations`，不能靠编译警告继续发布。

证据：`boot4-main-jackson-scope-fixed.log`，11 模块 `BUILD SUCCESS`。这只是临时探针编译结果，主仓库没有因此支持 Boot 4。

### 2.3 上下文与 Jackson 共存

独立 consumer 的 Boot 4 自动发现上下文探针最终通过 1 项，验证主装配、Monitor 和 Jackson 路径能创建 `EasyRedisClient`。真实 Standalone Redis 探针也通过 1 项，覆盖 Boot 4 自动装配、Jackson 2 easy-redis envelope 与 Redis 读写；它不等同于完整 Jackson 2/3 序列化矩阵认证。

当前 `AutoConfiguration.imports` 未自动发现 Observation/Refresh 的既有缺口没有被复制为“通过”。配置 metadata、全部条件边界、 Boot 2/3 回归和完整公共 API/格式兼容仍须后续独立实施验收。

证据：`boot4-autodiscovery-context-probe.log`、`boot4-standalone-redis-aligned-testcontainers.log`。

## 3. 真实 Redis 四模式

临时适配后的 core 在独立 consumer 中运行现有真实契约：

| 模式 | 初始候选结果 | 证据 |
| --- | --- | --- |
| Standalone | 16/16 通过 | `boot4-core-four-mode-contracts.log` |
| Master/Replica | 17/17 通过 | 同上 |
| Sentinel | 17/17 通过 | 同上 |
| Cluster | 20 项中 1 failure、6 errors（初始连接触发时序会影响失败项数） | 同上 |

Cluster 失败统一表现为 `ResultUnknownException [ER-CMD-002]`，根异常为 `io.lettuce.core.RedisException: Currently not connected. Commands are rejected.`。相同 consumer 契约在未修改的 Boot 3.5.16 / Lettuce 6.1.10 基线上 20/20 通过（`boot3-baseline-cluster-contract.log`），因此不是通用 Docker 或契约问题。

进一步隔离结果：

1. 绕过 EasyRedis，直接使用 Lettuce 7 `RedisClusterClient` 对同一三主 Cluster 执行 SET/GET 通过；显式 `ReadFrom.MASTER` 后仍通过。
2. Lettuce 7 `ClusterDistributionChannelWriter` 在按 slot 获取节点连接的 future 尚未完成、且 `isRejectCommandsWhileDisconnected()` 为 true 时直接拒绝命令；Lettuce 6 此处会等待连接 future。
3. 仅在隔离副本将断连行为改为 `ACCEPT_COMMANDS` 后，单条 Cluster 契约和完整 20/20 契约均通过（`cluster-accept-pending-contract.log`、`boot4-cluster-accept-pending-diagnostic.log`）。

第 3 项只是根因确认实验，**不是修复方案**。把 `REJECT_COMMANDS` 改成接受并排队会改变既有断连 fail-fast、背压和未知结果语义，不能用来制造支持结论。后续必须在 Lettuce 6/7 双基线上设计 Cluster 初始节点连接就绪机制，保留有界等待、超时、取消和资源关闭契约。

## 4. AOT 结果

Boot 4/Framework 7.1 与未修改 Boot 3.5.16/Framework 6.2 的相同 AOT consumer 都失败：

```text
org.springframework.beans.factory.aot.AotBeanProcessingException:
Error processing bean with name 'easyRedisRegistryConfig': instance supplier is not supported
```

证据：`boot4-context-aot-probe.log`、`boot3-baseline-aot-class-generator.log`。这是评估时当前线已有的 AOT 缺陷，不是 Boot 4 新回归；两条线在该时点均不得宣称 AOT 或 native-image 通过。native-image 本轮未执行。

> 后续状态：ER-524 已修复 Boot 3 的 instance supplier 根因，并由独立 consumer 验证 AOT 生成、编译及独立 JVM 上下文刷新；这不会追溯改变上述 ER-523 证据。Boot 4 仍未重新评估，native-image 仍未认证。

## 5. 评审决定与后续门禁

**ER-523 评估完成，但 Boot 4 支持不通过。** 不允许通过依赖补丁把 Boot 4 悄悄加入 1.x，也不把 `ACCEPT_COMMANDS` 诊断、生产源码可编译或部分模式通过写成兼容证明。

后续按以下顺序独立实施：

1. **ER-524**：修复当前 Boot 2/3 自动发现与 AOT 基线缺口，明确 Observation/Refresh 自动装配和 `instance supplier` 处理，补充当前线回归。
2. **ER-525**：完成 Lettuce 7 core 传输兼容设计；Cluster 不得放松断连语义，必须通过 Lettuce 6.1.10/7.8 双基线及真实 Redis 四模式矩阵。
3. **ER-526**：在上述阻断解除后新增独立 `easy-redis-autoconfigure-boot4` / starter，完成配置 metadata、Jackson 2/3、AOT/consumer、公共契约与 CI 认证。只有该任务验收后才能修改支持声明；版本守卫由 ER-527 独立提前实施，完整 Boot 4 支持仍按项目所有者决定暂缓。

> 后续状态（2026-12-17）：ER-524 已完成当前 Boot 2/3 自动发现与 AOT 修复，ER-525 已完成限定的 Lettuce 6.1.10/7.8 core 传输兼容。ER-527 新增 Boot 4.2.0 隔离负例 consumer，验证现有 Boot 3 artifact 在自动发现、五个公开入口直接导入、全局禁用和 AOT 路径上均明确拒绝；该结果只证明 fail-closed，不改变本评估的 Boot 4 NO-GO 结论。

当前支持边界仍以[限制说明](limitations.md)为准，设计决策见[设计文档 ADR-28](design.md)，任务状态见[任务清单](tasks.md)。完整原始日志和探针摘要保存在本地 `target/er523/`，该目录不作为发布制品或跨版本兼容证据。
