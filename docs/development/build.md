---
title: 工程构建与质量门禁
description: 本地与 CI 构建环境、质量 Profile、API 兼容基线与发布门禁
---

# 工程构建与质量门禁

## 1. 环境

| 项目 | M0 基线 |
|---|---|
| Maven | Wrapper 3.9.12；不把本机 Maven 版本作为唯一可复现入口 |
| 主构建 | JDK 17 |
| Core / Boot 2.7 | `maven.compiler.release=8`，制品 class major 52 |
| Boot 3 / Boot 4 | JDK 17 profile，`release=17`，制品 class major 61 |
| 额外 JDK | CI JDK 21、25；Boot 4 本轮只认证 JDK 17 |
| Boot 2 | 2.7.18，依赖收敛遵循其 BOM |
| Boot 3 | 3.5.16，运行兼容线遵循其 BOM |
| Boot 4 | 4.2.0 / Framework 7.1.0，独立 starter；不外推其他 4.x |
| Lettuce 编译基线 | Boot 2/3 为 6.1.10.RELEASE；Boot 4 模块显式覆盖为 7.8.0.RELEASE |

`JAVA_HOME` 必须显式指向实际 JDK；PATH 中存在其他 JDK 不代表构建使用了它。缺少 JDK、Docker、发布凭据或 CI 配置时，对应任务保持未完成，不能用 `skip` 冒充通过。

## 2. 默认质量 Profile

`quality` 默认激活，包含：

1. Maven Enforcer：Maven/JDK 版本、第三方依赖收敛。
2. Spring Java Format validate 与 Checkstyle。
3. Maven Dependency analyze：未使用/未声明依赖。
4. Mycila License check：源文件 Apache-2.0 头。
5. 架构测试：core、组件、Redis 实现、序列化、Boot 2/3/4 的依赖方向。
6. 制品测试：BOM 不管理第三方；发布模块有 Javadoc/JAR；Java 8/17 字节码。
7. Invoker 隔离消费：真实安装到临时本地仓库，再验证 BOM 正例、第三方缺版本负例和 Boot 2/3/4 外部消费端；Boot 3/4 同时执行 AOT 生成、编译、生成上下文启动和普通启动。

```bash
JAVA_HOME=/path/to/jdk-17 ./mvnw clean verify
JAVA_HOME=/path/to/jdk-17 ./mvnw -Pquality spring-javaformat:apply
JAVA_HOME=/path/to/jdk-17 ./mvnw -Pquality license:format
```

`src/it` 是 Invoker 消费端测试，不进入发布反应堆。隔离构建使用独立本地仓库，避免“同反应堆能看到，所以消费者也一定能看到”的假阳性。Boot 2 consumer 通过真实公开 starter 启动应用上下文，不把 Boot 3/4 的 AOT 能力反向声明到 Boot 2。Boot 3/4 consumer 的 AOT 测试在单一 application classloader 的独立 JVM 中刷新生成上下文，避免测试类加载器改变 runtime package；生成源码、资源、类文件和运行日志保留在 consumer 的 `target/aot-verification/<run-id>`，可直接审阅实际执行内容。

`src/it/boot4-version-guard-consumer` 在 Boot 4.2.0 下加载 Boot 3 starter，并要求自动发现、五个公开入口直接导入和 AOT 处理都因明确的版本守卫失败；`easy.redis.enabled=false` 也不能绕过。错误信息要求排除 Boot 3 starter 并改用 `easy-redis-spring-boot4-starter`。Boot 4 装配在 Boot 3 环境同样拒绝运行；这是互斥保护，不是跳过兼容认证。

安装当前反应堆制品后，可独立复现同一 consumer 门禁；直接运行与 Invoker 均执行测试，不用 `skip` 代替 AOT 验证：

```bash
JAVA_HOME=/path/to/jdk-17 ./mvnw -f src/it/boot2-consumer/pom.xml clean verify
JAVA_HOME=/path/to/jdk-17 ./mvnw -f src/it/boot3-consumer/pom.xml clean verify
JAVA_HOME=/path/to/jdk-17 ./mvnw -f src/it/boot4-consumer/pom.xml clean verify
```

Boot 4 consumer 必须同时证明 Jackson2 envelope 字节兼容、Jackson3 共存、Lettuce 7.8 / Netty 4.2.20 / Micrometer 1.18 闭包和 refresh 启动，不得混入 Boot 2/3 自动配置。该门禁不是 GraalVM native-image 验收。

