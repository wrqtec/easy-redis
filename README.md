# easy-redis

面向 Spring Boot 2.7.18 / 3.5.16 / 4.2.0 的 Lettuce-only Redis starter（2.x 三条发布线，ADR-30），目标是统一 Standalone、Sentinel、Cluster 与 Master/Replica，并提供明确失败语义的多实例客户端、锁、限流、幂等、Bloom Filter 和缓存组件。三条发布线共享 core、使用独立装配与 starter；Boot 4.2.0 是新项目推荐线，但不强制 Boot 2/3 用户迁移。

## 当前状态

当前处于 **M5 进行中**（ER-510/ER-520 等；ER-528 本地实施与验收已完成）。Core 已覆盖四种部署模式、数据结构 Ops、pipeline、单 slot 约束的 Cluster 事务、SCAN 会话、脚本、Pub/Sub、背压、慢日志、Micrometer 指标目录 v5、generation 路由、健康检查与优雅停机；锁、限流、幂等、Bloom Filter、缓存和多租户示例已落地。Redis 5/6/7/8 精确版本矩阵和真实故障矩阵持续认证断连、未知结果、Sentinel 切换、非空 slot ASK/MOVED 与资源回收。`easy-redis-monitor` 提供默认关闭、强制角色鉴权的只读 API 与本地 SPA，并明确标记 PROCESS_INSTANCE 单进程趋势。设计见 [docs/design.md](docs/design.md)，实施任务见 [docs/tasks.md](docs/tasks.md)。

- 文档导航：[快速开始](docs/quickstart.md) · [组件指南](docs/components.md) · [部署指南](docs/deployment.md) · [生产运行手册](docs/production.md) · [迁移指南（含 Boot 2/3 → Boot 4）](docs/migration.md) · [序列化升级](docs/serializer-migration.md) · [安全指南](docs/security.md) · [维护/EOL 与安全响应](docs/maintenance.md) · [配置全集](docs/config.md) · [排障指南](docs/troubleshooting.md) · [FAQ](docs/faq.md) · [已知限制](docs/limitations.md) · [RC 硬门禁评审](docs/release-readiness.md) · [v2.0.0 Release Notes 草案](docs/release-notes-v2.0.md)。
- 可运行示例：`examples/simplest`、`examples/named-multi-instance`、`examples/pubsub`、`examples/pipeline`，覆盖锁、限流、幂等、Bloom、Cache 的 [`examples/components`](examples/components/README.md)，以及 Spring Data raw value 向独立新 namespace 迁移的 [`examples/migration`](examples/migration/README.md)；真实 Redis 示例通过 `-Pdocker-verify` 执行。
- Core 与 Boot 2.7.18：Java 8 字节码基线。
- Boot 3.5.16 / Boot 4.2.0（推荐线）：Java 17 字节码基线；三条 Boot 线使用各自独立 starter。
- 主构建：JDK 17；额外 CI 使用 JDK 21 和 JDK 25。
- Spring Boot 4：仅认证 4.2.0 / Java 17 / Lettuce 7.8.0.RELEASE 组合，不外推到其他 4.x 或 native-image。
- ER-528 本地实施与验收已完成：发布清单已恢复为 BOM + 17 个模块，根与 18 个发布项的 effective `maven.deploy.skip` 均为 false，Boot 2/3 consumer `clean verify` 已通过。
- 当前复验：33 项目全 reactor JDK 17 `clean install`（未加 quality）与 20 项目 `-Pquality,release-artifacts clean verify` 全部 SUCCESS；完整 SBOM 168 components、schema/invariants PASS、许可证 169/169 PASS，78 个制品可复现，Trivy raw FS 0 / SBOM 18（16 CVE / 18 组件），VEX 过滤后 FS/SBOM 0、secret 0。API compatibility 已执行 exit 0，为首版 `BOOTSTRAP: Revapi NOT RUN`，不是跨版本 Revapi PASS；`verify-failure-matrix.sh boot` PASS（3 real test reports）。
- 2026-12-25，不可变提交 `b787c9f…` 的 JDK 17 / Docker 29.2.1 完整 `-Pquality,release-artifacts,docker-verify clean verify` 为 33 模块 BUILD SUCCESS，耗时 20:35；242 份 XML 共 1417 tests、0 failure/error、6 个已说明跳过（两个真实浏览器、三个专项 profile、一个 Docker 可用时不执行的负例），跳过项不计为通过。2026-12-26 又在 `b334209…` 执行 `scripts/verify-redis-compatibility.sh topologies`：Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各 93 tests（core 74、test-support 15、Boot 4 starter 4），合计 372 tests、0 failure/error/skipped，固定 digest 矩阵全部 PASS，证据在 `target/redis-compatibility/`。同日在 `a4c677c…` 执行 `verify-failure-matrix.sh all`：core/components/Boot 分别 3/5/3 份真实报告，共 26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，证据在 `target/failure-matrix/`。同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot 3/4 `EasyRedisMonitorBrowserSmokeTests`，各 1 test、0 failure/error/skipped，BUILD SUCCESS；SPA 渲染、401/403 鉴权、写方法拒绝及零浏览器异常均由脚本硬断言。
- 2026-12-26，当前候选 24 小时 soak 真实完成并 PASS：actual=86,403,024ms，四个独立 JVM 共 358,289,059 次成功操作、287 次经验证的断连重连、11,380 次采样；JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为 0。正式性能矩阵三次均未通过 `sync-1/64` 的 5% 开销门禁：第一次吞吐 0.259% / p50 5.598%，第二次吞吐 48.872% / p50 44.599%，第三次吞吐 5.387% / p50 2.293%；任一指标达到 5% 即失败，仍须在干净 CI runner 重跑。
- 真实签名/staging、外部治理和预生产未完成，RC 保持 NO-GO。
- 开发坐标：`io.github.easyredis`；正式发布前必须替换为真实 GitHub Owner 对应的坐标。发布检查单与门禁状态见 [docs/release.md](docs/release.md)。