## 3. Profile 边界

| Profile | 用途 | 默认 |
|---|---|---|
| `quality` | 格式、风格、许可、依赖分析 | 是 |
| `java17-modules` | Boot 3、Boot 4 和对应示例 | JDK 17+ 自动 |
| `release-artifacts` | sources、javadoc、CycloneDX SBOM | 否 |
| `release-signed` | 真实 Owner/JDK 校验与 GPG 签名 | 否 |
| `docker-verify` | Docker/Testcontainers 集成测试 | 否 |

M0 仅有 `package-info.java` 的模块使用 `src/main/javadoc/empty-api.marker` 生成只含许可信息的空 Javadoc 制品；JDK Javadoc 对“零 public/protected 类”会直接报错。新增首个实现源文件时必须删除 marker，构建契约会拒绝用 marker 隐藏真实源码，随后恢复严格 Javadoc 生成。

`-DskipTests` 只用于调试编译或发布插件，不是完整验收。`-P!quality` 同样不能作为提交或发布门禁的替代。

### 3.1 Redis 版本与部署模式矩阵

Nightly 使用 JDK 17、Lettuce `6.1.10.RELEASE`，对下列精确 digest 镜像执行 core 四模式 TCK、test-support 四模式及 Toxiproxy 拓扑验收，并单独验证认证和 Lua：

| Redis 大版本 | 精确镜像 | 认证契约 |
| --- | --- | --- |
| 5 | `redis:5.0.14-alpine@sha256:1a3c609295332f1ce603948142a132656c92a08149d7096e203058533c415b8c` | `requirepass`；明确验证 Redis 5 不支持 ACL 命令 |
| 6 | `redis:6.2.14-alpine@sha256:2d1463258f2764328496376f5d965f20c6a67f66ea2b06dc42af351f75248792` | ACL 用户允许 key/Lua，越权 key 返回 `NOPERM` |
| 7 | `redis:7.4.2-alpine@sha256:02419de7eddf55aa5bcf49efb74e88fa8d931b4d77c07eff8a6b2144472b6952` | 同 Redis 6 |
| 8 | `redis:8.0.3-alpine@sha256:25c0ae32c6c2301798579f5944af53729766a18eff5660bbef196fc2e6214a9c` | 同 Redis 6 |

`RedisVersionCompatibilityIT` 对每个版本另启真实容器，检查 `INFO` 返回的实际大版本、未认证连接拒绝、`LettuceConnectionFactory` 的密码/ACL 认证和 Lua 执行；没有 Docker、镜像或对应 Redis 大版本时直接失败，不能跳过。Redis 5 的“ACL 不支持”是明确的服务器能力边界，不伪装成 ACL 兼容通过。脚本在每版本前清理旧 Surefire XML，并校验预期报告数量和非零 skip，防止陈旧报告或测试未执行被汇总成 PASS。

本地复现：

```bash
export JAVA_HOME='/path/to/jdk-17'
# 每版本的 INFO、认证和 Lua 快速契约
bash scripts/verify-redis-compatibility.sh compat

# 每版本再运行 core 四模式、test-support 四模式/Toxiproxy及 Boot 4 starter 四拓扑
bash scripts/verify-redis-compatibility.sh topologies
```

报告和汇总写入 `target/redis-compatibility/redis-<major>/` 与 `target/redis-compatibility/summary.tsv`。每个 Redis major 额外执行 `Boot4StarterTopologyIT`：Standalone/MasterReplica/Sentinel/Cluster 各一份非零且无跳过的报告，使用公开 starter 自动发现、真实 set/get、外部 ClientResources 地址解析和 shutdown 断言；缺少 starter 报告即失败，core 报告不能替代。该矩阵与 Nightly 的 JDK 8/17/21/25 全模块、Boot2/Boot3/Boot4 验收是两组互补门禁：它不是所有 JDK × Redis × Boot 的完整笛卡尔积，未运行的 CI 组合不能在本地报告中标成通过。

### 3.2 真实故障注入矩阵

`bash scripts/verify-failure-matrix.sh all` 使用 JDK 17 运行 Maven，在默认 Redis 7.4.2 上串联 core、组件与 Boot2/Boot3/Boot4 的真实故障验收，也可用 `core`、`components`、`boot` 分组执行。脚本要求每组 Maven 退出成功、指定 Surefire XML 全部存在，且 tests 大于零、failure/error/skipped 均为零；报告与日志写入 `target/failure-matrix/`。

| 分组 | 真实场景与必须断言的恢复边界 |
| --- | --- |
| core | Toxiproxy 在途断连与慢节点、超时但 INCR 已执行且最终只加一、`RESULT_UNKNOWN` 与 command 指标、等待者上限拒绝后恢复、clean/dirty 停机 drain、Lettuce 线程回收 |
| core Sentinel | 同一个 client 经历旧 master 断连、kill/quorum/promotion 后恢复读写，并记录 failure/unknown 指标 |
| core Cluster | 非空 slot 经 raw MIGRATE 进入 ASK，原 client 读取成功；完成 SETSLOT NODE 后观测 MOVED，原 client 再次读取成功，最终 owner 与成功指标正确 |
| components | cache、idempotency、Bloom Filter、lock、rate-limit 的既有真实 Redis 故障语义，不用 mock 替代服务端故障 |
| boot | Boot2/Boot3/Boot4 配置重建、readiness 失败保留旧代、重连恢复、lease/retiring 指标与线程资源回收 |

该矩阵证明单机 Docker/Testcontainers 可构造的协议和生命周期边界，不等价于跨可用区物理网络分区、宿主机掉电或内核级丢包演练。超时未收到响应时不盲重放非幂等写；最终值与错误码必须同时断言。

多进程正确性使用四个独立 JVM 进程与同一真实 Redis 校验锁计数、幂等唯一 claim 和缓存加载一致性：

```bash
bash scripts/verify-multiprocess-stress.sh
```

长时验收分 smoke 与 RC 两种，smoke 不能写成 24h 通过；24h 运行期间不并行性能测试：

```bash
bash scripts/verify-soak.sh PT1M
bash scripts/verify-soak.sh PT24H
```

soak 启动 lock/idempotency/cache/core 四个独立 JVM，执行真实 SCAN/session 关闭、ClientMetricsMonitor 采集、watchdog、订阅和 Toxiproxy 周期重连。监控线程每 5 分钟（smoke 每 20 秒）对代理执行真实 disconnect→reconnect：先断言代理确实拒绝新连接，恢复后再断言探活成功，不允许把 enable 空操作计入故障次数；worker 连接全部经过代理，监控采样走直连端口，避免监控连接被故障打断造成误报。≥1h 的运行要求 worker 报告的 faultErrors 总和大于零，证明故障真实到达客户端且恢复后持续有进展。脚本为 Maven、Surefire fork 和 worker JVM 统一加 `-Xrs`，避免 Windows 注销事件（退出码 0x40010004）在 24h 运行中途杀死 JVM，并要求 JDK 17+（校验 `JAVA_HOME`）。`target/soak-<profile>/summary.properties` 记录每进程进度、faultErrors、heap、线程与最终 Lettuce/连接基线。

### Boot 4.2.0 独立装配认证（ER-526，2026-12-23）

最终主构建使用 JDK 17 执行 `./mvnw --batch-mode --no-transfer-progress -Pquality clean verify`，33 个模块 BUILD SUCCESS；反应堆共 1127 tests、0 failure/error、3 个环境条件跳过。随后执行 `-Pquality,release-artifacts clean verify` 也通过，日志分别为 `target/er526-final/full-quality.log` 和 `release-quality.log`。再以 `-Pquality -Deasyredis.monitor.browser=true verify` 执行真实 Chrome 全量复验，33 个模块 BUILD SUCCESS，1127 tests、0 failure/error、仅 1 个“Docker 可用时不执行 Docker 不可用负例”的条件跳过；Boot 3/4 浏览器认证均实际执行通过，日志为 `browser-quality.log`。拓扑和故障矩阵没有跳过。

`bash scripts/verify-redis-compatibility.sh compat` 与 `topologies` 均通过，四个 Redis major 共 372 tests、0 failure/error/skipped；`bash scripts/verify-failure-matrix.sh boot` 通过 Boot 2/3/4 三份非零、零跳过报告。证据分别归档到 `target/er526-final/redis-compatibility/` 和 `target/er526-final/failure-matrix/`。测试期间修复 Boot 4 的 Testcontainers 2.0.5 / docker-java 3.4.2 混线问题，Boot 4 测试显式固定 Testcontainers 1.21.4；不得把首次 `ExportContainerCmd` 缺类失败写成通过。