## 构建

```bash
JAVA_HOME=/path/to/jdk-17 ./mvnw clean verify
```

Windows 使用 `mvnw.cmd`。首次构建需要访问 Maven Central。默认启用 `quality`；`-Pjava17-modules` 自动在 JDK 17+ 激活 Boot 3、Boot 4 和对应示例。

```bash
# 只编译、不运行测试（不能作为质量验收通过）
./mvnw clean verify -DskipTests

# 启用真实 Redis 集成测试（需要可用 Docker）
./mvnw -Pdocker-verify verify

# Redis 5/6/7/8 的 INFO、认证、Lua 与四模式兼容矩阵（JDK 17）
bash scripts/verify-redis-compatibility.sh compat
bash scripts/verify-redis-compatibility.sh topologies

# 真实断连、未知结果、Sentinel/Cluster 故障与 Boot 配置重建矩阵
bash scripts/verify-failure-matrix.sh all

# 独立 JVM 多进程正确性与长时运行（PT1M 只是 smoke）
bash scripts/verify-multiprocess-stress.sh
bash scripts/verify-soak.sh PT1M

# 串行真实 Redis 性能矩阵与序列化 JMH
bash scripts/verify-performance.sh PT10S PT2S
```

详细质量、发布和消费端契约见 [docs/build.md](docs/build.md)。示例模块同时包含无 Redis 的装配测试和使用 Testcontainers 的真实 Redis Failsafe 测试；后者需要 Docker，Docker 不可用会明确失败。只读监控的启用、安全边界、Grafana/告警及 opt-in 真实 Chrome 冒烟和采集微基准命令见 [配置与监控文档](docs/config.md#9-只读监控控制台) 与 [观测 runbook](docs/observability/runbook.md)。

## 许可

Apache License 2.0，见 [LICENSE](LICENSE)。真实版权 Owner、GitHub URL、SCM 与 Maven Central namespace 仍是外部发布参数，不会用虚构身份替代。