发布许可证为 168/168 通过，官方 CycloneDX 1.6 schema 复验通过；Trivy 仍为 FS 0 / SBOM 15 条既有 Boot 2/3 漏洞，没有新增 Boot 4 结果，ER-510/ER-520 继续阻断。报告见 `target/er526-final/licenses*`、`sbom-verify.log` 和 `trivy*`。

可复现验证产生 **129 个逐字节一致的发布制品**。原 `scripts/verify-reproducible.sh` 的冷 Maven 仓库构建超过工具 10 分钟窗口，未得到脚本 PASS；随后按同一算法复制两份无 VCS/target 的隔离源码，预置一次共享 Maven 依赖缓存，分别执行完整 `-Pquality,release-artifacts clean verify`。两个前台包装命令也触及 10 分钟窗口，但 Maven 子进程继续完成，日志分别记录 10:26 / 11:56 的 BUILD SUCCESS；最后比较相同相对路径的 SHA-256，差异为空。该结果证明同一工作树快照的制品可复现，不伪称原脚本在窗口内通过。日志、manifest、空 diff 和执行差异记录见 `target/er526-final/reproducibility/`。

本轮只认证 Windows 11 + JDK 17 + Boot 4.2.0。GitHub Actions 仅完成本地 YAML 解析，Linux runner、其他 JDK、Boot 4.0/4.1、native-image、真实 PGP/TSA、Maven Central staging 和预生产签收均未执行。

### 3.3 双 Git 修订升级与回滚（ER-512）

```bash
export JAVA_HOME='/path/to/jdk-17'
export ER512_OLD_REF='<old-full-commit-hash>'
export ER512_NEW_REF='<new-full-commit-hash>'
bash scripts/verify-upgrade-compatibility.sh
```

门禁不提供 `HEAD^/HEAD` 默认值，只接受两个显式、不同的 40 位 commit hash，避免分支移动或默认父提交选入未经评审的验证对。两个 revision 分别归档、以唯一 revision 和隔离 Maven 仓库构建；两个 consumer 也都从 new 归档编译运行，不使用可能带未提交修改的工作树。同一 worker 只编译一次，再分别用旧、新依赖 classpath 启动独立 JVM：

- Boot 2 独立 consumer 连接真实 Standalone Redis，执行旧写新读、动态配置 expand-contract、新写旧读和全新旧 JVM 回滚。Boot 2/Boot 3 不共享 Spring classpath。
- Boot 3 consumer 对 Standalone、Sentinel、Cluster 分别执行 seed、upgrade、mixed-old/mixed-new、rollback 五阶段矩阵；跨 JVM topology 文件完整传递 announced/direct/client 地址，发现地址通过测试支持的 resolver 映射到宿主机。旧写新读、新写旧读、双向缓存失效、非空 Bloom 状态、Boot 3 配置 expand-contract 和回滚均按拓扑单独出证。Cluster 数据键统一使用 `{er512}` hash tag，因为 Bloom 初始化脚本要求所有键同 slot；该场景不宣称任意跨 slot 非原子操作获得兼容保证。

脚本核对完整提交、制品哈希、依赖树、八份 byte-identical fixtures 和两条 consumer 的 Surefire XML；独立证据校验器拒绝缺失拓扑/阶段、revision 串线及 false 断言。证据写入 `target/upgrade-compatibility/<run-id>/`，Boot 2 子证据位于 `boot2/`，失败保留现场。

该结果证明所选 Git revision 的 v1 读写兼容及上述本地拓扑/动态配置场景，不冒充正式发布制品、真实 v2 writer/降格式读或预生产滚动发布验收；正式发布和预生产边界未完成前不能勾掉 ER-512。

### Lettuce 双版本核心兼容（ER-525）

发布坐标仍以 Lettuce `6.1.10.RELEASE` / Netty `4.1.137.Final` 为默认依赖线；额外认证的 core/monitor 运行线是 Lettuce `7.8.0.RELEASE` / Netty `4.2.20.Final`。两条线运行同一批七份真实契约：Standalone、Master/Replica、Sentinel、Cluster 四模式，Standalone/Sentinel 故障注入及 Cluster resharding。JDK、Docker、依赖版本或报告不符合时门禁失败，不能跳过。

```bash
export JAVA_HOME='/path/to/jdk-17'
bash scripts/verify-lettuce-compatibility.sh all
# 仅重跑一条线：bash scripts/verify-lettuce-compatibility.sh 7.8
```

脚本用隔离的 `*-lettuce-compat-SNAPSHOT` 坐标安装同工作树 core、test-jar 和 test-support，不覆盖正常发布坐标；7.8 路径会 clean install 同坐标的 core/monitor/test-support 与 test-jar，确保 consumer 实际加载该版本制品，同时保留 6.1 证据。consumer 固定直接依赖和 Netty BOM，脚本核验实际解析树，不只看传入参数。日志、七份 Surefire XML、依赖树和汇总保存在 `target/lettuce-compatibility/`；PR、Nightly 和 release 均执行完整双版本门禁。

该认证只覆盖 core/monitor 与所列 Redis 场景，不等于 Boot2/Boot3 starter 在 Lettuce 7.8 下完成端到端认证；Boot 4 的 starter 级认证由 ER-526 单独记录。它也不外推其他 Lettuce/Netty 版本或 native-image 支持声明。

性能矩阵与 JMH 使用同一 JDK 17 和串行 Docker 环境，固定 256 MiB G1 heap、Lettuce/Netty/Redis 版本及预热/测量时长：

```bash
bash scripts/verify-performance.sh PT10S PT2S
```

`target/performance/summary.tsv` 包含三模式 sync/async、64 B/4 KiB、Pipeline/ZSET、raw Lettuce 基线、锁、缓存与观测开关共 27 个真实 Redis 场景；`jmh-serializer.json` 是 Jackson/Fastjson2/Kryo 的独立 JMH 微基准。`lettuce-comparison.tsv` 分别比较 64 B/4 KiB 的 sync/async 吞吐和 p50；正式 `PT10S` 运行中任一封装开销达到 5% 都使脚本失败，不能用另一指标或另一负载抵消。报告必须同时阅读分位数、吞吐、分配和 GC，短时长运行只验证工具。

### 示例与文档验证（ER-513）

`examples/components` 是锁、限流、幂等、Bloom 和 Cache 的真实 Java 示例；Surefire 覆盖 disabled/lazy wiring，Failsafe 使用 Testcontainers Standalone Redis 执行五组件并断言结果。文档中的短代码块不直接参与编译，编译门禁落在这些真实 Java 源文件上。

```bash
# 新模块及其依赖的非 Docker 定向门禁
./mvnw --batch-mode --no-transfer-progress -Pquality -pl examples/components -am verify

# 新模块真实 Redis 门禁；先安装同工作树依赖，避免 reactor 中无关 IT 阻断定向运行
./mvnw --batch-mode --no-transfer-progress -pl examples/components -am -DskipTests install
./mvnw --batch-mode --no-transfer-progress -pl examples/components -Pquality,docker-verify verify

# 最终全量验收
./mvnw --batch-mode --no-transfer-progress -Pquality clean verify
./mvnw --batch-mode --no-transfer-progress -Pquality,docker-verify clean verify
```

Docker 不可用必须失败，不能通过 skip 把示例标为已验收。五组件示例只证明 Standalone 真实调用；不宣称 Sentinel、Cluster、TLS 或滚动升级验收通过。

### 迁移与密码轮换演练（ER-514）

`examples/migration` 编译旧 `StringRedisTemplate` 读取 raw value/PTTL、应用转换、`EasyRedisClient` 写独立新 namespace 的真实适配路径；Failsafe 使用 Testcontainers 验证新值/TTL 和旧源不变。该非发布示例为匹配 Boot 3.5 的 Spring Data Redis 显式使用 Lettuce 6.6.0.RELEASE，不改变发布模块的 6.1.x 基线，也不扩展 ER-500 的认证矩阵。`EasyRedisRollingPasswordRotationIT` 在真实 Standalone Redis 上演练 ACL 双密码滚动；core 回归则钉死密码在任何刷新组件调用前被 default-deny 拒绝。

```bash
# 非 Docker：迁移示例及其依赖
./mvnw --batch-mode --no-transfer-progress -Pquality -pl examples/migration -am verify

# 真实 Redis：先安装同工作树依赖，再只运行目标模块，避免无关 IT 阻断定向验收
./mvnw --batch-mode --no-transfer-progress -pl examples/migration -am -DskipTests install
./mvnw --batch-mode --no-transfer-progress -pl examples/migration -Pquality,docker-verify verify

./mvnw --batch-mode --no-transfer-progress -pl easy-redis-autoconfigure-boot3 -am -DskipTests install
./mvnw --batch-mode --no-transfer-progress -pl easy-redis-autoconfigure-boot3 -Pquality,docker-verify -Dit.test=EasyRedisRollingPasswordRotationIT verify

# 密码热更新 fail-closed 回归（在 core 模块内指定测试，不向无该测试的依赖模块传播过滤）
./mvnw --batch-mode --no-transfer-progress -f easy-redis-core/pom.xml -Pquality -Dtest=DefaultEasyRedisRefreshPortTests test
```

最终仍运行完整 `-Pquality clean verify` 与 `-Pquality,docker-verify clean verify`。上述演练只覆盖同构建、本地 Docker、独立新 namespace 和 Standalone ACL；不证明通用 Jedis 数据自动迁移、并发双写无冲突、真实预生产容量、Kubernetes/Sentinel 轮换或跨 release 滚动升级通过。

## 4. API 兼容基线

项目尚无公开稳定版本，不能凭空比较“上一版本”。统一入口与失败关闭自测为：

```bash
bash scripts/verify-api-compatibility.sh
bash scripts/verify-release-scripts.sh
```

`config/compatibility/api-baseline.properties` 显式固定旧制品 groupId/version。当前 `previousVersion=NONE` 只对 `2.0.0-SNAPSHOT` 和首个 `2.0.0` 有效，输出必须是 `BOOTSTRAP: Revapi NOT RUN`，不表示已经与旧版本比较通过；其他版本继续使用 `NONE` 会失败。首个 `2.0.0` 在 Maven Central 公开可解析后，立即将两个字段改为该真实制品坐标。此后脚本对 `config/release/published-modules.txt` 声明的 17 个发布模块（ADR-30，含 Boot 2/3/4 三条发布线，不含 BOM 自身）执行 `-Papi-compatibility`，传入固定 `revapi.previousGroupId` 和 `revapi.previousVersion`，不选择移动 SNAPSHOT，也不编译测试或运行 Docker。旧制品解析失败、缺字段、非法坐标、自比较、release groupId 不一致和 Revapi 失败均会阻断。

PR/nightly 仅在 JDK 17 路径运行该入口；release 的 unsigned 与 signed/deploy 路径都在 staging 前运行。首版 bootstrap 不可作为后续版本的绕过方式。任何基线忽略项必须包含原因、到期版本与公开决策记录，不能用大范围 ignore 隐藏破坏；当前没有预先配置的 ignore。

### 4.1 依赖树差异门禁

`dependency-review` 对 PR base 与待合并图的完整 Maven reactor 依赖树做确定性比较。它发现直接/传递依赖、scope、模块路径及冲突省略信息变化，不负责证明兼容；兼容仍由维护评审和原有 API/JDK/Boot/Redis/格式/真实消费者/供应链门禁分别验证。

本地使用两个独立、绝对路径的源码目录，输出目录必须不存在或为空：

```bash
bash scripts/verify-dependency-diff.sh \
  --base-dir /absolute/path/to/base \
  --head-dir /absolute/path/to/head \
  --output-dir /absolute/path/to/new-output
```

脚本使用 head 的 Maven Wrapper、JDK 17、固定 `maven-dependency-plugin:3.8.1` 和当前 `revision`，先对两侧完整 reactor 做保留日志的预解析，再分别采集正式 verbose `dependency:tree`。预解析减少首次冷解析差异；规范化只额外移除 Maven 随解析热度随机附加的 `; scope not updated to compile` 标注，原始树仍完整保留。该标注不改变实际坐标、scope、模块路径或冲突选择；其余 `version managed`、`omitted for duplicate/conflict` 等信息不得删除。树内容不排序，只把 CRLF 规范化为 LF。两侧 Maven 失败、缺失/空树、比较失败或输出目录不安全均直接失败。

独立 `--self-test` 使用 fake JDK/Maven 覆盖相同树、直接/传递/scope/路径/冲突变化、精确登记与失效、CRLF、冷解析、JDK 版本、非法 TSV、Maven/空树/diff 失败和目录安全，不需要网络或本机 JDK：

```bash
bash scripts/verify-dependency-diff.sh --self-test
```

- 无差异：输出 `PASS_NO_DEPENDENCY_CHANGE`，不需要登记。
- 有差异：默认失败；只有 head 的 `config/compatibility/dependency-updates.tsv` 中存在与两棵树精确 SHA-256 匹配的有效登记，才输出 `REGISTERED_DEPENDENCY_CHANGE — COMPATIBILITY NOT PROVEN`。
- 登记文件严格为五列 TSV：`base_tree_sha256`、`head_tree_sha256`、`reason`、`compatibility_impact`、`verification`。首行表头，其余每行都完整校验；空字段、非法 hash、历史或不匹配 pair 都会失败。后续任意额外依赖变化会使旧登记自动失效。
- Maven verbose 的冲突省略节点不能描述为实际选中的运行时版本。该门禁也不能发现相同版本号下远端制品被替换，不替代 SBOM、Trivy、Wrapper/workflow 审查或人工批准。

输出目录保留 base/head 树、diff、SHA-256、Maven 日志和匹配登记。普通代码变化且依赖图不变时不产生无意义登记；不得为了让检查变绿而伪造 hash 或跳过 Maven。PR 工作流始终上传这些证据；仓库所有者还需在外部平台把 `dependency-review` 配为必需检查，平台状态不能由脚本假定。

维护窗口、依赖版本准入、三条 Boot 发布线的安全边界和响应目标见[维护与安全响应政策](maintenance.md)。

## 5. 发布

发布前必须替换开发坐标并核实 `io.github.<owner>` namespace、GitHub URL/SCM、许可证版权、真实 tag 与签名。GPG 私钥、Passphrase、Central Token 缺失必须失败。M0 只建立 fail-closed 流程，不会执行真实发布，也不会生成或上传签名。

普通发布制品与 SBOM 的本地验证入口：

```bash
./mvnw -Pquality,release-artifacts clean verify
./scripts/verify-sbom.sh target/easy-redis-sbom.json
./scripts/verify-licenses.sh
./scripts/verify-trivy.sh target/easy-redis-sbom.json target/trivy
```

`verify-licenses.sh` 对根组件和全部发布依赖执行显式 SPDX 允许列表及 `AND`/`OR`/`WITH` 表达式求值，缺失、未知名称或不合规许可证均失败，并生成带 SBOM/政策 SHA-256 的逐项报告。政策、当前范围及法律审查边界见 [第三方依赖许可证政策](../security/license-policy.md)。

`verify-trivy.sh` 使用固定 digest 的 Trivy Docker 镜像分别执行工作区与聚合 SBOM 原始扫描，保留 raw SARIF，再以 `docs/security/easy-redis.openvex.json` 执行 VEX 过滤门禁；secret 使用独立全严重级别扫描，misconfig 使用独立 HIGH/CRITICAL 门禁。共保留 fs/sbom 原始与 VEX 过滤、secret、misconfig 六份 SARIF，CI 不依赖 GitHub Release 的 Trivy 二进制下载。`verify-vex.py` 要求 raw 的每个组件/CVE 都有精确 PURL 的 `not_affected` 声明，拒绝未处置、过期或不匹配声明，并要求过滤后 SARIF 无 finding。原始结果不会因 VEX 被删除；新增漏洞、扫描失败、报告缺失、secret 或 misconfig finding 均失败关闭。

历史记录（2026-12-23）：当时完成 14 CVE / 15 个组件命中的逐项处置，raw FS 5 / SBOM 15 保留，VEX 过滤后 FS 0 / SBOM 0，secret 0。该结果只属于当时基线，不代表 ADR-30 三线工作区；当前复验见第 5.1 节。OpenVEX 只覆盖经审计的源码路径，不表示 Boot 2/3 依赖已修复或消费者应用不受影响。逐项证据见 [已知漏洞与处置](../security/known-vulnerabilities.md)。

不修改当前工作树的双副本可复现验证：

```bash
./scripts/verify-reproducible.sh
```

真实发布由 `.github/workflows/release.yml` 从既有不可变 `v<version>` tag 启动；`scripts/prepare-release.sh` 只在该临时 checkout 中替换 groupId/version。`--artifacts` 和 `--signed` 环境检查分别验证坐标与签名/Central 凭据，缺少任何一项即失败。中央仓库仅 staging，`autoPublish=false`，不会由 M0 流程自动公开。

完整发布验收还需 sources/javadoc/SBOM、SBOM/Trivy 扫描、可复现构建、消费端安装验证和逐步 staging；全部由 CI 明确报告，不把本地无凭据环境标记为已发布。

### 5.1 当前三线复验（ADR-30 / ER-528，2026-12-24～26）

- 33 项目全 reactor 在 JDK 17 执行 `clean install`（未加 `quality`）全部 SUCCESS；20 项目执行 `-Pquality,release-artifacts clean verify` 全部 SUCCESS。Boot 2/3 consumer `clean verify` 与依赖树/effective 检查保持 PASS，根与 18 个发布项的 effective `maven.deploy.skip` 均为 false。
- 完整聚合 SBOM 含 168 components；官方 CycloneDX 1.6 schema 与发布 invariants PASS，许可证 169/169 PASS。
- `scripts/verify-reproducible.sh` 最终结果为 `PASS: 78 artifacts are byte-for-byte reproducible.`。这只证明本次双构建的 78 个制品一致，不替代跨平台、真实签名或 staging。
- 固定 Trivy 0.58.1 真实门禁 PASS：raw FS 0、SBOM 18 条（16 CVE / 18 组件）；新增 `CVE-2026-47889` 和 `CVE-2026-59414`，Boot 2/3 各一条。OpenVEX v2 共 16 条 statement，精确覆盖 18 个组件，filtered FS/SBOM 0，secret 0。raw 报告继续保留，VEX 过滤不是依赖修复或风险接受。
- 两个新 CVE 均已核查官方公告和源码；没有公开同线升级，未伪造依赖修复。Boot 2/3 trailing-slash 授权负例各 2 项测试通过。
- `bash scripts/verify-api-compatibility.sh` 已执行 exit 0，输出 `BOOTSTRAP: Revapi NOT RUN; no previous stable release exists (current=2.0.0-SNAPSHOT).`。这是首版 BOOTSTRAP，不是跨版本 Revapi PASS。
- `bash scripts/verify-failure-matrix.sh boot` 已执行 exit 0：`PASS: boot (3 real test reports)`；Boot 2/3/4 `EasyRedisGenerationRefreshIT` 各 1 test，failure/error/skipped 均为 0。
- 2026-12-25，不可变提交 `b787c9f…` 在 JDK 17 / Docker 29.2.1 下执行完整 `-Pquality,release-artifacts,docker-verify clean verify`，33 模块 BUILD SUCCESS，耗时 20:35；242 份 XML 共 1417 tests、0 failure/error、6 skipped。跳过项为两个真实浏览器用例、Performance/Serializer/Soak 三个专项 profile 及一个 Docker 可用时不执行的不可用负例，均未计为通过。2026-12-26 又在 `b334209…` 执行 `scripts/verify-redis-compatibility.sh topologies`：Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各 93 tests（core 74、test-support 15、Boot 4 starter 4），合计 372 tests、0 failure/error/skipped，固定 digest 矩阵全部 PASS，报告在 `target/redis-compatibility/`。同日在 `a4c677c…` 执行 `verify-failure-matrix.sh all`：core/components/Boot 分别 3/5/3 份真实报告，共 26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，报告在 `target/failure-matrix/`。同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot 3/4 `EasyRedisMonitorBrowserSmokeTests`，各 1 test、0 failure/error/skipped，BUILD SUCCESS；SPA 渲染、401/403 鉴权、写方法拒绝及零浏览器异常均由脚本硬断言。日志与汇总在 `$TEMP/er528-docker-b787c9f.log`、`$TEMP/er528-docker-b787c9f-tests.json`。
- 2026-12-26，`scripts/verify-soak.sh PT24H` 在同一候选真实完成并 exit 0：requested=86,400,000ms、actual=86,403,024ms，四个独立 JVM 共 358,289,059 次成功操作、287 次经验证的断连重连、11,380 次采样；故障注入记录 1,410 次 `faultErrors`，不属于测试失败。JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为 0，客户端连接数由 1 回到 1；证据在 `target/soak-24h/`。
- 2026-12-25～26，正式 `verify-performance.sh PT10S PT2S` 三次均未通过 `sync-1/64` 的 5% 开销门禁：第一次吞吐 0.259% / p50 5.598%，第二次吞吐 48.872% / p50 44.599%，第三次吞吐 5.387% / p50 2.293%；任一指标达到 5% 即失败。六个 JMH 结果条目已产生，但整体性能门禁为 FAIL。保留三次原始报告，须在干净 CI runner 重跑，不调整阈值、不以 soak 替代，也不以反复重跑挑选通过样本。
- ER-528 本地实施与验收已完成，但不等同发布 GO；性能、真实签名、Central staging、外部治理和预生产仍未完成，ER-510/ER-520/RC 继续 NO-GO。历史 14 CVE / 15 组件、FS 5 / SBOM 15、129 制品及 ADR-29 结果只作为对应基线证据保留。
