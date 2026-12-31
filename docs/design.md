# Easy Redis 设计文档

> 版本：v0.1（草案）
> 状态：企业级设计复核完成，Owner 已确认首版范围；尚未开始编码，发布坐标保留参数位。实施任务见 [tasks.md](./tasks.md)。
> 定位：本文档是项目的**设计基线**，记录每个功能模块的知识点、实现思路与权衡（Trade-off），后续开发以本文档为准；重大设计变更需先修订本文档。

---

## 目录

1. [项目概述](#1-项目概述)
2. [总体架构与模块划分](#2-总体架构与模块划分)
3. [客户端选型分析](#3-客户端选型分析)
4. [多版本兼容设计（Spring Boot、JDK 与 Lettuce）](#4-多版本兼容设计)
5. [配置模型与多实例设计](#5-配置模型与多实例设计)
6. [自动装配设计](#6-自动装配设计)
7. [连接管理设计](#7-连接管理设计)
8. [核心操作 API 设计](#8-核心操作-api-设计)
9. [序列化体系设计](#9-序列化体系设计)
10. [防呆与可靠性设计](#10-防呆与可靠性设计)
11. [组件层设计（锁 / 限流 / 幂等 / 布隆过滤器 / 多级缓存）](#11-组件层设计)
12. [可观测性设计](#12-可观测性设计)
13. [扩展点（SPI）设计](#13-扩展点spi设计)
14. [企业级能力设计（高可用 / 安全 / 动态配置 / 治理 / 交付）](#14-企业级能力设计)
15. [测试策略](#15-测试策略)
16. [开源工程规范](#16-开源工程规范)
17. [版本路线图](#17-版本路线图)
18. [设计决策记录（ADR）](#18-设计决策记录adr)
19. [规范与参考基线](#19-规范与参考基线)

---

## 1. 项目概述

### 1.1 定位

`easy-redis` 是一个开源的 Spring Boot Starter，目标是在 **Lettuce** 之上提供一套**自主封装**的 Redis 接入与使用方案：

- 屏蔽单机（Standalone）、哨兵（Sentinel）、集群（Cluster）、主从（Master-Replica）四种部署模式的接入差异；
- 提供多实例、序列化透明、注解式组件（锁、限流、幂等、缓存）、可观测性等企业级能力；
- 把"用户少踩坑、少写代码、少查文档"作为核心竞争力。

### 1.2 设计目标

| 目标 | 衡量标准 |
|---|---|
| 开箱即用 | 引入依赖 + 配置 `host` 即可读写 Redis，其余全部有默认值 |
| 模式无关 | 单机切集群只改配置，业务代码零改动 |
| 多实例 | 一个应用可接入多套 Redis，按名注入，配置互相隔离 |
| 安全防呆 | 危险命令（`KEYS *`）从 API 层面移除；慢命令、无 TTL key 可观测 |
| 可扩展 | 序列化器、连接工厂、组件行为均可被用户 Bean 覆盖 |
| 可测试 | 四种部署模式均有基于 Testcontainers 的真实集成测试与模式专属故障契约 |

### 1.3 非目标（Non-Goals）

明确不做的事，避免范围蔓延：

- **不做分布式事务封装**：Redis 事务（MULTI/EXEC）在 Cluster 下语义受限，封装成"分布式事务"会误导用户；
- **不做延迟消息 / 消息队列**：Redis Stream 的可靠性语义不足以替代专业 MQ，文档中引导用户使用 RocketMQ/Kafka；
- **分布式锁算法自主实现但严格参照成熟语义**：基于 Lettuce + Lua 实现，参考 Redisson 的可重入、续期与等待唤醒设计；不宣称提供超出 Redis 单主模型的强一致保证（见第 11 章论证）；
- **Jedis 后端不在当前认证范围**：保留后端 SPI，但只有完成与 Lettuce 同等级契约、故障和兼容测试后才能声明支持；
- **不提供跨应用全局控制面、Redis 安装运维平台或凭据托管平台**：通过 SPI/文档对接现有 Prometheus、KMS、SIEM、配置中心；
- **不宣称未实测的云托管 Redis、Redis 发行版、GraalVM native 或合规认证支持**：兼容与支持必须来自认证矩阵。

---

## 2. 总体架构与模块划分

### 2.1 分层架构

```
┌─────────────────────────────────────────────────────────┐
│  用户业务代码                                              │
├─────────────────────────────────────────────────────────┤
│  组件层（可选）  @EasyLock / @RateLimiter / @EasyCacheable │  easy-redis-lock / cache
├─────────────────────────────────────────────────────────┤
│  操作层  EasyRedisClient → string()/hash()/zset()/...     │  easy-redis-core
│          序列化 SPI / key 前缀 / Pipeline / Lua / PubSub   │
├─────────────────────────────────────────────────────────┤
│  连接层  连接工厂 / 连接池 / Cluster 拓扑刷新 / 故障转移    │  easy-redis-core + Lettuce
├─────────────────────────────────────────────────────────┤
│  装配层  配置绑定 / 条件装配 / 多实例 Bean 注册 / 健康检查  │  easy-redis-spring-boot(2)-autoconfigure
├─────────────────────────────────────────────────────────┤
│  Redis Server（Standalone / Sentinel / Cluster / M-R）    │
└─────────────────────────────────────────────────────────┘
```

**关键架构约束：依赖方向只能向下。** core 不知道 Spring 的存在，装配层依赖 core，组件层依赖操作层。这带来两个直接收益：core 可被非 Spring 项目复用；Boot2/Boot3 的差异被隔离在装配层。

**API 边界：** 每个模块明确 `api`（语义化版本承诺）、`spi`（面向扩展者、独立演进）与 `internal`（调用方禁止使用）包，发布 Javadoc 只覆盖 api/spi，Revapi 分别配置兼容规则。所有 Jar 声明稳定的 `Automatic-Module-Name`，禁止 split package；不为了“支持 JPMS”仓促承诺完整模块路径，先保证 classpath 与 automatic module 实测可用。GraalVM native 只在完成 AOT 处理、动态代理/SpEL/序列化 `RuntimeHints` 与 native-image 契约测试后声明支持；虚拟线程只可作为业务执行器选项，不能替代 Netty EventLoop、有界背压或阻塞连接隔离。

**1.0 候选承诺面（ER-511）：** 当前没有公开稳定版本，不能伪造跨版本比较。`PublishedArtifactContractTests` 列出的发布模块（ADR-30 恢复为 17 个，单一来源 `config/release/published-modules.txt`）中，现有 public/protected Java 表面在首版前保守纳入兼容评审，`core.spi` 是面向扩展者的 SPI，与普通 API 同样严格；BOM 和空 starter 没有 Java 字节码比较对象，test-support、build-tests 和 examples 不属于发布 API。首版不以大规模改包制造“理想边界”，也不预先添加 `internal` 通配符或宽泛 Revapi ignore；未来缩小承诺面必须在稳定发布前显式评审。Revapi 是唯一的 Java 二进制兼容门禁，不再并列引入 Japicmp 或自维护文本签名。`config/compatibility/api-baseline.properties` 的 `NONE` 仅允许首个 `2.0.0` 及其 SNAPSHOT，且必须报告 `BOOTSTRAP: Revapi NOT RUN`；Central 首次发布后固定真实 groupId/version，后续 PR、nightly、unsigned/signed release 统一执行真实 Revapi，缺失基线、坐标不一致和比较失败均 fail-closed。

### 2.2 Maven 模块划分

```
easy-redis-parent                        # 构建、插件与本项目模块版本；不改写用户第三方依赖树
├── easy-redis-core                      # API/SPI/连接与命令核心；JDK 8、零 Spring 依赖
├── easy-redis-serializer-jackson        # 可选序列化实现，独立可选依赖
├── easy-redis-serializer-fastjson2
├── easy-redis-serializer-kryo
├── easy-redis-spring-boot-autoconfigure # Boot 3 / JDK 17 装配
├── easy-redis-spring-boot-starter       # Boot 3 用户入口（仅传递依赖 + 元数据）
├── easy-redis-spring-boot2-autoconfigure# Boot 2.7 / JDK 8 装配（复用 core）
├── easy-redis-spring-boot2-starter      # Boot 2 用户入口
├── easy-redis-lock                      # 可选：分布式锁算法与状态机（零 Spring）
├── easy-redis-ratelimit                 # 可选：定点令牌桶 / 精确滑窗（零 Spring）
├── easy-redis-cache                     # 可选：幂等 / BF / 缓存引擎（零 Spring）
├── easy-redis-monitor                   # 可选：只读监控控制台及独立 Web 适配
├── easy-redis-bom                       # 仅约束本项目模块及序列化器版本
├── easy-redis-examples                  # 示例工程与冒烟测试
└── docs                                 # 设计、配置、组件、运维与升级文档
```

### 2.3 模块划分的优缺点

**优点：**
- core 零 Spring 依赖 → 双版本兼容成本最低，单测不依赖 Spring 容器，速度快；
- 组件层可选 → 只用核心功能的用户不会被动引入锁、限流、Caffeine 等组件依赖；
- starter 模块极薄（只有 pom），符合 Spring Boot 官方 starter 的惯例。

**缺点：**
- 模块数量多，初次接触者需要一张导航图（README 必须提供）；
- 版本发布需要多模块统一发版（用 `flatten-maven-plugin` + 统一版本号解决）；
- Boot2/Boot3 两个装配模块存在**少量重复代码**（条件注解、属性绑定类），需靠"重复仅限壳层、逻辑全部下沉 core"的纪律控制。

---

## 3. 客户端选型分析

### 3.1 三个候选的底层原理

**Lettuce**
- 基于 Netty 的异步客户端，连接模型为**单连接多路复用**：一个 TCP 连接上通过命令流水线（pipeline）交错发送多个线程的命令，响应按序匹配。
- `StatefulRedisConnection` 线程安全，全应用可共享一个连接，默认不再需要"每线程一连接"的池化模型。
- Cluster 支持完善：维护槽位（slot）→ 节点映射的拓扑缓存，遇到 `MOVED` 更新槽位映射；`ASK` 是按其协议对目标节点执行的临时重定向，不等同于永久改槽；支持自适应拓扑刷新（adaptive refresh）与定时刷新。
- Sentinel 支持：通过 `RedisURI` 配置 sentinel 节点列表 + masterId，客户端自动发现主节点，故障转移后自动重连新主。

**Jedis**
- BIO 直连，每次命令是同步阻塞的"请求-响应"，**实例非线程安全**，必须搭配连接池（commons-pool2）使用。
- `JedisCluster` 对 Pipeline、跨 slot 多 key 命令支持有限，API 与单机版不一致（历史遗留问题）。
- 优点：模型简单直白，同步语义对初学者友好，某些极端短命令场景延迟略低。

**Redisson**
- 同样基于 Netty，但定位不是"命令客户端"而是**分布式对象框架**：`RLock`、`RSemaphore`、`RBloomFilter`、`RDelayedQueue` 等高级抽象开箱即用。
- 分布式锁的看门狗续期、可重入语义、Pub/Sub 唤醒等待者等实现经过多年生产验证。
- 代价：抽象层厚，用户容易"会用 RLock 但不懂底层"，且自带一套连接管理。

### 3.2 选型结论

**核心操作层与分布式组件层统一使用 Lettuce；分布式锁、限流、布隆过滤器等组件基于 Lettuce + Lua/Bitmap 自主实现，参考 Redisson 的成熟语义；Jedis 第一版不支持。**

### 3.3 该决策的优缺点

**优点：**
- 最难的连接管理、Cluster 拓扑、故障转移交由 Lettuce 成熟实现承载，项目精力集中在"封装体验"这个差异化价值上；
- 全部组件共享同一套 Lettuce 连接、超时、重试、指标与优雅停机机制，**无双客户端、无第二套连接**，依赖树与运维心智更简单；
- Lettuce 是 Spring Data Redis 默认客户端，用户心智成本低，排障资料丰富。

**缺点 / 风险：**
- 锁、可重入语义、看门狗续期、等待唤醒等组件需要自研，开发与验证成本显著高于直接引入 Redisson；质量必须用故障注入与并发测试证明，不能以"参考过源码"代替验证；
- 参考 Redisson 源码需遵守其 Apache License 2.0：直接复制的代码保留版权与许可证声明、标注修改并处理 NOTICE；优先学习语义后自主实现，发布前核查所参考版本的许可证要求；
- Lettuce 的异步模型在"阻塞命令 + 共享连接"场景有坑（如 `BLPOP` 会占用连接直到返回），需要在连接层为阻塞命令单独分配连接（见 7.5）。
- Lettuce 升级可能改变拓扑刷新等行为；CI 通过 lockfile/BOM 锁定已认证的精确依赖版本，项目发布 BOM 只管理本模块，不替用户锁定 Lettuce。

---

## 4. 多版本兼容设计

### 4.1 涉及的知识点

Spring Boot 2.x 与 3.x 对一个 starter 的实际影响点：

| 差异点 | Boot 2.x | Boot 3.x | 对本项目的影响 |
|---|---|---|---|
| 自动装配注册 | `META-INF/spring.factories` 中 `EnableAutoConfiguration` 键 | `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports` | 装配模块各自提供注册文件 |
| 自动配置注解 | `@Configuration` | `@AutoConfiguration`（语义化，支持排序） | 壳层注解不同 |
| 命名空间 | `javax.*` | `jakarta.*` | 本项目 core 不依赖 Servlet/Validation，影响趋近于零 |
| JDK 基线 | 8+ | 17+ | core 用 JDK 8 API/字节码即可双运行时兼容 |
| 配置绑定 | `ConfigurationProperties` API 基本一致 | 基本一致（构造器绑定更推荐） | 属性类可基本复用 |
| Actuator/Micrometer | Micrometer 1.x | Micrometer 1.10+（Observation API） | 观测层按版本分别适配 |

**关键认知：主要差异集中在装配壳层。** 连接管理、API 封装、序列化、组件算法与 Boot 版本无关；Actuator、AOP、Web、AOT 等适配仍按支持矩阵独立认证，不能用“99%”掩盖兼容工作。

**版本现状（2026-12-23）：** Spring Boot 4.2.0 对应 Spring Framework 7.1.0，基线为 Java 17、Jakarta EE 11 / Servlet 6.1；本项目只认证该精确 minor，不外推其他版本。当前发布线为 Boot 2.7.18 / 3.5.16，以及 ER-526 独立实现的 Boot 4.2.0 模块。ER-523 的直接升级 NO-GO 是历史评估证据，不能替代新模块的完整认证。Boot 3 artifact 在 Boot 4+、未知或非法版本下仍由自动发现、全部公开入口和 AOT 统一 fail-closed，并指引改用独立 Boot 4 starter；Boot 4 artifact 在 Boot 3 环境同样拒绝运行，不能只守主入口、静默 back off 或混用未验证装配。

**支持基线（2026-12-23，ADR-30，取代 ADR-29 的发布范围）：** 项目所有者已确认采用 Druid 式的 **共享 core + Boot 2 / Boot 3 / Boot 4 独立装配与 starter** 主流方案，三条线均发布、均提供基本功能与故障回归；Boot 4 为新项目推荐线，但不强制 Boot 2/3 用户迁移。三条装配壳保持独立 classpath 和互斥约束，复用 core、算法与序列化器，不为消除漏洞把 Boot 2/3 从发布范围删除。安全目标按实际发布 artifact 分别证明：公开兼容补丁能升级则升级；无公开补丁时依次评估移除无用依赖、隔离可选能力、在许可证允许且可审计时移植上游公开修复；仍有风险的逐项公开，不能把 VEX 的不可达判断写成漏洞修复，也不能把 Boot 4 的扫描结果外推到 Boot 2/3。ADR-29 仅保留为已撤销的历史决策，ER-527 的实施证据不得继续充当当前发布边界。

### 4.2 实现方案

- **单代码基线 + 按 Boot 主线隔离的装配模块**：core 以 JDK 8 API/字节码为基线（JDK 9+ 编译使用 `--release 8`，JDK 8 CI 原生编译或配合 API 检查），Boot3/Boot4 装配模块以 17 编译并依赖同一个 core；仅用 `source/target=8` 不够，因为它不能阻止误用高版本 JDK API。Boot 4 通过独立 `easy-redis-autoconfigure-boot4` / `easy-redis-spring-boot4-starter` 实现，不得向 Boot 2/3 artifact 混入 Boot 4 依赖；官方迁移指南同样不建议一个 artifact 同时支持 Boot 3/4；
- **Boot 4 候选边界**：ER-523 只评估 Boot 4.2.0 / Framework 7.1.0 / Java 17，以及其 BOM 管理的 Spring Data Redis 4.2.0、Lettuce 7.8.0.RELEASE、Netty 4.2.20.Final、Micrometer 1.18.0、Jackson 3.1.8 与 Jackson 2.21.8。Boot 的 Health、Security、Observation、Web MVC 自动配置已迁移到新包/模块，必须逐项适配并测试；Jackson 2 easy-redis envelope 与 Boot Jackson 3 的共存需要真实证明，现有序列化格式不得改变；
- **公开自动发现与 AOT 注册模型**：Boot 2 的 `spring.factories` 与 Boot 3/4 的 `AutoConfiguration.imports` 是唯一公开发现入口，必须登记主装配、Monitor、Jackson、Observation 和 Refresh；排序注解不能替代发现元数据，也不再增加重复 `@Import` 装配路径。Boot 3 的 `EasyRedisRegistryConfig` 由静态 `@Bean` 通过既有 `Binder + SpecConverter` 创建并保持 `easyRedisRegistryConfig` 名称与 infrastructure 角色；客户端 registrar 改为 `@Import` 加载的 `ImportBeanDefinitionRegistrar + BeanFactoryAware`，从容器取得同一个配置单例后只注册声明式客户端定义、qualifier、primary 和 alias。禁止 instance supplier、项目专属 AOT 排除补丁、开放 core 私有构造器或依赖 bean 覆盖规避冲突。内部实现 bean `easyRedisClientRegistrar` 不再是公共装配状态，公开功能 bean 名、lazy、刷新和 fail-fast 语义不变。AOT 构建期固定实例集合和 primary 拓扑，运行时必须使用一致拓扑；AOT 生成代码完成编译并在全新上下文真实 `refresh()` 才算通过，不能仅检查源码非空，也不等于 native-image 已认证。Boot 2 保留 Framework 5.3 registrar 生命周期，Boot 3/4 分别使用其 Framework API，三条线用相同公开行为契约验证；Boot 3/4 的版本互斥与 AOT 拒绝均有独立 consumer 或模块测试证据；
- **配置模型分离**：core 只接受不可变、完整校验后的 `EasyRedisConfig`/`InstanceConfig`；Boot2/Boot3/Boot4 各自维护自己的绑定 DTO 与 `Binder`，映射器显式生成 core 配置。可变绑定 DTO 不进入 core，也不在不同 Boot 线之间伪装成同一个 `@ConfigurationProperties` 类；
- 发布物用 artifactId 区分：`easy-redis-spring-boot2-starter`、`easy-redis-spring-boot3-starter` 与 `easy-redis-spring-boot4-starter`。三条 starter **互斥**，同 classpath 或跨 Boot 版本使用时启动失败并给出依赖排除/迁移建议，而不是让多套自动配置竞争；
- **组件也隔离 Spring 版本**：锁、限流、幂等、BF 的算法和缓存引擎保持 JDK 8、零 Spring 依赖，自定义注解独立存在；AOP、SpEL、BeanPostProcessor、Actuator、事务同步放入对应装配壳。monitor 分别提供 `javax.servlet`/`jakarta.servlet` Web 适配；
- **Lettuce 兼容基线**：core 只使用 Lettuce 6.1.10.RELEASE 与 7.8.0.RELEASE 共有的公共 API 子集编译，starter 默认继续遵循各自 Boot BOM，不把候选版本升级为默认依赖。URI 凭据在 builder 中设置；命令超时通过 `TimeoutOptions` 进入 standalone/sentinel/master-replica 的 `ClientOptions` 和 Cluster 的 `ClusterClientOptions`，热更新通过各自 `mutate()` 替换，禁止引用 7.8 删除的 client default-timeout 或 URI 凭据 setter。CI 对两条支持线锁定**精确 Lettuce patch 与 Netty 版本**，分别做生产编译、四模式连接、故障注入和行为契约测试；用户升级/降级到矩阵外版本后即为未认证组合，不得以版本范围推算兼容；
- **Cluster 初始连接 ready 契约**：Cluster connection 在首次暴露给调用者前，必须根据当前拓扑和 ReadFrom 使用两版共有的 `getConnectionAsync(host, port)` 并发建立所需 master/有效 replica 的共享物理连接；该重载不写入 Lettuce 的 slot writer/read 缓存，slot 缓存及其同步仍由 Lettuce 独占，禁止改用 nodeId/slot 重载干预缓存；MASTER/UPSTREAM 只需 WRITE，其他读偏好还必须通过两版共有的 `readonly(predicate).commands().ping()` 建立并等待覆盖全部目标的 READ 通道，不能只预热 WRITE 后宣称 replica 首条读取可用；该 PING 与既有启动健康检查使用同一 ACL 要求；slot owner 从完整可用 master 集合验证，SLAVE/REPLICA 两种角色标记均需兼容，FAIL/HANDSHAKE/NOADDR 等不可用节点不得作为 ready 目标。全部 future 共享一个拓扑/命令超时 deadline，成功才返回；失败时取消未完成 future、关闭当前连接并保留 fail-closed 异常，禁止无限等待、逐节点重置超时或只等默认节点。既有 `REJECT_COMMANDS`、有界背压、事务 master pinning、MOVED/ASK 和 UNKNOWN 语义不变，不允许改用 `ACCEPT_COMMANDS`、调用方 sleep 或额外业务重试制造通过。独立 consumer 复用 core TCK 验证 6.1.10 与 7.8.0，但这不表示 Boot 2/3 starter 已完成 7.8 全栈认证；Boot 4 starter 的 7.8 全栈证据由 ER-526 单独维护；
- **Boot minor 不等于天然兼容**：每个发布版本维护实际测试过的 Boot minor × JDK × Lettuce × Redis 矩阵。未测组合给出明确状态，不宣称“全 3.x”永远向后兼容；
- **构建与发布**：采用 CI Friendly Versions（`revision` 等）与 flatten 插件；CI 只做测试和暂存，签名只发生在 release 流程。固定构建 JDK、插件与依赖，产出去时间戳并做可复现构建比较；首个公开版本即提供 SBOM、签名和漏洞扫描报告。
- **Redis 5–8 真实矩阵**：Nightly 在 JDK 17 下，以 digest 固定的 Redis `5.0.14`、`6.2.14`、`7.4.2`、`8.0.3` 镜像复用 core 四模式 TCK（Lettuce 6.1.10.RELEASE）和 test-support 四模式/Toxiproxy 契约，另跑 INFO、认证和 Lua；Boot 4 starter 在每个 Redis major 使用其 Lettuce 7.8 闭包独立验证四种拓扑。精确镜像、本地复现与报告路径见 `docs/build.md`；这组矩阵不冒充所有 JDK × Boot × Redis 的完整笛卡尔积。
- **拓扑发现与版本差异**：测试基础设施只在 Redis 7+ Cluster 使用 `cluster-announce-hostname`/`cluster-preferred-endpoint-type`；Redis 5/6 使用容器 IP。Sentinel 全版本测试拓扑使用稳定容器 IP，因为被杀 master 的 Docker DNS 名称会消失，hostname 重试会让 Sentinel 反复进入 tilt 并延迟 failover。`RedisAddressResolver` 必须把实际公告地址映射到宿主机直连或 Toxiproxy 地址。Redis 5 明确验证 ACL 命令不可用，Redis 6+ 才验证 ACL 用户允许与越权拒绝；不得用新配置启动旧服务器，也不得把 skip 当兼容。
- **Cluster 重定向身份**：Redis 的 `CLUSTER NODES` 拓扑可返回节点 IP，而同一节点在 ASK/MOVED 中公告配置的 hostname；Lettuce 默认按重定向地址是否已出现在拓扑中做 membership 校验，会把这种合法重定向拒绝为 `UnknownPartitionException`。core 因此设置 `validateClusterNodeMembership(false)`，保留有界 `maxRedirects` 和 adaptive refresh，并以非空 slot 的真实 ASK→MOVED 测试认证。Redis 集群必须位于受信网络；不可信 Redis 可返回任意重定向地址，部署侧仍需限制客户端网络出口。
- **背压计数闭合**：等待者计数一旦增加，无论正常取得 permit、超时还是因等待者上限被拒绝，都必须在同一 `finally` 中归还；拒绝路径不得留下永久等待 gauge 或 queued bytes。真实 Toxiproxy 背压测试必须断言拒绝后恢复和最终指标归零，而不只检查 `QueueFullException`。

### 4.3 优缺点与替代方案对比

| 方案 | 优点 | 缺点 |
|---|---|---|
| **共享 core + 三装配壳（采用）** | 核心逻辑一份，bug 只修一次；Boot 2/3/4 发版同步 | 少量壳层重复代码；core 被 JDK 8 语法约束（不能用 record、var 等） |
| 双分支独立维护 | 各版本可用最新语言特性 | 双倍维护成本，修复容易漏同步，长期必然腐化 |
| 运行时反射适配 | 单一 artifact | 复杂度高、调试困难、启动性能差，不推荐 |

---

## 5. 配置模型与多实例设计

### 5.1 涉及的知识点

- `@ConfigurationProperties` 宽松绑定（relaxed binding）：`max-active` / `maxActive` / `MAX_ACTIVE` 等价；
- 嵌套属性与 `Map<String, XxxProperties>` 绑定（多实例的树形配置）；
- **动态 Bean 注册**：多实例的 Bean 数量在编码期未知，需在容器启动期按配置动态注册——`ImportBeanDefinitionRegistrar` 或 `BeanDefinitionRegistryPostProcessor`；
- `@Primary` 与 `@Qualifier` 的注入解析规则；
- `spring-configuration-metadata.json`：IDE 属性补全与文档悬浮提示的原理。

### 5.2 配置模型设计

```yaml
easy:
  redis:
    mode: standalone            # standalone / sentinel / cluster / master-replica
    nodes: 127.0.0.1:6379
    password: xxx
    database: 0                 # Cluster 只允许 0；非 0 时启动校验失败而非静默忽略
    command-timeout: 3s
    connect-timeout: 2s
    key-prefix: ""              # 全局 key 前缀，默认空
    # 序列化器经 bean/SPI 绑定，不存在 easy.redis.serializer 属性键。
    # 权威属性全集见 docs/config.md；只配置当前 mode 对应的 cluster/sentinel 子树。
    pool:
      max-active: 32
      max-idle: 16
      min-idle: 4
      max-wait: 1s
    instances:                  # 多实例：每个 key 是一个实例名，配置不继承顶层值
      session:
        mode: sentinel
        sentinel:
          master: mymaster
          nodes: 10.0.1.1:26379,10.0.1.2:26379
      cache:
        mode: standalone
        nodes: 10.0.2.1:6379
```

### 5.3 多实例 Bean 注册实现思路

1. 装配模块通过本 Boot 线的 `Binder` **一次性绑定整棵配置树**，完成跨字段校验后生成不可变 `EasyRedisRegistryConfig`。配置绑定、校验和 BeanDefinition 注册只走这一条路径，避免 Registrar、`@ConfigurationProperties` 和 `@Bean` 各自重复绑定；
2. `ImportBeanDefinitionRegistrar` 只负责声明 BeanDefinition，不在注册阶段连接 Redis。每个实例注册一个 `EasyRedisClientFactoryBean`（`getObjectType()` 明确、singleton、延迟到正常依赖注入阶段创建），由 core 工厂创建 `EasyRedisConnectionFactory` 与稳定 `EasyRedisClient` 路由门面；
3. **命名与注入**：default 使用 `easyRedisClient`，命名实例使用 `{name}RedisClient`。`primary-instance` 对目标 BeanDefinition 设置 primary；命名 Primary 仅在容器不存在 `easyRedisClient` Bean/别名时注册该别名。若顶层连接属性已创建 default，再设置 `primary-instance: session` 会因 `easyRedisClient` 已被占用而抛出 `IllegalStateException`，不得跳过冲突或依赖 `allow-bean-definition-overriding=true` 静默覆盖。合法选择是移除顶层隐式 default、只保留命名 Primary，或保留 default Primary 并用 `@Qualifier("{name}RedisClient")` 注入其他实例。确需用户完全替换时提供显式 `easy.redis.enabled=false` 或 SPI 定制入口；
4. **默认实例规则**：只有顶层存在连接属性（当前为 `nodes`）时才创建 `default`，仅配置 `instances` 时不得隐式连接 `127.0.0.1`。未指定 Primary 且存在 default 时以 default 为 Primary，否则不设 Primary；按类型无 Qualifier 注入在多实例无 Primary 时应失败并提示；
5. 实例名限制为 `[a-z][a-z0-9-]*`，禁止 `default`、`manager` 等保留名及 Bean 名冲突；实例级配置整体替换，未配置项回退框架默认值而非顶层实例值；
6. `EasyRedisManager` 只保存实例目录和路由，不持有另一套连接。动态重建由每个 `EasyRedisClient` 内部 generation 完成，Manager 中的对象身份与已注入引用保持稳定。

**注入方式：**
```java
@Autowired EasyRedisClient redis;                                  // 默认实例（@Primary）
@Autowired @Qualifier("sessionRedisClient") EasyRedisClient s;     // 命名实例
manager.getClient("cache");                                        // 门面按名获取
```

### 5.4 容量与生命周期默认值

首版基线为：每实例 `max-in-flight=1024`、`max-waiting-callers=1024`、`max-queued-bytes=64MiB`；Pipeline 默认最多 1000 命令/8MiB；复合 SCAN 游标默认空闲 30s、绝对 10 分钟失效；Pub/Sub 每 listener 队列默认 1024 条并受实例级字节上限约束；阻塞连接池默认 4；Redis drain 默认预算 30s。所有容量可配、可观测且有硬上限，不提供 `unlimited`。这些是安全起点，必须由基准/soak 验证并按 workload 调整，不声称适合所有企业负载。

### 5.5 优缺点

**优点：** 单实例配置极简，多实例配置同构（学习成本不随实例数增加）；Bean 静态注册，启动期完成校验，失败快速暴露。
**缺点：** 动态注册 Bean 的代码比常规 `@Bean` 方法复杂，调试栈不直观；**不支持运行时动态增删实例**（第一版明确不支持，避免配置中心联动的复杂度）。配置校验失败默认启动失败；但**连接失败与配置失败分开处理**：`startup-check: false`（默认）只校验配置并延迟建连，避免 Redis 短暂不可用拖住整个应用发布；设为 `true` 时才执行启动 PING 并在失败时终止启动，健康检查独立反映运行期状态。

---

## 6. 自动装配设计

### 6.1 涉及的知识点

- Spring Boot 自动装配原理：`@EnableAutoConfiguration` → 读取注册文件 → 按条件注解过滤 → 实例化配置类；
- 条件注解族：`@ConditionalOnClass`（类路径存在才装配）、`@ConditionalOnProperty`（开关）、`@ConditionalOnMissingBean`（用户优先）；
- `@EnableConfigurationProperties` 激活属性绑定；
- `ApplicationContext` 启动失败快速报错（`IllegalStateException` + 清晰消息）vs `FailureAnalyzer`（Boot 的失败分析器，可输出定制化的"人话"报错）。

### 6.2 装配顺序设计

```
EasyRedisAutoConfiguration
 ├─ @ConditionalOnClass(EasyRedisClient.class, RedisClient.class)
 ├─ 检查 easy.redis.enabled 与 Boot2/Boot3/Boot4 starter 互斥
 ├─ Binder 整树绑定 → 跨字段校验 → 不可变 RegistryConfig
 ├─ Registrar 声明各实例 FactoryBean / Primary / 别名
 ├─ 单例 SPI：实例限定 Bean → 全局用户 Bean → 内置默认
 ├─ 集合 SPI：ObjectProvider 收集全部，按实例过滤并排序
 └─ 健康、指标、监听器等按独立条件装配
```

互斥处理：与 `spring-boot-starter-data-redis` 默认共存，启动摘要做一次 WARN（两套客户端各有用途，直接让位会误伤迁移期用户）；提供 `easy.redis.legacy-warn: false` 关闭提示。核心连接、事务、阻塞、订阅和关闭语义由 core 统一状态机负责，`SmartLifecycle` 只把 Spring 停机事件翻译成 core 调用，避免非 Spring 使用与测试路径出现第二套生命周期。

### 6.3 用户便捷性细节

- **配置元数据**：正常 DTO 由 `spring-boot-configuration-processor` 生成元数据；手工补充 `additional-spring-configuration-metadata.json`，覆盖 Map value 类型、枚举、单位、废弃项与动态 `instances` 示例，并在 CI 比对属性模型和元数据，防止文档漂移；
- **启动摘要日志**：INFO 输出生效配置摘要（模式、节点、池大小、认证矩阵状态），密码/TLS 私钥/凭据引用均脱敏，多实例逐个打印；
- **启动校验人话报错**：实现 `EasyRedisFailureAnalyzer`，把常见配置错误翻译成可操作提示；Boot2 与 Boot3 都在各自 `META-INF/spring.factories` 注册 `org.springframework.boot.diagnostics.FailureAnalyzer`，Boot3 的 AutoConfiguration.imports 并不负责 FailureAnalyzer。例如 sentinel 缺 master：
  ```
  easy.redis.sentinel.master 未配置：哨兵模式必须指定主节点名称（master），当前 mode=sentinel。
  请参考文档：https://.../docs/config.md#sentinel
  ```
- **开关**：`easy.redis.enabled: false` 可整体禁用装配（多模块工程中某些模块不需要 Redis 时很有用）。
- **可选序列化器隔离**：Jackson/Fastjson2/Kryo 的装配使用独立 `@Configuration` 与 `@ConditionalOnClass`，不能在共享配置类的方法签名或字段中提前加载缺失的可选类；`spring-configuration-metadata.json` 对动态 `instances` 的嵌套补全能力有限，需附完整 YAML 示例。

### 6.4 优缺点

**优点：** 符合 Boot starter 惯例；真正全局的基础设施 Bean 用 `@ConditionalOnMissingBean` 兜底，实例级策略由 `InstanceContext` 解析，用户可覆盖且不会误伤其他实例。
**缺点：** 条件装配链越复杂，"为什么我的 Bean 没生效"越难排查——缓解手段：启动摘要日志 + Actuator 的 `conditions` 端点天然支持，文档中给出排查指引。

---

## 7. 连接管理设计

### 7.1 Lettuce 连接模型（核心知识点）

- **单连接多路复用**：Netty Channel 上命令流水线化，响应按 FIFO 匹配。多线程共享一个 `StatefulConnection`，天然高吞吐；
- **同步 API 是异步的包装**：`sync()` 内部等待 Future；Lettuce 命令超时通常只让 Future 失败而不证明服务端未执行。core 不让用户超时直接取消底层命令，而是在 Lettuce 命令生命周期外实现调用方 deadline：调用方按时收到失败/UNKNOWN，底层命令仍由连接协议栈跟踪到响应、异常出栈或物理连接关闭；另设连接级最大无响应时间，到期废弃物理连接，防止永久占用；
- **低开销命令超时调度（ER-520/ER-530）**：内部持有的 `ClientResources` 保留 Lettuce `TimeoutOptions` 与热更新，不以关闭底层超时换取性能；其 `eventExecutorGroup` 仅将延迟至少 1 秒的一次性 `Runnable` 定时任务适配到 100ms tick、512 格的 deadline 分桶调度器，量化误差不超过一个 tick。短于 1 秒的任务保留 Netty 精确定时路径，普通任务、周期任务与 `Callable` 也不改变。ER-530 针对 JFR 已定位的 `HashedWheelTimer.Worker.processCancelledTasks` 集中清理开销，取消 `Timeout.cancel()` 的 MPSC 回传：每个 deadline 落入固定分桶，命令完成后的 Future 取消在调用线程持有对应分桶锁时直接移除，定时线程只扫描到期分桶，不再逐条处理全量取消队列。分桶内仍以原子 Future 状态保证取消与到期只执行一次；错过本轮分桶的迟到注册交由定时线程立即执行，关闭与注册竞争通过 stopped 后检查和分桶清理双重收束，不能丢失未取消任务。适配 Future 保持取消、监听器和运行后不可取消语义，到期任务必须回派到创建 Future 时选定的 `EventExecutor` 执行，单个定时线程只负责扫描与派发，分派拒绝必须完成 Future 为失败，不能让慢回调阻塞全局到期扫描或把用户任务放到私有 timer 线程；超时到期只负责完成对应 Lettuce 命令，不改变 §7.4 的底层终态与容量释放边界。该调度器与执行线程随内部资源统一关闭，未执行任务在关闭时取消；外部传入的 `ClientResources` 不替换调度器，也不接管其生命周期。容器/NAT 地址解析通过受控的 owned 构造入口传入，不能为传 resolver 退回到 external 默认调度器；真实 Redis 性能对照的 easy-redis 侧必须走该内部持有路径，raw Lettuce 基线、测量时长与选轮规则保持不变。ER-536 起，内建单命令异步（`LettuceCommandExecutor.executeAsyncInternal`）在 dispatch 标记区间内由 `TimeoutSource` 返回 `-1`，改由 executor 自有轻量分桶时间轮在调用方侧执行有界 deadline（超时只完成业务 future，不取消 Lettuce 底层命令，延续本节调用方 deadline 模型）；上述 ER-520/ER-530 组调度器继续服务未标记调用（健康检查、拓扑、校验、pipeline/transaction 及用户 Lettuce 直连）的协议超时，不作修改；
- **连接池的再定位**：Lettuce 下连接池不再像 Jedis 那样是必需品，但**事务（MULTI）与阻塞命令（BLPOP 等）必须独占连接**，因此仍需一个小的独占连接池（commons-pool2）。

### 7.2 四种模式的连接工厂

| 模式 | Lettuce 实现 | 关键配置 |
|---|---|---|
| Standalone | `RedisClient` + `RedisURI` | host/port/db/password/timeout |
| Master-Replica | `RedisClient` + 多节点 URI + `ReadFrom` | 读策略：master/replica/prefer-replica |
| Sentinel | `RedisURI.Builder.sentinel(...)` | sentinel 节点列表 + masterId；**Redis 与 Sentinel 的账号密码分别配置**，客户端监听主切换 |
| Cluster | `RedisClusterClient` + 种子节点列表 | maxRedirects、拓扑刷新策略 |

**读写一致性约束：** 所有模式默认主节点读写；`read-from: replica/prefer-replica` 是显式最终一致读选择。core 为锁、限流、幂等、BF、版本化缓存提供**独立 master-pinned 内部连接门面**，所有键命令和元数据读取都固定主节点，不受业务 `ReadFrom` 影响，也不能依赖 Lettuce 对 Lua 的命令分类碰巧路由主节点。测试验证四种模式下实际命中节点角色。静态 Master-Replica + `ReadFrom` 只提供连接和读路由，**不自动选主、不等于 Sentinel 故障转移**；Redis 复制异步，不能宣传强一致。

### 7.3 Cluster 拓扑刷新（必须理解的底层）

- 客户端启动时从种子节点拉取 `CLUSTER SLOTS`，构建 slot→节点映射缓存；
- 命中错误节点时：`MOVED` 更新持久 slot→节点映射；`ASK` 只在目标连接上执行一次性 `ASKING` + 原命令，**不修改持久槽映射**。重定向处理与自适应拓扑刷新触发器是两件事；
- **自适应刷新**（adaptive）：仅在收到 MOVED/ASK 或持续失败时触发刷新，开销小；
- **定时刷新**（periodic）：兜底场景——主从切换但无客户端感知到 MOVED 时，靠定时刷新纠正。默认开启 30s（可配），并加入随机抖动、避免多实例同时全量刷新；它只能**降低**故障切换后访问旧主的持续时间，不能消除故障窗口。容器/NAT 部署需验证 `CLUSTER SLOTS` 宣告地址对客户端可达，否则拓扑再正确也连不上。自适应刷新按锁定的 Lettuce 版本显式启用并限制触发频率，不依赖版本默认行为。

### 7.4 背压与故障期资源保护

共享连接不等于可以无限堆积命令。显式配置 Lettuce 断连期间 `REJECT_COMMANDS` 与有界 `requestQueueSize`，但它**只覆盖连接层排队，不是全链路背压**。每实例增加公平的 `max-in-flight` 许可和 `max-waiting-callers`，许可等待计入总 deadline，禁止在 Netty IO 线程同步等待许可；**调用方 Future 超时不能释放许可或字节记账**，只有底层响应/异常已从连接协议栈出栈，或对应物理连接被废弃关闭，才释放资源，因此“用户已超时”和“连接仍占用”分别计量。若锁定的 Lettuce 版本无法提供所需底层终态信号，则禁用其提前完成 Future 的超时方式并以 core deadline + 连接废弃实现，不能在 `finally` 中提前放行容量；同时限制排队字节、序列化输入字节、Netty `WriteBufferWaterMark`、Pipeline `maxCommands/maxBytes`、阻塞池等待者和 Pub/Sub 业务队列，避免只限条数却被大 value 撑爆内存。分别暴露连接队列、已发送未响应、Netty outbound 估算、业务等待者及拒绝数指标。`QueueFullException`、`BackpressureTimeoutException`、`DisconnectedException` 与普通命令超时分类，全部快速失败且可观测。

### 7.5 阻塞命令与连接隔离

`BLPOP`/`BRPOP`/`XREAD BLOCK` 等命令走独立小连接池（默认大小 4，可配）和独立调用者上限，与共享主连接隔离。**服务端 block 时间必须小于客户端总 deadline；`BLOCK 0` 禁止或强制设置绝对上限。** 本地超时、取消或 generation 强制到期时返回“结果未知”，废弃并关闭该物理连接，绝不能把仍可能在服务端弹元素的连接归还池；破坏性阻塞弹出不得自动重放。配置重建对阻塞连接同样适用最大保留时间，到期显式失败并允许调用方重新发起。

### 7.6 优缺点

**优点：** 连接模型清晰（共享连接 + 独占小池），资源占用低；拓扑刷新策略开箱即有生产级默认。
**缺点：** 双池模型增加理解成本；Lettuce 超时不断连的语义意味着"超时后服务端仍可能执行了命令"（如超时但 SET 实际成功），文档必须显式说明，避免用户基于超时做错误的重试假设。

---

## 8. 核心操作 API 设计

### 8.1 涉及的知识点

- **门面模式 + 分组 API**：`EasyRedisClient` 是门面，按数据结构分组（`StringOps`/`HashOps`/...），每组接口只暴露该结构的命令；
- 与 Redis 命令一一对应但做 Java 化包装（`Duration` 表达 TTL、泛型返回值、集合类型参数）；
- Pipeline 的回调式资源管理（模板方法模式，借鉴 Spring 的 `JdbcTemplate`/`RedisTemplate` 回调风格）；
- Lua 脚本缓存：受控脚本管理器在当前目标节点 `SCRIPT LOAD` 后执行 `EVALSHA`；业务连接只执行审核过的脚本，NOSCRIPT 的恢复规则见 §8.6。

### 8.2 API 形态

```java
public interface EasyRedisClient {
    StringOps string();
    HashOps hash();
    ListOps list();
    SetOps set();
    ZSetOps zset();
    GeoOps geo();
    HyperLogLogOps hyperLogLog();
    StreamOps stream();
    PubSubOps pubSub();
    ScriptOps script();
    PipelineResult pipeline(PipelineCallback callback);
    ScanCursor<String> scan(ScanOptions options);   // ScanCursor extends Iterator<String>, AutoCloseable
    EasyRedisWorkScope openScope();                  // 显式聚合请求/异步工作的准入生命周期
}

public interface EasyRedisWorkScope extends AutoCloseable {
    WorkToken capture();                            // 为异步回调增加一个引用
    default <T> T execute(Callable<T> task) throws Exception; // 同步工作免一次性token；默认经capture/call
    void close();
}
public interface WorkToken extends AutoCloseable {
    void run(Runnable task);                        // 激活 CommandContext，结束后释放该 capture
    <T> T call(Callable<T> task) throws Exception;
    void close();                                   // 任务未入队/被取消时必须释放
}

// 典型使用
redis.string().set("user:1", user, Duration.ofMinutes(10));
User u = redis.string().get("user:1", User.class);
List<User> list = redis.string().get("users", new TypeRef<List<User>>(){});
```

### 8.3 设计取舍

| 决策 | 优点 | 缺点 |
|---|---|---|
| 分组接口而非扁平大接口 | IDE 提示聚焦、易找命令、单接口可独立演进 | 接口数量多（~10 个），初看"类很多" |
| 按数据结构分组（对齐 Redis 命令手册） | 用户已有 Redis 知识直接迁移，学习成本最低 | 与业务概念无关（不打算做业务抽象，保持客户端定位） |
| 泛型 `get(key, Class)` / `TypeRef` | 消灭散落全项目的 JSON 转换样板 | `TypeRef` 匿名内部类语法略啰嗦（Java 限制，无法避免） |
| 回调式 Pipeline | 连接借还零泄漏，用户拿不到裸连接 | 回调内不能再做远程调用（文档提示，避免长耗时占用） |

### 8.4 Cluster 跨 slot 多 key 命令策略

`MGET`/`MSET`/`DEL` 多 key 在 Cluster 下要求同 slot。提供配置 `easy.redis.cluster.cross-slot: strict | auto`：

- `strict`（默认）：直接抛 `CrossSlotException`，提示用户使用 hash tag（`{user}:1`）自行保证同 slot；企业默认优先保护原子性与结果确定性；
- `auto`：仅对明确允许拆分的只读命令（如 `MGET`）按 slot 分组并行执行并按入参顺序合并结果；它是多次独立读取，**不是全局快照**，不同分组可能看到不同时间点的数据。`MSET`、多 key `DEL` 等写命令即使 auto 也默认拒绝，除非调用方选择带显式命名的 `msetAcrossSlots`/`deleteAcrossSlots` 非原子 API。任一子命令失败时抛 `PartialMultiKeyException`，携带成功/失败分组元数据，但**绝不自动重放整批写命令**。

默认 strict 牺牲一点便捷，换来"普通多 key API 不悄悄失去原子性"；跨 slot 写必须由业务显式选择并承担部分成功语义。

### 8.5 Pub/Sub 注解监听

```java
@RedisListener(channels = "order:paid")
public void onOrderPaid(OrderEvent event) { ... }
```

实现：装配层注册 `RedisListenerAnnotationBeanPostProcessor`（仿 Spring 的 `@JmsListener` 基础设施，Boot 2 / Boot 3 两条装配线逐字对称），扫描注解方法并做 fail-fast 签名校验（void 返回、1~2 个参数、第二参固定为 `PubSubMessage`、channels 非空无重复，非法签名报可行动错误）；CGLIB 代理按目标类扫描，JDK 动态代理仅能发现接口方法，代理限制在 Javadoc 明示。注解属性：`channels`（必填，逻辑 channel 名，经实例 `channel-prefix` 编码）、`instance`（空=Primary，显式 `"default"`=真实 default 实例，未知实例启动即 `ER-CFG-009`）。通过**每实例专用 Pub/Sub 连接**注册订阅（仅在存在 `@RedisListener` 时才物化对应 client，无监听不建多余连接），收到消息后按方法参数类型反序列化：`String`（UTF-8）/`byte[]` 直通，其余类型（含泛型）走实例序列化器，与 codec 装配一致。每实例一个监听容器（`SmartLifecycle`，phase 介于 Web 优雅停机与 client 生命周期之间），停机先于 client 关闭：先关闭全部订阅停止接收新消息，再按实例 `drain-timeout` 有界等待在途回调完成。同一 channel 只建一个订阅并串行分派保序，多个监听同 channel 时按注册顺序多路复用到该订阅；v0.1 不提供并行模式。断线自动重订阅，但重订阅完成前消息可丢失。普通监听队列满默认拒绝入队并记录/采样告警，**Pub/Sub 无法把该消息退回 Redis，拒绝即本次消息丢失**；锁唤醒使用定时复查兜底，缓存失效队列溢出时清空对应本地 namespace，三者不能共用一套盲目丢弃策略；反序列化和监听异常隔离——单个 listener 抛异常不影响同 channel 其他 listener 与后续消息，不杀死订阅线程。错误处理经 `RedisListenerErrorHandler` SPI 分层解析（实例限定 > 全局 > 内置默认记 ERROR；错误回调不外泄 payload，日志只含实例/channel/方法元数据）。
**缺点/边界：** Redis Pub/Sub 是**至多一次**投递（订阅者不在线即丢失），注解上不支持"可靠投递"的假象，Javadoc 中明示；需要可靠消息请用 Stream 或 MQ。

### 8.6 Pipeline、Lua、SCAN 与事务的准确边界

- **Pipeline 只是批量发送，不是事务、不保证原子性**。使用独占连接，回调只收集带类型异步句柄，关闭 autoFlush 后统一 flush，在一个总 deadline 内等待。每条命令统一返回 `SUCCESS/FAILED/NOT_SENT/UNKNOWN`，所有模式都携带部分结果，Cluster 另带节点分组；达到 deadline 后停止新增并收集全部句柄终态。只有 autoFlush 已恢复、协议状态正常且所有句柄终态明确时才归还连接，否则关闭/废弃；本地取消 Future 不是服务端未执行证明。批量受 `maxCommands/maxBytes` 双上限约束；
- **Lua** 的所有 `KEYS` 必须同 slot，由 `KeyCodec` 加前缀，字面 key 禁止。业务连接只执行预注册审核脚本的 `EVALSHA`；独立 `ScriptManager` 使用受控管理连接/凭据在当前目标节点 SCRIPT LOAD，处理扩容、新节点、SCRIPT FLUSH 和 NOSCRIPT，加载成功前业务请求显式失败并告警，**不用业务连接偷偷回退任意 EVAL**。若部署方明确不给运行时脚本管理权限，则 NOSCRIPT 直接抛 `ScriptUnavailableException`。安全边界是可信脚本、参数校验和服务端账号授权，不宣称 Redis 5/6/7 ACL 都能沙箱化 `redis.call()`；EVALSHA 缓存按节点维护。锁、限流、幂等、Bloom 与缓存的内部 Lua 使用 `ScriptOps.executeRaw`：ARGV 只接受原始字节和字符串/数值/布尔/字符标量，绕过业务值序列化器；回复 bulk-string 按 UTF-8 解码，不得经 `execute(..., String.class)` 进入 Jackson 等业务值序列化器。公开 typed execute 的 ARGV 与结果仍按配置的 serializer 处理业务对象；
- **SCAN** 的 `ScanCursor` 实现 `AutoCloseable`，提前终止必须释放 generation 引用。单机封装原生游标；Cluster 逐 master 扫描，复合游标包含节点集合、位置、拓扑 epoch 与 generation。epoch 不兼容时抛 `StaleScanCursorException`，只有显式 restart API 才从头扫描，不能无提示拼接两代游标。SCAN 允许重复，resharding 不保证恰好一次；只扫 master。固定前缀写入 MATCH 前按 Redis glob 规则转义，返回结果默认剥离物理前缀、还原逻辑 key；
- **原生 MULTI/EXEC** 使用有界 direct master 连接，不复用 Cluster/MasterReplica 顶层路由连接。callback 先在本地缓冲命令并校验 Cluster 单 slot，成功返回后才借连接、发送 MULTI 与业务命令；callback 或跨槽校验失败不发送业务命令。EXEC 后逐命令返回真实 outcome，明确无回滚、无跨 slot、无自动重试，也不提供以"分布式事务"命名的 API；
- **同步优先**：v0.1 只承诺同步 API，内部可使用 Lettuce async 实现；异步/响应式 API 在同步契约稳定后单独评审，避免过早暴露 Lettuce Future 导致封装泄漏。

### 8.7 Key 与 Channel 编码的统一入口

所有 key 经过唯一的 `KeyCodec`（UTF-8 + 前缀策略），覆盖普通命令、批处理、SCAN 的 MATCH、Lua KEYS、锁/限流/幂等内部 key；禁止各 Ops 自行拼字符串。Pub/Sub channel 与 Redis key 命名空间不同，使用独立 `channel-prefix`，避免误把业务 key 规则套到消息主题。多租户动态前缀依赖上下文传播，异步执行时不得默认继承普通 ThreadLocal，文档提供显式上下文传递方式。

---

## 9. 序列化体系设计

### 9.1 涉及的知识点

- Redis 只存字节，序列化器决定存取格式；key 与 value 的序列化需求不同：**key 固定 String**（可读性、运维友好、跨语言），value 可插拔；
- Java 序列化：JDK 原生（兼容性差、体积大、有安全风险）、JSON（可读、跨语言、体积中）、Kryo/FST（二进制、快、跨语言差）。

### 9.2 SPI 设计

```java
public interface EasyRedisSerializer {
    byte[] serialize(Object obj);
    <T> T deserialize(byte[] bytes, Type type);   // 所有实现必须支持显式目标类型
}
public interface SelfDescribingRedisSerializer extends EasyRedisSerializer {
    <T> T deserializeSelfDescribing(byte[] bytes); // 仅支持带受控类型元数据格式的实现
}
// 实现必须线程安全；Kryo 等非线程安全对象使用 ThreadLocal 或有界池。
```

Jackson/Fastjson2/Kryo 分别位于独立序列化模块，不让 optional 依赖拖入 core 类加载路径。`get(key, Class/TypeRef)` 是基础 API；无类型 `get(key)` 只有当前实现具备 `SelfDescribingRedisSerializer` 能力时才开放，否则抛能力异常。Jackson 使用严格 `BasicPolymorphicTypeValidator`，Fastjson2 不开启不受控 AutoType。

统一 envelope 至少包含 `formatVersion`、`serializerId`、payload 与可选受控类型元数据。**null 契约固定为：core 的 key/value 参数为 null 时直接拒绝；Redis 缺失值按 Ops 签名返回 null/Optional；空 byte[] 是独立输入，不当作 null；缓存穿透 NULL 是带版本的专用 envelope，不与缺失值或业务空对象混淆。** 序列化器禁止热切换。格式升级采用“旧格式只读白名单 + 新格式写入”的显式迁移配置、存量读取校验、双格式 golden fixtures、迁移指标与回滚步骤；没有格式兼容能力的实现不得声明支持在线升级。

### 9.3 各方案优缺点

| 方案 | 优点 | 缺点 |
|---|---|---|
| Jackson（默认） | 可读性好、跨语言、运维可直接 `GET` 看内容 | 体积比二进制大；多态需类型元数据 |
| Fastjson2 | 性能优秀、中文资料多 | 历史安全包袱影响用户信任（2.x 已重写，但需文档说明） |
| Kryo | 快、体积小 | 跨语言差；类结构演进兼容性弱；需注册类 |

JDK 原生序列化仅作为迁移文档中的反例与自定义 SPI 兼容方案，不进入内置实现清单。

**默认选 Jackson 的理由：** 对"开源组件的第一印象"而言，能直接用 redis-cli 读出 JSON 是调试体验的巨大加分，性能差距在绝大多数业务场景不是瓶颈；追求性能的用户一行配置切换 Kryo。

---

## 10. 防呆与可靠性设计

| 设计 | 实现 | 优点 | 缺点/争议 |
|---|---|---|---|
| **危险复杂度防护** | 不提供 `KEYS *`，统一可关闭的 ScanCursor；HGETALL/SMEMBERS/LRANGE/ZRANGE 等大集合读取提供分页/迭代 API，SCAN 有 COUNT、限速和最大扫描预算，危险命令默认拒绝 | 防止 O(N) 阻塞和无限扫描拖垮主线程 | 禁用 KEYS 不等于消灭所有 O(N)；大集合命令不能包装成“普通 getAll” |
| 全局 key 前缀 | 操作层统一在命令前拼接前缀 | 多应用/多环境共库隔离，运维可识别归属 | 默认空（不 surprise 用户）；开启后**跨实例复制、Lua 脚本内 key** 需同样加前缀，实现时要覆盖所有入口，遗漏即 bug |
| TTL 强制检查 | `require-ttl: off/warn/reject`，默认 off（通用客户端不能替业务禁止永久数据；缓存组件则默认有限 TTL）。配套 `existing-ttl: PRESERVE/REFRESH`，String 无 TTL 的 SET 在 reject 下拒绝，PRESERVE 使用 KEEPTTL；集合新 key 无 TTL 时按策略拒绝，已有 key 保留或刷新 TTL 必须由同 slot Lua/独占事务原子完成 | 防止永久 key 缓慢吃光内存，避免"先写后 EXPIRE"崩溃留下永久 key | 组件内部租约 key 有独立保留语义；普通 Pipeline 不具备原子性，白名单必须显式且有界 |
| 大 value / BigKey 防护 | String 超过字节阈值（默认 512KB 可配）支持 `warn/reject`；Hash/List/Set/ZSet 按元素数、分页预算或采样内存阈值告警，完整 key 不进日志 | 提前发现 BigKey，敏感场景可 fail-closed | 集合全量计数/采样有成本，需要限频；reject 必须返回可识别异常 |
| 统一异常体系 | `EasyRedisException` 根 + 连接/超时/序列化/跨 slot 子类 | 用户 catch 一类即可兜底，无需理解 Lettuce 异常树 | 异常翻译层会丢失部分原始堆栈细节——保留 `cause` 链即可 |
| 启动快速失败 | 装配期校验模式必填项 | 配置错误在部署时暴露，而不是第一次请求时 | 无 |

---

## 11. 组件层设计

**组件存储前置条件：** 锁、幂等、限流、version/tombstone、BF 元数据及全部 BF bitmap 都是正确性状态，所在实例/Cluster 所有相关 master 必须为 `noeviction`，不能让业务缓存驱逐它们。`startup-check=true` 时在启动期通过受控只读 CONFIG 校验，失败终止启动；`startup-check=false` 时允许延迟建连，但**预检通过前组件 admission 关闭、组件操作 fail-closed、对应 critical readiness DOWN**，不能跳过检查直接运行。账号无权限时严格模式按同一规则不就绪，只有显式 `assume-noeviction=true` 才允许以运维声明替代检测并告警。每个新 generation 接流量前必须重新通过相同校验；Cluster 拓扑新增 master、故障切换或 slot 迁移时也要校验新负责节点，预检未完成前暂停相关 slot 的组件流量并标记不就绪，防止同一代 client 内切换到可驱逐实例。生产建议与业务缓存分实例部署，且容纳 BF active/candidate 双份内存。

**统一注解契约：** 所有组件注解都有 `instance()`，默认空字符串表示解析 Primary；只有显式写 `"default"` 才选择真实 default 实例。没有 Primary 且存在多个实例时启动失败并提示指定。时间参数使用 `String` 或 `long + TimeUnit`，不能使用注解不允许的 `Duration` 常量；程序化 API 使用 `Duration`。AOP 默认数值顺序为 RateLimiter `-400` → Lock `-300` → Idempotent `-200` → Cache `-100` → 用户事务切面，均可配置；数值越小越外层。存在外围事务时幂等仍注册 afterCommit。代理自调用不生效，并用真实事务测试验证嵌套顺序，不能只靠“位于事务之外”的文字约定。

### 11.1 分布式锁（easy-redis-lock，基于 Lettuce 自研）

**存储与互斥：** 锁全程只使用一个 Hash（`owner token`、`count` 等字段），同一个 Lua 原子完成“首次创建或同 owner 重入”、次数更新与 `PEXPIRE`；**禁止先 SET String 再改 Hash，也禁止删除后重建**。解锁 Lua 校验 owner 和期望 count，减到 0 时 DEL 并发布解锁通知。等待采用“先订阅 → 再尝试获取 → 通知或定时唤醒复查”，共享少量订阅连接，Pub/Sub 丢失只增加等待延迟。

**重入与句柄：** acquisition session 只绑定当前线程；嵌套同线程获取复用 owner，跨方法调用由同一 ThreadLocal session 关联，异步任务/InheritableThreadLocal 不自动继承，需要新锁则独立获取并自行避免死锁。多个嵌套 Handle 必须按 LIFO 关闭，乱序关闭抛 `LockUsageException` 且不修改 Redis；重复 close 本地幂等。每次 release 带期望 count，响应未知后禁止重放递减。

**状态与结果未知：** session 状态至少包括 `ACQUIRING/HELD/LOST/RELEASE_UNKNOWN/RELEASED`。只有服务端明确返回未获得锁才 `Optional.empty()`；acquire 超时抛 `LockResultUnknownException`（携带 owner token），可用同 token、仅 count=1 的 Lua 最佳努力条件清理并告警，不能假设未持锁。reenter/renew/release 超时使 session 进入结果未知或 LOST，禁止新重入；业务应协作式停止。release unknown 后本地关闭幂等、停止正常业务并等待租约到期，不盲目重试或普通 DEL。固定租约用 `System.nanoTime()` deadline 主动转 LOST；看门狗使用每实例共享有界调度器，不为每把锁创建线程，在已接纳业务 drain 期间继续续期，续期失败立即 LOST。

**Fencing 与故障边界：** fencing 是显式能力而非每把锁的隐形成本。仅在锁 Hash **首次创建**的 Lua 中对同 hash tag 的持久 counter INCR，并把取得的 fencing token 存入 Hash；同 owner 重入只增加 count、返回原 token，不得再次 INCR，所有嵌套 Handle 共用 acquisition session 的 token。被保护资源必须原子拒绝小于等于已见最大代次的请求，记录日志不算防护。counter 只有在资源侧已永久拒绝旧代次后才能按 runbook 清理，不能随意设短 TTL，否则既可能内存增长也可能失去防护。Redis 异步故障切换仍可能回滚锁与 counter，因此这不是跨故障的绝对单调保证；强互斥使用数据库/ZooKeeper/etcd 等资源侧方案。锁与启用中的 fencing keyspace 要求 `noeviction`。

```java
@EasyLock(key = "'order:' + #orderId", waitTime = "3s")
public void createOrder(Long orderId) { ... }

try (LockHandle lock = redisLock.tryAcquire("order:123", Duration.ofSeconds(3))
        .orElseThrow(() -> new LockNotAcquiredException("order:123"))) {
    // Optional.empty 仅表示明确未获得；结果未知由异常表达
}
```

**优缺点：** 统一 Lettuce 连接、超时和观测，无第二客户端；代价是必须长期维护上述状态机、故障注入和兼容性测试。默认看门狗（30s 租约、10s 续期），显式固定 lease 不续期；获取失败和 Redis 异常均 fail-closed。

**实现注记（ER-200～203，M2）：**

- fencing counter 的物理 key 由获取 Lua 在服务端从锁物理 key 推导：取锁 key 第一个非空 `{...}` hash tag（无 tag 则用整个 key），拼成 `{tag}:easyredis:fence`，与锁 key 必然同 slot，且不受实例 key prefix 影响（prefix 对锁模块不可见）。
- 解锁唤醒通知由 Java 侧在解锁 Lua 返回“已删除”后通过 `PubSubOps.publish` 立即发布（channel `easyredis:lock:notify:<锁名>`，与订阅侧同走实例 channel prefix）；这是对本节“DEL 时发布解锁通知”的等价实现：Pub/Sub 本身 at-most-once，订阅先于获取、定时复查兜底，通知经 Lua 内 PUBLISH 或紧随其后的 Java 发布对等待者无语义差别，而后者避免了脚本 ARGV 携带原始 channel 名绕过序列化器的问题。
- 等待者注册与唤醒订阅建立是一个失败原子操作：若首次 `subscribe` 抛出异常，必须在同一 registry 临界区内撤销本次 FIFO 节点和全局 waiter 计数、移除空队列并取消未发布的 waiter，再原样抛出异常；不得污染同锁或他锁的既有等待者。否则调用方拿不到注册句柄，无法通过 `finally` 归还预算，瞬时订阅故障会最终伪造为永久 `ER-LOCK-002`。
- `LOST` 可由看门狗线程异步触发；会话注销必须移除**获取线程**的会话映射，不得读取看门狗自身的 `ThreadLocal`。丢失会话注销后，同线程下一次独立 `tryAcquire` 必须创建全新 owner/session，而不是重入旧 `LOST` 会话；旧 handle 仍按 fail-closed 契约在关闭时报告 `ER-LOCK-001`，`RELEASE_UNKNOWN` 不自动转为新获取。
- 锁脚本固定注册进 ScriptRegistry（`easyredis.lock.acquire/renew/release/cleanup`），禁止任意 EVAL；脚本返回单一 bulk 字符串协议（`status [fence] <TIME 秒> <TIME 微秒>`），Java 侧据此同时维护 fencing token 与服务器时间观测（后向跳变超过容忍阈值产生 clock drift 告警，但绝不修改本地单调 deadline）。
- 锁组件错误码族 `ER-LOCK-001`（LOCK_LOST）～`ER-LOCK-008`（CLOCK_DRIFT_DETECTED），消息前缀与 core 的 `ER-xxx` 体系一致；获取结果未知沿用 core 的 `ER-CMD-002`（RESULT_UNKNOWN）。

### 11.2 限流（@RateLimiter）

**算法契约：** 默认 `TOKEN_BUCKET`，注解显式提供 capacity、refill rate/per、单次 cost；初始满桶，采用整数定点刻度避免 Lua 浮点累计误差，所有算术限制在 Lua/RESP 可精确表达的整数范围并做溢出校验。`SLIDING_WINDOW_LOG` 为可选精确算法：ZSET 保存带唯一 request ID 的请求时间，Lua 原子清理窗口外记录、检查并写入，设置每 key 最大记录数，超限 fail-closed，避免以近似计数冒充精确窗口。两种算法返回统一 `RateLimitDecision`（allowed、remaining、retryAfter、resetAt、algorithm）。

```java
@RateLimiter(key = "#userId", algorithm = RateLimitAlgorithm.TOKEN_BUCKET,
        capacity = 20, rate = 10, per = "1s", cost = 1,
        failurePolicy = RateLimitFailurePolicy.FAIL_CLOSED)
```

**时钟与变更：** 使用 Redis 服务端 TIME 统一各节点时钟，但它不是单调时钟；负 elapsed 按 0 处理并输出时钟回拨指标/告警。参数变更引入 algorithm/parameter generation，旧状态不得按新参数直接解释；状态 TTL 由算法窗口和最大闲置时间计算。测试覆盖突发、边界时刻、并发、cost>capacity、时钟回拨/跳变、参数变更、溢出和故障切换。

**优缺点：** 单 key Lua 原子执行，同命名 Redis 的应用实例共享计数，是 Redis 作用域限流而非单机限流。主从异步切换可能丢状态，不能承诺故障期绝对精确。`failurePolicy` 必须显式或继承全局显式值：普通业务可默认 FAIL_OPEN 并告警，安全/支付建议 FAIL_CLOSED；不得静默忽略异常。

**实现注记（ER-210～212，M2）：**

- `easy-redis-ratelimit` 独立承载 API 与算法。令牌桶以 `10^6` 定点刻度保存 tokens，并保存 `[0, periodMicros)` 的整数 refill remainder；每次补充按 `whole periods + remainder` 计算，不会因请求边界的向下取整丢失分数速率。Lua 数值与中间乘积均限制在 `2^53-1` 内；整数除法用乘积回验修正 double 商，越界规则或响应直接失败。模型结果只有微秒时间粒度与定点粒度的声明误差，不使用近似滑窗计数。
- 两种算法各注册一个命名脚本：`easyredis.ratelimit.token-bucket` / `easyredis.ratelimit.sliding-window`，进入既有 ScriptRegistry/admin 脚本清单。每次调用仅一个 Redis key。状态 key 由原 key 与算法、全部参数、外部 generation 的 SHA-256 摘要派生；参数变化使用新状态，旧状态由 TTL 回收。Cluster 下原 key 的 hash tag 保留在派生 key 中。
- `SLIDING_WINDOW_LOG` 以每单位 cost 一个唯一 member 保存精确日志，窗口边界按 `(now-window, now]`；retryAfter 按恰好需要过期的第 N 条记录计算。ZSET score 使用 Redis TIME 微秒并受 `2^53-1` 精确整数保护。`maxWindowEntries` 超限是 `ER-RATE-005` 且始终 fail-closed，即使注解声明 FAIL_OPEN 也不放行。
- 时钟回拨时令牌桶负 elapsed 按 0 且不把 updated 回写为较早时间；滑窗保留未来时间记录并保守计数。两者均计数 `easyredis.ratelimit.clock.rollback` 并通知 `RateLimitEventListener`。拒绝、脚本/Redis 失败、AOP fail-open 分别计入 `easyredis.ratelimit.rejected/failures/failopen`；异步切换本身不可被客户端可靠探测，因此不伪造“丢窗口次数”指标。
- `@RateLimiter` 的 Boot2/Boot3 装配复用 Infrastructure APC + infrastructure advisor 模式，默认顺序为统一契约既定的 `-400`，由 `easy.redis.ratelimit.aspect-order` 配置。明确拒绝始终走 `RateLimitRejectHandler`；`failurePolicy` 只作用于 Redis/脚本等运行故障，FAIL_OPEN 打 WARN、计数并通知监听器，非法参数、未知实例与窗口预算超支永不借 fail-open 放行。
- 限流错误码族为 `ER-RATE-001`（RATE_LIMITED）～`ER-RATE-005`（WINDOW_BUDGET_EXCEEDED）。

### 11.3 幂等（@Idempotent）

**记录与租约：** Hash 保存运行态 `PROCESSING`、成功态 `SUCCESS_WITH_RESULT/SUCCESS_WITHOUT_RESULT` 与可推导的 `EXPIRED_UNKNOWN`，以及 owner token、lease generation、请求指纹、`processingUntil`、可选结果 envelope。**处理租约与记录保留 TTL 分离**：占位 Lua 使用 Redis `TIME` 计算 `processingUntil = redisNow + 调用方剩余处理预算`，后续所有逾期判断使用同一 Redis 时钟；应用本地 deadline 只用于计算剩余预算，不能把应用机器绝对时间传给其他节点比较。处理中 key 本身保留到 success/unknown retention；后续请求通过 Lua 发现逾期 PROCESSING 并原子转为 EXPIRED_UNKNOWN，不能依赖 keyspace notification 或“TTL 删除后还记得状态”。

**并发与事务：** 首次请求原子占位，同 key 不同指纹直接拒绝；占位有效且状态未丢失时，同指纹并发请求返回 PROCESSING，不再次进入业务。注解默认抛 `IdempotencyProcessingException`，由业务映射 202/409；程序化 API 返回明确 Decision，不能按任意方法返回类型硬塞“处理中”。事务在 afterCommit 才以 owner + generation CAS 转 SUCCESS，回滚后才应用 failure policy。afterCommit 的 Redis 超时/失败同样抛 `IdempotencyOutcomeUnknownException` 并告警，因为 DB 已提交。原请求超过 processingUntil 后才提交时，如 owner/generation 仍匹配可补记 SUCCESS；若已被新 generation 取代或记录丢失则对账，不能掩盖数据库可能已经提交。

**重复请求响应：** `SUCCESS_WITH_RESULT` 按方法声明的返回类型重放首次结果；未启用结果缓存的 `SUCCESS_WITHOUT_RESULT` 抛可处理的 `AlreadyCompletedException`，绝不重新执行业务，也不静默返回 null。结果缓存默认关闭、显式 `cacheResult=true` 才开启，需评估敏感数据与 retention。请求指纹对规范化参数、租户/主体和业务操作做带密钥 HMAC，不记录原始敏感请求。示例：

```java
@Idempotent(key = "#request.requestId", processingTimeout = "30s",
        recordRetention = "24h", cacheResult = true)
public OrderResponse submit(OrderRequest request) { ... }
```

**边界：** EXPIRED_UNKNOWN 默认要求查询/对账，不自动重跑；只有业务唯一约束保障时才显式允许新 generation 重试。Redis 故障切换可能丢记录，因此不承诺绝对 Exactly-Once。失败默认保留记录并由后续请求惰性迁移为 UNKNOWN，或由 reconciler 主动迁移；只有确认无副作用时才 `failurePolicy=RELEASE`。Redis 无法证明唯一性时默认 fail-closed。

**实现注记（ER-300，M3）：**

- 独立 `easy-redis-idempotency` 模块承载程序化存储 API；事务同步和注解 AOP 分别由 ER-301/302 接入。请求指纹使用带密钥 HMAC-SHA-256，对操作、幂等 key、租户、主体和调用方已规范化的 payload 做长度前缀编码，避免分隔符歧义；模块不记录密钥或原始 payload。
- 主记录 Hash 与同 slot 的结果 Hash 分开设置 TTL：主记录保存状态、owner token、generation、指纹和 Redis TIME 计算的 processingUntil，recordRetention 只控制主记录；resultTtl 只控制可选结果。结果先过期时，后续原子检查将 SUCCESS_WITH_RESULT 迁移为 SUCCESS_WITHOUT_RESULT，而不是重新执行业务。新占位会清理可能残留的旧结果，防止前一代结果串用。
- ER-301 在幂等模块内保持框架中立：`IdempotencyExecutor` 先获取占位，再通过 `IdempotencyTransactionOperations` 执行业务，并向回调上下文注册一次 afterCommit。Boot2/Boot3 分别提供 Spring `TransactionOperations` 适配；业务回滚不写成功，保留原租约直至 UNKNOWN。适配器必须区分“外层事务合法延迟回调”和“适配器根本没有执行回调”：只有本次回调确实执行、afterCommit 已注册且真实外层事务仍处于 active synchronization 时，业务结果才可带 PROCESSING 快照返回；外围事务的线程状态本身不是业务已执行的证据，自定义 `TransactionOperations` 跳过回调时必须抛 UNKNOWN。没有 completed 且不满足上述 pending 证据同样抛 UNKNOWN。PROCESSING 快照不会随后续提交自动更新，调用方须查询 store 获取最终状态。afterCommit 的存储失败向最外层提交方抛 `IdempotencyUnknownException`，明确业务可能已经提交，禁止把它当可重试异常自动重放；方法返回后的底层提交异常同样不得写 SUCCESS。结果载荷写入留到 ER-302，ER-301 只写 `SUCCESS_WITHOUT_RESULT`。
- ER-302 使用注解既定的 `processingTimeout`、`recordRetention`、`cacheResult` 与独立 `resultTtl`（默认 5m）；只有 `cacheResult=true` 才在 afterCommit 内通过 `IdempotencyCompletionFactory` 序列化并写结果，序列化/存储失败同样暴露 UNKNOWN。单个结果由 `maxResultBytes` 限制（默认 1 MiB），超限在提交后暴露 UNKNOWN，不静默降级为无结果；记录总容量由 recordRetention、Redis 内存和 noeviction 运维约束，不引入第二个本地缓存。重放按方法的实际返回 `Type` 和匹配的 `EasyRedisSerializer.serializerId()` 解码；serializer 不匹配或结果 TTL 已到期按 SUCCESS_WITHOUT_RESULT 处理并抛 `AlreadyCompletedException`，不得重新执行业务。PROCESSING 抛 `IdempotencyProcessingException`，EXPIRED_UNKNOWN 继续要求对账。key、tenant、subject 由 Boot 侧显式 SpEL 求值，不隐式读取认证上下文，不内置或记录 HMAC 密钥。
- ER-303 对账只允许操作 EXPIRED_UNKNOWN：`IdempotencyStore.reconcileSuccess(expected)` 用于已核实业务提交，`discardUnknown(expected)` 用于已核实业务未提交。两者都以完整 expected record 的 owner、generation、fingerprint 做 Lua CAS，其他状态或不匹配返回 false，不删除、不伪造成功；传输失败保持 UNKNOWN，绝不自动重放业务。UNKNOWN 通过 `find` 查询，通过 ER-IDEM-006 异常和运行手册告警处理。


### 11.4 布隆过滤器

**参数与持久化：** 位数组 + 多重哈希，按 `m = -n·lnp/(ln2)²` 计算位数，基于 Bitmap + Lua 自主实现；元数据持久化预期容量、误判率、hash 算法、参数版本和 generation。Java 位运算使用无符号/溢出安全计算并做边界测试，禁止用不同参数解释旧位图。BF 无绝对否定保证，但“可能存在”的误判率必须在目标容量内有测试依据；元数据 key 要求 noeviction。

**在线重建协议：** 元数据、active/candidate bitmap 使用同一 hash tag，所有 add 由 Lua 在服务端读取当前 generation，不能靠应用本地缓存决定是否双写。状态机为 `BUILDING → DUAL_WRITING → CANDIDATE_READY → SWITCHING → RETIRING`：建立 candidate 并做容量/内存预检；原子进入 DUAL_WRITING 后再取得数据源一致快照并幂等灌入，确保快照前旧数据被包含、快照后新数据被双写。**从 DUAL_WRITING 成功开始，贯穿 CANDIDATE_READY、SWITCHING 及崩溃恢复，直到 active 指针 CAS 切换成功，add 必须始终同时写旧 active/candidate**；只有切换完成后才能仅写新 active。旧 active 等读者退出再删除，构建失败保留旧 active。每步可恢复、有超时与告警；数据源绕过 BF API 的写必须通过可靠同步机制接入，否则协议不保证无漏项。

**缺点：** 普通 BF 不支持删除，容量耗尽需要按上述协议轮换；误判存在，只用于“可能存在”判断，不替代最终数据源查询。

**ER-310 实现注记：** 独立 `easy-redis-bloom` 模块。元数据 Hash 与 Bitmap 使用同一逻辑 key 的同 slot 后缀，固定保存 expectedInsertions、falsePositiveProbability、numBits、numHashFunctions、SHA-256/hashVersion=1 和 generation；已存在元数据逐项校验，禁止换参数解释旧位图。Java 用 SHA-256 前 128 bit 形成双重哈希，64 位溢出按定义回绕、`Math.floorMod` 计算非负 bit offset；Redis SETBIT/GETBIT 只通过命名 Lua 执行。add 返回 bit 是否变化与近似插入计数/容量告警，不把碰撞当作绝对存在证明；普通 BF 不提供删除单元素 API。

**ER-311 实现注记：** 通过显式 `BloomFilterRebuild` 控制器执行 `begin → startDualWrite → 数据源快照回填 → candidateReady → switchActive → awaitRetirement`；普通状态记为 ACTIVE。active/candidate bitmap 使用 base/candidate 两个同 slot 物理 key 和角色交换，CAS 只改 active 元数据与 bitmapRole，不复制大位图。add/contains 每次由 Lua 读取当前 generation/state；客户端缺少候选参数或 generation 过期时先刷新再重试，不用本地缓存决定是否双写。切换前失败可显式 abort 并保留旧 active，CAS 后只能完成 RETIRING；旧读者以 Redis TIME 的 readGrace 有界退出。数据源一致快照由调用方提供，绕过 BF API 的写入仍需可靠同步。

**ER-312 验收注记：** 用真实 OS 子进程分别在 DUAL_WRITING 与 CAS 后强制终止，由独立父进程按持久状态恢复；控制器重启只作为补充，不能代替进程中断证据。回填覆盖调用方提供的完整数据源快照，Redis/Toxiproxy 故障继续按 ResultUnknown 处理，不自动重放。

### 11.5 多级缓存（easy-redis-cache，Caffeine + Redis）

**知识点：**
- 两级结构：本地 Caffeine（低延迟、抗热点）+ Redis（共享、容量大），命中率和加载延迟分别观测；
- **普通模式：** 数据库提交后执行 DEL、本地失效和广播；允许旧值回填，只以有限 TTL 收敛，不能宣称严格一致。local/remote 默认均要求有限 TTL，local 使用 `expireAfterWrite`；TTL 抖动不能突破最小/最大边界；
- **versioned 模式：** value、valueVersion、null 标记放在同一 envelope，currentVersion/tombstone 与 value 以 hash tag 保证同 slot，Lua 原子读取/比较/写入。读取侧与写入侧共用 `VersionExtractor`/`MutationVersionProvider` 的**同一数据源版本语义**，不能注解取 result.version、写侧却用时间戳；Lua 数值版本限定在可精确表达范围，超出时使用等长十进制字符串字典序，禁止 double 比较普通 64 位 ID；
- **并发更新：** 写侧在事务内取得 per-key 单调版本（含 UPDATE、DELETE、重建和空值），afterCommit 用一个 Lua 将 currentVersion 更新为 `max(old,new)`、写 tombstone 并删除 value。多个 afterCommit 乱序时旧版本不能覆盖新版本。本地代次只防本进程回填，跨进程以防上述 Redis 状态机；
- **失败与保留：** 版本/tombstone/删除脚本失败必须重试、告警并进入 reconciler，不能记录后继续当作成功。loader 有基于 Redis 绝对时间的最大加载 deadline，超时结果直接丢弃；tombstone 保留期覆盖该 deadline 加安全边际且要求 noeviction。记录丢失/过期、Redis 故障或 DB 提交后应用崩溃仍可能留下陈旧缓存，需要 outbox/reconciler 才能缩窄该窗口；
- **三大问题：** 穿透（带版本的空值短 TTL + 可选 BF）、雪崩（有界 TTL 抖动）、击穿（同 key 本地 single-flight；跨进程默认仍可能并发，需要时叠加分布式锁）。

**ER-320 实现注记：** 基础缓存使用独立 `MultiLevelCache` API，注解装配留待后续任务。Redis value/currentVersion/tombstone 使用同 slot 后缀，envelope 固定保存版本、serializerId 与 NULL 标记；命名 Lua 原子写入值与版本。loader 开始前读取基准版本，加载结束时仅在 currentVersion 未越过该基准时回填，防止旧 loader 覆盖并发新写。Caffeine 用可变 Expiry 保留“新鲜 TTL + stale 窗口”，读取不延长 TTL；refreshAfter 只异步刷新，single-flight 与加载 executor 均有界。Pub/Sub 消息携带 key/version，只淘汰更低版本的本地项，至多一次丢失由 TTL 收敛。stale 仅在显式允许、仍在窗口且 loader 失败时返回；put/invalidate 发布新版本并保留 tombstone。

**ER-529 一致性注记：** 同 key 首次远端读取与 single-flight 注册之间必须按存在完成窗口处理：一个请求可能在旧 flight 完成前读到远端 miss，却在旧 flight 移除后才注册新 flight。新 flight 的创建者调用 loader 前必须二次读取远端并重新检查 `minimumVersion`；二次命中写回本地并返回 `REMOTE`，只有仍未命中时才执行 `loadAndCache`。不能靠延长本地 TTL、放宽 loader 次数断言或重复运行门禁掩盖重复加载。真实 Redis 回归必须确定性地暂停一个已经返回旧 miss 的读取，让另一请求完成加载后再放行，证明 loader 仍只执行一次。

**ER-512 一致性注记：** encoded-key 反向映射在本地值发生 Caffeine `REPLACED` 时必须保留，因为替换后的新本地项仍需接收更高版本失效；只有显式失效、过期和容量淘汰等真正移除本地项的原因才注销映射。该约束由“warm → 同 key put 替换 → 更高版本失效 → REMOTE 新值”的确定性回归固定。已经包含旧缺陷的历史制品无法由新二进制 retroactively 修复，受影响制品的混部失败是滚动升级阻断，不得通过降低断言、依赖 TTL 到期或重新分类为预期结果来放行。双 revision 门禁必须显式接收两个不同的完整 commit hash，不提供 `HEAD^/HEAD` 默认值，避免分支移动或默认父提交把未经评审、甚至已知有缺陷的制品选入验证对；consumer 必须从 new 归档编译运行，不能使用可能包含未提交修改的工作树。

**ER-321 实现注记：** `CacheInvalidationCoordinator.invalidateAfterCommit` 只注册数据库提交后的版本失效，不提前删除 Redis；没有隐式延迟二次失效。普通 cache-aside 竞态通过 afterCommit 回调和真实 Redis tombstone 测试；`CacheVersionReconciler` 先读当前版本，再执行非 stale 的新鲜读取，补偿丢失通知。版本写入失败、过期和 Redis 故障的专项降级属于 ER-322。

**ER-323 实现注记：** `@EasyCacheable` 由 Boot2/Boot3 提供同一 AOP 语义，cache advisor 默认 order=-500，位于限流/锁/幂等外层。key/name/实例使用显式 SpEL 或属性；`version` 从参数上下文求值，`versionExtractor` 按 bean 名调用 `VersionExtractor` 并作用于业务结果，二者互斥。无版本或版本0走普通最终一致；正 dataVersion 进入 envelope，Lua 拒绝旧数据版本，tombstone保留版本下限。结果类型、serializer、key encoder仍由缓存引擎显式确定。

**ER-324 验收注记：** 真实 Redis 合同补在途 loader 与新写并发、无 Pub/Sub 的直写丢通知、reconciler 恢复、版本损坏/过期/Redis kill 和 staleIfError。reconciler 用观察到的 minimumVersion 使旧本地值不能遮蔽远端新版本；不以 Redis 删除或延迟二次删除伪装强一致。

**ER-322 实现注记：** 版本写入故障必须保留明确异常，不能把失败包装成成功；远端 envelope 可过期而 currentVersion 继续保留，后续 loader 只能在新版本上重建。`staleIfError` 只有与 `allowStale` 同时开启且未超过窗口时才返回本地旧值，并在 `CacheGetResult.error` 暴露故障；默认仍失败关闭。专项真实 Redis/Toxiproxy 测试覆盖非数值版本、Redis kill、值/NULL 过期和 reconciler 恢复，告警由核心命令失败指标与应用错误观察共同承担。

```java
@EasyCacheable(name = "user", key = "#id", mode = CacheConsistencyMode.VERSIONED,
        version = "#result.version", localTtl = "30s", remoteTtl = "300s")
public User getUser(Long id) { ... }
```

**优缺点：** 读性能与一致性取得工程上实用的平衡（最终一致），**不适合强一致场景**。读取注解的 `version` SpEL 与写侧 `MutationVersionProvider` 必须指向同一单调数据源版本；未提供版本时只运行普通模式。Pub/Sub 至多一次，本地短 TTL 只能限制而不能消除陈旧窗口；数据库与 Redis 无法跨系统原子提交，严格业务一致性仍需 outbox、对账或资源侧并发控制。

---

## 12. 可观测性设计

| 能力 | 实现知识点 | 开销与权衡 |
|---|---|---|
| 健康检查 | 每实例独立状态 `UNKNOWN/UP/DEGRADED/DOWN` 与 `critical`（`easy.redis.critical` / `easy.redis.instances.<name>.critical` 配置，默认 `true`——Redis 宕机默认拉低 readiness，显式 `critical=false` 才豁免该实例）；`easyRedis` 是自定义 critical-aware 复合 HealthContributor，内部聚合并暴露每实例 details。critical DOWN/UNKNOWN 使 readiness DOWN/503；critical DEGRADED 或任意 non-critical 故障只使总体 DEGRADED/200；全 critical UP 且无降级才 UP。启动尚未 PING 的 critical 按 DOWN。Cluster 检查必要 master/slot/拓扑，采集短超时、短缓存、单飞限并发 | 自定义 StatusAggregator 和 DEGRADED HTTP 映射显式实现，不能使用 Boot 默认“任一 DOWN 全 DOWN”聚合；readiness 与 liveness 分离，details 不泄露敏感信息 |
| 指标 | Micrometer 命令 Timer、in-flight/waiting/拒绝/结果未知、连接池、重连、慢命令 Counter；命令名/结果/实例均为有界 tag，key/异常消息绝不作为 tag。发布版本化 **meter catalog**（名称、tag、bucket、含义、兼容策略）；P99 来自显式直方图 | 客户端延迟≠Redis 服务端延迟；高分辨率 bucket 有成本，需基准测试 |
| 慢命令日志 | > 阈值输出实例/命令/耗时/key 静态模式或带密钥 HMAC，不输出完整 key/value；普通哈希不是匿名化，低熵 key 可被枚举 | 有界异步日志、采样和限频，避免故障时日志风暴 |
| 告警与处置 | 首个公开版本交付核心 Prometheus rules/runbook：不可用、slot、失败率、延迟、容量、池耗尽、重连、结果 UNKNOWN、审计失败；锁 LOST/续期失败、幂等 UNKNOWN、BF 构建失败等组件专属规则随对应组件版本交付 | 每条告警有阈值依据、影响、排查步骤与止血动作；不能只交付 Dashboard |
| 服务端观测 | 推荐 `redis_exporter` 等外部采集服务端指标，避免每个应用 Pod 重复 INFO/CLUSTER/SENTINEL；客户端指标与本框架互补 | exporter 自身权限、可用性和采集成本独立管理，不纳入业务连接池 |

**Actuator 暴露：** 示例显式配置 `management.endpoint.health.group.readiness.include=readinessState,easyRedis` 及对应 probes；Boot2/Boot3 的 `easyRedis` HealthIndicator 只在 actuator 位于 classpath 时装配（无 actuator 不报错），仅服务 readiness、永不自动加入 liveness，也不会替用户改 health group 配置。生产可将 management server 放在独立端口/管理网络，但独立端口不等于鉴权，仍由 Spring Security 限制。健康输出不包含密码、完整 URI、用户名和节点敏感地址。

---

## 13. 扩展点（SPI）设计

用户可替换的扩展点：真正全局的基础设施 Bean 使用 `@ConditionalOnMissingBean`；**实例级单例策略的内置默认不注册成会被条件注解误判的全局容器 Bean**，而由 `InstanceContext` 在缺少用户候选时提供。容器通过 `ObjectProvider` 分别收集未限定实例的全局 Bean 与 `@EasyRedisInstance("name")` 专属 Bean（该注解以 Spring `@Qualifier` 为元注解，Boot2/Boot3 使用相同语义），专属优先、全局兜底；同层多个单例候选或实例名不存在均启动失败。集合型 SPI 收集全部并按实例过滤、`@Order` 排序，增加一个实例专属 Bean 不得抑制全局默认或其他实例扩展：

1. `EasyRedisSerializer` —— 自定义序列化；
2. `ConnectionFactoryCustomizer` —— 在首次建连前定制公开 `EasyRedisConnectionFactory` 生命周期/超时行为；当前接口不暴露原生 Lettuce client 或 SSL/DNS 建造器，不能把自定义 SSL、DNS 作为已交付用法；
3. `KeyPrefixStrategy` —— 前缀生成策略（如按租户动态前缀）；
4. `SlowCommandListener` —— 慢命令自定义处理（接告警系统）；
5. `LockFailureHandler` / `RateLimitRejectHandler` —— 组件拒绝时的行为（抛异常/返回默认值/降级）；任何 Handler 都不得把"未获得锁"改成"已持锁成功"，限流降级必须受显式 fail-open/fail-closed 策略约束；
6. `VersionExtractor` / `MutationVersionProvider` —— 读取侧与写侧提供同一数据源的单调版本，覆盖更新、删除、空值和重建；语义不一致时拒绝启用 versioned 模式；
7. `CacheReconciler` / `IdempotencyReconciler` —— 版本失效、结果未知等异常路径的对账接口，默认记录并告警，不擅自删除业务数据；
8. `MeterRegistry` / `ObservationRegistry` / `AuditEventSink` / `LockStateListener` / `RateLimitEventListener` —— 可观测性、锁状态与限流拒绝/失败/fail-open/时钟回拨通知扩展；审计 Sink 失败时管理操作按策略 fail-closed。`RateLimitSettings` 提供实例级窗口容量与状态保留护栏。

设计原则：**扩展点数量克制**，每个 SPI 都对应一个真实用户故事，不为"看起来可扩展"而抽象。`EasyRedisClient` 与 Ops 是调用 API，不鼓励用户自行实现；1.x 新增能力优先通过独立子接口/default 方法演进，并用 Revapi 做二进制兼容门禁。

---

## 14. 企业级能力设计

本章定义"大型企业级"的具体内涵：**高可用容错、安全合规、动态配置与多环境、数据治理、性能与容量、企业交付**。这些不是附加功能，而是贯穿所有模块的横切要求。

### 14.1 高可用与容错

| 能力 | 实现思路（知识点） | 权衡 |
|---|---|---|
| **命令重试矩阵** | 默认**不重试**。读取可显式开启有限重试；写操作只有能证明"发送前失败"，或调用方对**专门支持服务端去重记录的写 API**提供稳定 token 时才允许按策略重试；普通 INCR/LPUSH 等仅传 token 也不会自动变为幂等。`SET NX/PX`、带 TTL 写、Lua、Pipeline、多 key 拆分默认全部不重试，因为最终状态幂等不等于返回结果/副作用可重放；所有尝试共用一个总 deadline 和指数退避 | Lettuce 超时时命令可能已执行；DEL 重试计数可能不同，锁租约到期后 SET NX 甚至可能再次成功。必须区分发送前失败与结果未知，不能仅按命令名自动重试 |
| **自动重连与重连风暴防护** | Lettuce 内置重连，配置指数退避 + 抖动（jitter），上限封顶；故障期间命令快速失败而非无限堆积等待 | 上万个实例同时重连会压垮刚恢复的 Redis，退避+抖动是防止"自愈变自杀"的标准手段 |
| **超时分级** | 连接超时 / 普通命令超时 / 阻塞命令超时 / 健康检查超时独立配置，不用一个 timeout 打天下 | 阻塞命令（BLPOP 30s）若共用命令超时 3s 会全部误杀 |
| **熔断与降级** | 提供 `RedisFallbackHandler` SPI：Redis 不可用时按业务声明返回默认值/空/本地缓存兜底；可选集成 Resilience4j 熔断器（独立模块，不强制依赖）；多级缓存天然降级：Redis 故障时 Caffeine 层继续服务至本地 TTL 到期 | 降级返回值是业务决策，框架只给钩子不给默认——静默返回 null 可能把"缓存故障"变成"数据库雪崩"，文档必须给出正确姿势 |
| **优雅停机** | core 通过 admission token 区分顶层工作与其内部 Redis 命令：Web 摘流量后关闭新顶层工作/订阅入队，已接纳 token 的内部命令、看门狗、解锁、幂等提交仍可使用旧/当前 client；无 token 的新外部命令快速失败。按配置预算 drain Web 回调、监听队列、普通/阻塞命令和持锁业务，预算需与 `terminationGracePeriodSeconds` 协调，**不固定承诺 5s 足够**；超时把未结束锁标 LOST 并通知，再停看门狗/关闭资源。锁释放仍走 token Lua，不能直接 DEL | SmartLifecycle 仅调用 core `stopAccepting/drain/close`；监听未开始任务明确执行或丢弃并记录数。EventLoop/ClientResources 引用归零才关闭，用户资源不擅自关闭 |
| **恢复目标与故障矩阵** | 对 Standalone（进程/磁盘）、Sentinel（主故障、quorum 丢失）、Cluster（主/多主故障、多数派丢失、slot 未覆盖）、Master-Replica（主故障、复制 lag）定义探测、恢复动作、预期 RTO/RPO 边界和 runbook；只交付实测区间，不编造固定恢复秒数 | 异步复制可能丢数据；Sentinel/Cluster 需要法定多数；Master-Replica 不自动选主。边界外行为是 DEGRADED/DOWN，而非假装可服务 |
| **Pub/Sub 回调线程隔离** | 订阅消息从 Netty IO 线程**投递到独立业务线程池**（有界队列 + 拒绝策略可观测），业务慢处理不阻塞 IO | Lettuce 默认在 IO 线程回调，用户回调里写慢逻辑会拖垮全部连接——封装层必须兜底 |

**Admission/WorkScope 生命周期：** token 是进程内准入与引用计数句柄，不是分布式安全凭据。普通公开 API 在无 ambient scope 时加入 client 级内部隐式 scope，同步命令通过 `execute` 逐命令登记/释放引用，异步命令显式 capture/release `WorkToken`，client close 先关闭该隐式 scope 再 `stopAccepting/drain`，避免每条命令创建 root scope；显式 `EasyRedisWorkScope` 仍创建独立 root，有 ambient scope 则加入当前工作。Web 拦截器、组件 AOP、监听容器和程序化 `EasyRedisWorkScope` 可建立覆盖整个请求/业务的 root。异步任务通过 `WorkToken token = scope.capture()` 显式增加引用并在 `finally close`，禁止 InheritableThreadLocal 隐式传播。LockHandle、看门狗、事务 afterCommit/afterCompletion、Pipeline/SCAN、阻塞调用和已入队监听任务都持有 capture 后的 token，内部 Redis 命令在 `CommandContext` 中携带它，因此脱离原线程后仍可识别为已接纳工作。`stopAccepting` 只关闭新 root，已持 token 工作可继续；drain 等引用归零，超时统一失效 token，后续内部命令失败并把相关锁标 LOST。Spring 适配由 `EasyRedisShutdownCoordinator` 与 Web graceful shutdown 明确排序：先停止 Web/调度器/监听入口，再 stopAccepting/drain；SmartLifecycle 只是无 Web 或兜底壳。Boot2/Boot3 的客户端 `SmartLifecycle` phase 取 `WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE - 1024`（Boot 2.7 该值为 `Integer.MAX_VALUE`，Boot 3.x 为 `Integer.MAX_VALUE - 1024`；Spring 按 phase 降序停机），保证 Web 优雅停机处理完在途请求后才关闭 Redis 客户端；关闭经 `EasyRedisShutdownCoordinator`（STOP_ACCEPTING→DRAIN→RELEASE），有界超时（drain 预算 + 余量），超时不阻塞容器关闭且 FactoryBean destroy 与 lifecycle stop 幂等。框架无法自动停止用户任意 scheduler，部署 runbook 必须注册这些入口的停止器。

**热路径实现注记：** `WorkScopeManager` 只有在至少一个 drain 等待者存在时才进入 monitor 并汇总引用数；释放先于等待者注册时，drain 自己先检查零引用，不能丢唤醒。Micrometer 命令 Timer 以有界 command 和 `CommandOutcome` 建立二级缓存，热路径不得重复拼接 tag key 或创建 mapping lambda，首次注册仍保留全部 instance/command/outcome 与 histogram。默认 `maxAttempts=1` 不初始化不会使用的重试 deadline/backoff；启用多次 attempt 时仍从第一次 attempt 前计算同一总 deadline，失败分类、RESULT_UNKNOWN 和 interrupt 语义不变。默认 direct resilience 和 no-op observation 使用其单例身份走透明快路径，不创建不会被扩展读取的 `RedisCommandContext` 或空观测生命周期；一旦配置自定义 resilience/observation，仍逐命令创建上下文并执行原有 decorate/start/openScope/error/stop 全部语义。direct resilience 与 no-op observation 同时成立时，同步执行直接进入 scope 的 Callable，不再构造外层 Supplier 和 admitted Supplier；其他组合保留原装饰顺序。这些优化不减少命令测量、不绕过 admission/drain，也不改变 5% 发布门禁。Backpressure 先用公平的零等待 `tryAcquire(0, MILLISECONDS)` 尝试获取 permit，只有确实需要等待时才注册/注销 waiting caller；in-flight、queued bytes、等待上限和超时语义不变。同步隐式 scope 通过 `EasyRedisWorkScope.execute(Callable)` 在一次引用登记中执行并释放，不再分配只使用一次的 `WorkToken`；异步任务仍显式持有 token，显式 root、失效检查、CommandContext 激活和恰好一次 release 均保持原契约。

**RC7 性能修复设计（2026-12-27）：** RC7 正式配对中 sync/64B 已通过，但 sync/4KiB 吞吐/P50 为 7.173%/8.928%，async/64B 为 21.277%/30.297%，async/4KiB 为 16.174%/19.503%，必须递增候选而不能重跑挑选结果。direct async 在执行器分支前不得创建无用 Supplier；String 等简单值转换并入执行器唯一的异步完成回调，不再额外串接只为 `Void` 或反序列化服务的 `thenApply`。返回给业务的 future 仍与被派遣的 Lettuce command 独立，调用方取消或强制完成不得提前释放 permit/token。指标与慢日志增加纳秒热路径，Micrometer 直接记录纳秒，只有自定义 metrics 或达到慢日志阈值的路径需要旧 Duration API 时才转换；观测上下文、成功/失败/UNKNOWN 分类、mapper 异常、恰好一次释放及自定义 resilience 装饰顺序保持不变。该设计不代表 RC8 已通过，仍须完整正式矩阵验证。

**ER-531 企业级热路径复核设计（2026-12-29）：** PR #14 的正式性能 run `52457916199` 证明 ER-530 尚未达到发布门禁：sync/64B 吞吐/P50 开销为 5.927%/14.385%，且 sync 四轮吞吐开销为 5.927%/6.679%/2.515%/0.967%，async/64B 与 async/4KiB 也存在跨轮稳定开销；不得通过重跑挑绿、关闭内部命令超时或调整 raw/easy 配对、选轮和 5% 阈值处理。本次及既有 ER-520/ER-530、同步/异步热路径均按同一企业级标准复核，已合入不代表豁免：公开 API/二进制兼容、超时与取消、并发 close、嵌套 scope、drain/失效、恰好一次释放及自定义 observation/resilience/retry 语义必须有代码和测试证据；发现旧缺陷应独立修正，不用新优化掩盖。实施顺序固定为回溯复核、改前 JMH、分组最小修复、并发/功能回归、正式性能验证；无明确收益或无法证明语义等价的优化不保留。第一组候选仅包含默认 `maxAttempts=1` 的直接 attempt（复用原 RESULT_UNKNOWN 转换）、以可空 `WorkToken` 替代 `capture()::close` 方法引用，以及收敛在执行器内部边界的 no-op observation 快路径；回溯同时发现异步 `admit()` 成功后 backpressure acquire 失败会泄漏新捕获的 scope 引用，必须在观察记录和异常 future 返回前释放该引用，ambient 无自有引用时仍不得释放调用方 token；dispatch 阶段的 `RuntimeException` 与 `Error` 也必须在完成异常 future 前释放本命令持有的 permit/token，不能因错误类型不同泄漏容量。ER-530 wheel 到期回调还曾直接在单 timer 线程运行，违背 EventExecutorGroup 的调度边界；到期任务现在回派创建 Future 时选定的 EventExecutor，timer 只扫描/派发，dispatch rejection 使 Future 失败，并用线程名和 shutdown 后拒绝测试固定零 timer-thread command 语义。同步仍经 `EasyRedisWorkScope.execute(Callable)`，异步业务 future 与 Lettuce command 保持独立，真实 completion 前不得释放引用/permit。`AtomicIntegerFieldUpdater` 替代 token 内 `AtomicBoolean` 仅是独立候选，只有分配证据和并发压力验证支持时才保留。性能 workflow 必须覆盖全部 `easy-redis-core/src/main/java/**`，避免修改 scope/backpressure/retry/metrics 等热路径依赖时绕过正式门禁。临时 JMH 只用于改前后分组归因，发布结论仍只接受绑定精确提交的正式四场景吞吐与 P50 全部 `<5%`。

**ER-531 本地分组证据（非正式门禁）：** 同一 JDK17、256MB G1、3×2s warmup/5×3s measurement 与 GCProfiler 下，基线 sync no-op/Micrometer 为 125.522/150.955 ns/op、136/88 B/op，async no-op/Micrometer 为 125.432/149.857 ns/op、192/192 B/op。单 attempt 两次 sync no-op 为 125.376/124.516 ns/op、均 88 B/op，因此保留其分配收益但不宣称延迟提升。异步 WorkToken/no-op observation 组首轮为 async no-op 115.186 ns/op、176 B/op，Micrometer 144.310 ns/op、176 B/op。独立 token 字段更新器候选两轮分别为 async no-op 113.117/113.818 ns/op、均 160 B/op，async Micrometer 135.691/127.991 ns/op、均 104 B/op，sync no-op 117.261/120.815 ns/op、均 88 B/op；配合 16 线程并发 close 恰好一次释放测试，保留该候选。分配差异和置信区间必须随原始 JSON 解读，不能把 JMH 局部改善换算成正式吞吐/P50 通过。修复验证包含调度器 command 线程与 dispatch rejection 红测、异步 admission/dispatch 资源释放红测，以及 Retry、WorkScope、Backpressure 和自定义 observation 回归。

### 14.2 安全

| 能力 | 实现思路 | 权衡 |
|---|---|---|
| **ACL 支持** | 配置项支持 `username` + `password`（Redis 6+ ACL），最小权限账号接入 | 兼容 Redis 5（仅 password），文档给出版本差异说明 |
| **TLS 加密传输** | 当前通过 RedisURI 提供 `tls.enabled` 与默认开启的 `tls.verify-peer`，信任材料由运行 JVM 提供；keystore/truststore 配置字段保留但尚未接线，公共 customizer 不暴露原生 Lettuce client。最低 TLS 版本、CA/PEM、mTLS 与证书轮换仍是后续安全设计目标，不得作为现有能力或已验收项 | 加密有 CPU 开销；跨机房/跨云必须启用并验证 JVM 信任链，关闭验证只能显式用于受控测试 |
| **凭据保护** | 密码在任何日志/异常信息/Actuator 端点中脱敏；文档指引与 Jasypt、Nacos 加密配置、Vault 等凭据方案集成（不绑定具体实现） | starter 不自研加密，凭据管理是配置中心/KMS 的职责 |
| **危险命令管控** | `FLUSHALL/FLUSHDB/CONFIG/DEBUG/SHUTDOWN/KEYS` 不进入业务 API；如确需运维操作，走独立 `EasyRedisAdminClient`，且 `easy.redis.admin.enabled` 默认 `false` | 误调用清库是 Redis 最恶性事故之一；管理面与业务面物理隔离，比"文档警告"有效 |
| **审计日志** | 管理操作先同步持久化 INTENT，失败则禁止执行；完成后写 OUTCOME，OUTCOME 失败保留 INTENT、将管理结果标 UNKNOWN 并告警对账，不能假装回滚已执行的管理动作。`AuditEventSink` 可提供本地 append-only 缓冲后异步转发 SIEM；业务审计默认关闭 | KMS/SIEM 为扩展点，不自建全局审计平台；审计可用性与管理面可用性存在明确权衡 |
| **反序列化安全** | 见 §9：Jackson 多态白名单默认收紧 | 反序列化漏洞是 Java 缓存组件的高发 CVE 区 |

### 14.3 动态配置与多环境

- **运行时可调参数热更新**：仅白名单参数允许热更新。通过独立 `EasyRedisRefreshPort` 从当前 Environment/配置中心**重新读取并完整绑定、构造不可变候选配置、交叉校验、diff** 后原子发布；校验/生成资源失败保留旧配置并发布失败事件，不把半份变更推给运行实例。命令超时、慢命令采样与阈值、池参数和共享 `ClientResources` 参数可在不重建 Redis client/连接的边界内更新（v0.2）；key 前缀、序列化器、部署模式、降级策略等禁止热改。部分 Lettuce 客户端参数只能在重建时生效，不得标成热更新；
- **连接级变更平滑重建**：节点地址、密码轮换等必须重建 client 的变更，每个对外 `EasyRedisClient` 是生命周期稳定的**路由门面**，内部按 generation 切换真实 client；Ops 同样只做路由，每次操作取得当前 generation，并以引用计数 drain 旧 generation。新 client 通过拓扑、读写就绪和组件所需 `noeviction` 校验后再接流量，密码轮换依赖服务端新旧凭据重叠窗口。普通命令切新 client；正在执行的 Pipeline/SCAN/阻塞调用固定旧 generation 直至结束。复合 SCAN 游标携带 generation 标识与对应引用，并设置空闲过期和绝对过期；旧 client 到达最大保留时间时显式使未完游标失效、要求重新 SCAN，绝不静默切到新 generation。旧锁保留原代 admission 以识别失效所有权，后续获取走当前 client；旧 generation 必须有最大保留时间，超期将未结束锁标记 LOST 并按租约语义处理，不能为等待一个业务任务永久保留旧连接与旧凭据。Pub/Sub 重建订阅期间仍可能丢消息。不能安全迁移的操作必须明确失败/重建，不能承诺绝对"业务无感知"或网络故障下零失败（v0.3）；
**ER-330 实现注记：** `GenerationRoutingClient` 是稳定 `EasyRedisClient` 门面，内部由 `GenerationManager` 管理直接注入的新 client。每次命令获取当前 generation lease；CompletionStage 到完成、AutoCloseable 资源到 close 才释放。发布前 `GenerationReadiness.requireUp()` 做健康/拓扑检查；旧代在引用归零或有界 maxRetention 时关闭，超出旧代保留预算的调用失败而不是永久使用旧凭据。真实 generation 不替换原 client 内部的密钥或节点配置，调用方需先构造并验证新 client。

**ER-334 实现注记：** Boot 2/3 动态配置重建通过 `easy.redis.refresh.generation-enabled` 显式启用稳定路由。候选通过 readiness 后以原子 publish 切换到新代；后续参与方失败用上一份完整不可变配置建立回滚代，失败候选不会泄漏连接。每个物理代连同自己的 LettuceConnectionFactory 在 lease drain/超时后关闭；旧 facade 身份保持不变。默认关闭以保留单 client 重建行为。真实验收同时检查刷新代次、故障时保留当前代、retiring/lease 归零以及容器关闭后的线程基线。Pub/Sub 重订阅失败会关闭本次候选并保留可重试的订阅，业务通过失败计数和 publish subscriber 数识别中断，不能把重订阅 timer 当作零丢失承诺。

**ER-514 实现边界：** 当前 Boot refresh 统一入口先由 `HotUpdatePolicy` default-deny 比较完整候选图，`credentials.password` 不在白名单，因此即使开启 `generation-enabled`，密码变更也在调用任何 refresher 或建立候选 client 之前以 `EasyRedisConfigurationException` 拒绝；底层 generation 路由能力不能被描述成已经接通的热密码轮换。当前生产流程只能使用 Redis 6+ ACL 的新旧密码重叠窗口配合受控滚动重启，旧 context 退出后才撤销旧密码；Redis 5 `requirepass` 没有双密码窗口，不承诺零停机。数据节点、Sentinel 与 monitor-only 凭据分别轮换，任何旧密码撤销后的回退都必须重新签发凭据，不能假装自动恢复。

**ER-331 实现注记：** SCAN session 持有原代 lease，`CompositeScanCursor` 快照携带 client generation；旧代到期会显式失效 session，换代后用旧快照 `resume` 也直接失败，必须创建全新 SCAN，不能跨代静默续扫。长生命周期 `EasyRedisWorkScope` 在旧代退出后可重建到新代，但旧 `WorkToken.isValid()` 为 false；锁看门狗在每次 tick 检查 admission token，固定租约与自动续期模式都及时转 LOST，且只让属于已退役代的锁失败。Pub/Sub 在原订阅上重建监听并记录 `resubscribe` 与 `resubscribe.gap`；Timer 的成功样本近似本次中断窗口，失败样本只表示一次重建尝试耗时，失败时消息丢失窗口仍未结束，并在后续 generation 发布时重试，不能当成精确丢消息时长。generation 的 lease 回调、订阅重建和物理 client close 均在 manager 同步锁外执行；maxRetention 到期即触发退出，不等待永久任务主动结束；外部关闭或订阅重建自身仍需受 client 的调用超时约束。退役/到期/订阅重建指标见《指标目录》v4，标签仅使用固定 outcome/resource 值。

- **多环境隔离**：`key-prefix` 按环境区分（`myapp:prod:` / `myapp:staging:`），配合 Spring profile 配置示例；
- **多租户**：`KeyPrefixStrategy` SPI 按租户上下文（如 `TenantContext`）动态生成前缀，文档提供完整示例；不同租户强隔离场景建议直接走多实例（物理隔离 > 逻辑隔离）。

**ER-333 实现注记：** Boot 2/Boot 3 工厂通过 `InstanceSpiResolver` 为每个命名实例解析动态 `KeyPrefixStrategy`，没有 SPI bean 时才回退固定 `key-prefix`；client bean definition 同步注册 `@EasyRedisInstance` qualifier 元数据，构造器/字段注入与实例级 SPI 使用同一名称契约。`examples/multi-tenant` 提供固定 alpha/beta catalog、H2 独立表、共享 client 动态 namespace 和 `instance-isolated` 固定前缀命名 client 两种模式；异步任务显式捕获并恢复租户，线程池有界，不安装隐式继承。真实 Redis IT 检查带租户前缀的物理 key、隔离和 TTL。前缀只防误写，不是授权、ACL 或跨服务端隔离边界，切换模式需要重启 client。

### 14.4 数据治理与进阶观测

- **热 key 探测**：客户端有界采样 + TopN，输出 key 静态模式或带密钥 HMAC（普通哈希不是匿名化）及实例/namespace 聚合指标，key 不作为 metric tag；提供本地缓存/拆 key runbook（v0.3）；

**ER-332 实现注记：** 默认关闭；开启后在同步、异步、多 key 的统一 key 编码入口按 key 访问尝试采样。只有被选中的调用额外解析带动态 namespace 的物理 key 并计算 HMAC-SHA-256，原始 key 仅存在于调用栈，检测器只保留 64 位十六进制 HMAC；观测 epoch 先于 bucket 锁读取，时钟跨边界后仍保留窗口内已采样事件，过期事件不得覆盖较新的 bucket。固定十个时间桶构成滑动窗口，每桶独立限制不同 HMAC 数，满桶仅拒绝新身份并累计 dropped，快照聚合后取 TopN，不启动后台线程。`HotKeyView` 暴露窗口快照和累计计数，实例级指标见《指标目录》v5，HMAC/key 均不是 metric tag；估算次数是采样推断而非精确 QPS。关闭开关、吞吐与分配测量使用 `HotKeyDetectorBenchmark` 的显式 opt-in 入口，治理动作见观测 runbook；本地缓存会放宽一致性，拆 key 可能改变 Cluster slot、事务和 Lua 原子性，不能直接承诺无感切换。
- **BigKey 治理**：写入侧大 value 警告（§10）+ 采样 `MEMORY USAGE` 报表指引；
- **链路追踪**：Boot 3 基于 Micrometer Observation API 产出命令级 span（operation + db.system=redis，**key 不进 span attribute**，防高基数与敏感泄露；错误信号只导出异常类型名，原异常消息与原因链不进入 Observation/span tag，业务调用仍收到原始异常）；Boot 2 提供 Brave 兼容适配（v0.2）；
- **告警对接**：文档附 Prometheus 告警规则样例——连接失败率、慢命令速率、池耗尽、重连次数突增。

### 14.5 内置监控控制台（Druid 风格，独立可选模块）

**定位：** 为没有 Prometheus/Grafana 体系的团队提供开箱即用的只读监控页；同时提供 Grafana 模板。控制台展示**当前进程 + 单进程采集的服务端视图**，页头明确 `application/instance/pod/scrapeTime`，不能将本地指标冒充全应用聚合。生产跨副本聚合依赖 Prometheus/服务端 exporter。

**模块与装配：**
- 独立 `easy-redis-monitor` 模块，用户显式引入才存在，Boot Starter 不传递该模块；`@ConditionalOnWebApplication` + `easy.redis.monitor.enabled`（**默认 false**）双重开关；
- 内嵌静态单页 + 只读 REST API（`/easy-redis/monitor/**`），不引入前端构建链，不强制未启用监控的用户添加 Web 依赖。

**页面内容：**

| 视图 | 内容 | 数据来源 |
|---|---|---|
| 总览 | 当前进程各命名实例 QPS/直方图分位数/命中率，以及本进程采集的服务端节点视图；分位数不做跨进程/跨节点算术平均 | 本地 Micrometer + INFO，明确来源标签 |
| 节点列表 | 每个节点的 role、内存 used/max、碎片率、keys/expires、connected_clients、ops/sec、CPU、uptime、持久化状态、复制偏移与 lag | 逐节点 `INFO` |
| Cluster 视图 | 节点拓扑、slot 分布、主从关系、failover 状态 | `CLUSTER NODES` / `CLUSTER INFO` |
| Sentinel 视图 | master、哨兵节点、quorum、主观/客观下线状态 | `SENTINEL` 命令族 |
| 客户端侧 | 各实例连接池占用、命令耗时 TopN、慢命令、热 key、BigKey 警告 | §12/§14.4 客户端统计 |
| 趋势图 | 最近 N 分钟内存驻留采样（默认 30 分钟），长时间趋势引导 Prometheus | 本地环形缓冲 |

**采集实现（知识点）：** 定时异步解析 INFO 分节与必要拓扑命令，短超时、单飞、全局采集并发上限和拓扑 leader election/单采集者；多副本不能各自全量 INFO 压测集群。监控账号只授 INFO、PING 及**只读 CLUSTER/SENTINEL 子命令**，明确拒绝 FAILOVER/RESET 等管理动作；独立采集连接与业务池隔离。

**安全红线（Druid 的历史教训）：**
- 默认关闭；开启必须有 Spring Security 角色映射，并通过 `easy.redis.monitor.required-role` 显式配置角色（如 `EASY_REDIS_MONITOR_READ`）；角色为空或 Web/Security 必需类缺失则启动失败，不能仅依赖“配过账号密码”；
- **只读**：不提供任意命令执行/在线控制台/写操作，不展示密码、ACL、完整配置等敏感项；
- 文档明示：仅内网/管理网络暴露，禁止直接暴露公网。

已落地（ER-400）：两个 Starter 均不传递 `easy-redis-monitor`；默认关闭且监控模块缺席时退避。启用后缺少 Web/Security 必需类或未显式配置角色会启动失败。

ER-401 采集模型：复用 core 的不可变连接配置类型，但要求调用方提供独立的带用户名 ACL 凭据，绝不回退业务账号。每个逻辑实例拥有独立 `ClientResources` / `RedisClient` / 连接；Standalone 使用 PING + INFO，Cluster 从普通数据节点直连读取 CLUSTER INFO/NODES，Sentinel 仅执行固定的 masters/master/replicas/sentinels 白名单。INFO、拓扑和 Sentinel 字段经过 typed allow-list，原始 INFO 和异常消息不进入快照。每个拓扑只有一个采集任务，全局 worker/信号量限制实际并发；排队等待也计入超时，超时只发布 stale 快照，许可在 worker 真正退出后才释放。`critical=false` 默认保留旧值并后台重试；`critical=true` 仅将首次采集失败转化为监控启动失败，不改变业务 client。关闭顺序为调度器、worker、连接、client、独立 resources，均有界。

ER-402 客户端趋势：Boot 适配层把逻辑实例的 Micrometer `MeterRegistry` 和 `HotKeyView` 显式交给 monitor，不扫描全局 Bean 或新建业务指标。只读取 `easyredis.*` 且 instance 匹配的 Counter/FunctionCounter/Gauge/Timer，标签只保留 instance/command/outcome/resource 白名单；慢命令使用既有 `easyredis.command.slow` 和 command duration，热 key TopN 只保留带密钥 HMAC，不转成时间序列标签。当前 BigKey 只有策略告警/拒绝和一般命令结果指标，没有独立 BigKey Counter，控制台不得伪造专属计数；如需新增须先扩展指标目录。趋势是单进程、单实例的有界环形缓冲，默认保留最近30分钟，series 和总点数都有硬上限；Counter/Timer 使用相邻样本 delta，重启或重置显式标记 reset，不跨进程平均分位数。

ER-403 只读控制台：Boot 2/3 仅在显式开启且 MVC、Security、`HttpSecurity` 实际存在时创建专用高优先级过滤器链；API、HTML 和静态资源统一要求 `required-role`，使用 HTTP Basic、无会话和 `default-src 'self'` CSP。REST 只暴露 sanitized 总览、节点、Cluster/Sentinel、客户端和本地趋势，不提供任意命令或写入口；未知实例和无当前采集数据返回404。SPA 是 monitor 模块内的自包含 HTML/JS/CSS，无 CDN 或构建链，动态文本只以 `textContent` 写入，明确标识 `PROCESS_INSTANCE` 与采集时间；热 key HMAC 可以展示，但不用于时间序列标签。

ER-404 观测语义：本地 SPA 与 Grafana 都以 meter catalog 为唯一指标/标签来源，但 SPA 展示单进程有界样本和 delta/reset，Grafana 使用 Prometheus rate、increase 与 histogram_quantile，不能把两条曲线当成同一聚合。服务端 INFO/Cluster/Sentinel DTO 不伪装成另一套 Prometheus meter。`scripts/verify-dashboard.js` 同时校验 v5 Timer/Counter/FunctionCounter/Gauge 导出、28个目录指标、面板与告警引用的名称/标签、PromQL样本、查询面板 runbook 链接以及每条告警的真实 runbook 锚点；热 key HMAC 仍只通过本地 API 输出。

**优缺点：** 优点是零外部依赖、排障与演示体验好、对中小团队吸引力强；缺点是前端与安全维护成本长期存在、与 Grafana 能力部分重叠、本地趋势存储有限。因此**后置到 v0.4**，先用 Grafana 模板（v0.2，低成本）验证指标价值，再做控制台。

### ER-533：同步有界等待与异步协议超时职责分离（2026-12-29，已确认企业级实施）

- 正式证据：RC13 `52483348634` 的 sync/64B 吞吐/P50 开销为 **5.898% / 13.218%**，四轮吞吐开销为 15.216%、5.898%、5.142%、1.468%；candidate result 未执行。PR #14 与 RC12 虽已通过，但 raw 基线从约 6481 ops/s、150μs P50 提升到约 15009 ops/s、47–67μs P50 后，固定同步成本重新越界。不能提高 5% 阈值或挑选性能重跑。
- Lettuce 6.1.10 的 `FutureSyncInvocationHandler` 已通过 `Futures.awaitOrCancel` 对同步 facade 做有界等待，超时会取消命令并抛出 `RedisCommandTimeoutException`；同时 `CommandExpiryWriter` 又为同一命令创建 scheduled future 并在完成时取消。Lettuce 7.8 的 timer 实现不同，但仍存在同一协议超时职责。
- 选定设计：内部 `TimeoutOptions.TimeoutSource` 仅在内建同步 facade 的 dispatch 区间返回 `-1`。6.1/7.8 的 expiry writer 因此不创建额外调度，而同步 proxy 对 `-1` 回退到连接超时并继续执行有界等待/取消。异步 dispatch 返回当前 command timeout 的纳秒值，保留协议超时，即调用方放弃 future 后命令仍有界。
- 同步标记必须只覆盖内建同步调用，支持嵌套恢复并在正常、异常、重试路径 `finally` 清理；不得传播到异步线程。factory 创建和 `updateCommandTimeout` 必须安装同一 source，保证动态更新不偷偷退回固定双重超时。健康检查、拓扑、校验及其他异步调用不得被同步标记影响。
- 不采用全局关闭 TimeoutOptions（会让异步/健康命令失去协议上界），不采用同步失败自动重试来代替 Lettuce 同步等待（会改变 RESULT_UNKNOWN 与重试矩阵），不删除 admission/permit/observation。实现类仅作内部实现，不增加受支持的公共业务 API。
- 实现前验收设计：先证明同步 marker 下 6.1/7.8 不创建 expiry schedule，异步仍创建；验证同步超时异常/取消、异步 abandonment 超时、线程复用无泄漏、嵌套/异常恢复和动态 timeout 更新。现有 RESULT_UNKNOWN、retry、backpressure、observation、shutdown 和双 Lettuce 兼容矩阵必须保持通过。
- 本地 JMH 仅作分组依据；合入前仍须 PR quality/兼容/安全与正式四场景全部 `<5%`，随后创建新 RC。旧 RC12 tag 与 RC13 失败 run 永不移动或改写。
- 实现后本地证据：JDK 17 `mvn -Pquality -pl easy-redis-core -am clean verify` 通过，core **482 tests、0 failure/error/skip**，格式、Checkstyle 和依赖分析均通过；真实 Redis/Toxiproxy 同步与新增异步协议超时共 2 项通过。`scripts/verify-lettuce-compatibility.sh all` 通过：6.1.10/Netty 4.1.137 与 7.8.0/Netty 4.2.20 各 7 个真实四模式/故障套件、各 81 tests、0 failure/error/skip。临时 raw/sync-aware 直接诊断仍有大幅波动，因此不据此声称吞吐已达标，正式性能结果另行记录。

### ER-534：异步命令完成状态合并（2026-12-29，已确认单变量候选实施）

- 正式证据：PR #16 run `52492748002` 证明 ER-533 的 sync/64B 已降至 **1.678% / 1.534%**，但 async/64B 仍为 **5.701% / 6.162%**，因此未合入、未创建 RC14。async/64B 四轮吞吐开销为 6.862%、3.634%、5.701%、4.869%，upper-median 选择 round 3；不能将其中较低轮次当成通过。
- 当前异步路径同时分配独立业务 `CompletableFuture` 和一个捕获 operation、mapper、permit、token、observation、start time 等状态的 `BiConsumer` lambda，再由 `stage.whenComplete` 创建内部 dependent stage。外部基准自身还有一次 `whenComplete`，因此不能把全部差值归因于 core。
- 候选只合并 core 自己创建的“业务 future + 捕获完成 lambda”：使用 executor 内部私有的 `AsyncCommandCompletion<T,R> extends CompletableFuture<R> implements BiConsumer<T,Throwable>`，仍保留独立业务 future、唯一 source completion 回调、mapper 同事务边界和恰好一次 permit/token 释放。调用方 cancel 业务 future 不得取消 Lettuce command 或提前释放资源；dispatch/admission/mapper/observation 失败路径保持现有语义。
- 不合并 source stage 与业务 future，不增加第二个 completion 回调，不删除异步协议超时、backpressure、scope、metrics 或慢命令记录，不改变公开 API。先单独测量该候选；若收益不足，撤回或另开可审计候选，不把 Permit updater、调度器重写等多个变量捆绑进同一性能结论。
- 验收须覆盖 caller cancellation、source failure、mapper failure、dispatch `Error`、admission failure、并发释放、自定义/no-op observation，并用现有 async JMH 做改前/改后两轮分配与延迟复测；本地结果不替代正式四场景门禁。
- 单变量实现已保留：`BackpressureRecoveryTests`、`LettuceCommandExecutorObservationTests`、`WorkScopeManagerTests`、`LettuceCommandExecutorResilienceTests` 共 29 项通过，并显式断言业务 future 与 source 不同、caller cancel 不取消 source。两轮 JMH 的 baseline/candidate 为：asyncMicrometer `154.822ns/160B → 142.716ns/136B`、`153.579ns/160B → 152.933ns/136B`；asyncNoop `115.285ns/160B → 112.287ns/136B`、`117.258ns/160B → 114.402ns/136B`；raw 保持约 3.1ns/24B。两轮分配均稳定减少 24B，延迟收益不作为正式门禁结论。

### ER-535：带前缀 ASCII 键单次编码（2026-12-29，已确认单变量候选实施）

- 正式证据：RC14 run `52507390575` 的 async/64B 为 **5.723% / 5.943%**，四轮吞吐开销依次为 7.096%、5.456%、5.282%、5.723%，仍全部超过 5%；原始工件为 artifact `18138979753`、SHA-256 `a9cba107d8f6d1541cdf7b10caf8554e18f8aa6f4d99f30dc483c43c32aced69`。该 run 未创建 tag 或 staging，禁止用重跑替代修复。
- JFR 本地诊断显示 `KeyCodec.encode` 栈存在明显采样分配；当前实现先拼接 `prefix + logicalKey` 创建中间字符串，再做 UTF-8 编码。raw 基准只拼接完整物理键一次，easy 路径则先创建逻辑键、再拼接物理键，因此这是封装自身可消除的固定成本，而不是 Lettuce 或 Redis 波动。
- 独立 JMH 原型在固定前缀、ASCII 逻辑键下由当前 `54.313ns/400B` 降至单数组 ASCII 快路径 `28.425ns/88B`（95% 置信半宽分别为 5.920ns、2.726ns）。该结果只用于选择候选，不宣称正式性能已通过。
- 候选只修改 `KeyCodec.encode(String)`：prefix strategy 仍在调用线程恰好解析一次；prefix 和逻辑键均为 ASCII 时直接写入一个新分配的结果数组，不创建拼接字符串；任一侧出现非 ASCII 字符时回退到原有 `(prefix + logicalKey).getBytes(UTF_8)`，完整保留 Unicode、畸形代理项替换和动态前缀语义。公开 API、空键校验、channel/pattern 编码、异步完成与 timeout/backpressure/scope/metrics 均不变。
- 验收须覆盖空/固定/动态前缀、纯 ASCII、中文/emoji、孤立高低代理项及混合前缀/键的逐字节等价，并确认每次返回独立数组；随后运行 core quality、Lettuce 双版本回归、PR 全部门禁和正式四场景。只有全部门禁通过后才合入并创建 RC15；本地 JMH/JFR 和临时诊断文件不进入发布提交。
- 实现后本地证据：`KeyCodecTests` 9 项通过，覆盖上述 Unicode/畸形代理项矩阵、动态 strategy 每次恰好解析一次及返回数组独立。生产实现复测为 `28.355ns/88B`（置信半宽 1.757ns），与独立原型的 `28.273ns/88B` 一致；相对修改前的 `54.313ns/400B` 消除了中间分配，仍不替代正式四场景结论。JDK 17 `mvn -Pquality -pl easy-redis-core -am clean verify` 通过，core **483 tests、0 failure/error/skip**，格式、Checkstyle 和依赖分析均通过。`scripts/verify-lettuce-compatibility.sh all` 通过：6.1.10/Netty 4.1.137 与 7.8.0/Netty 4.2.20 各 7 个真实四模式/故障套件、各 81 tests、0 failure/error/skip。

### ER-536：内建异步调用方侧有界超时替代 Lettuce 协议级逐命令超时（2026-12-30，已确认企业级方案）

- 正式证据：RC14 run `52507390575` 的 async/64B upper-median 为 **5.723% / 5.943%**（四轮 7.096/5.456/5.282/5.723%）；PR #16 run `52492748002` 为 **5.701% / 6.162%**；RC15 run `52519769542` 的 async/64B 为 **5.98%**，且同一 run 的 sync-1/64B 以四轮 `4.78 / 11.06 / -0.81 / 7.35%`、upper-median **7.352% / 7.785%** 触发 fail-fast（`lettuce-comparison.tsv` 唯一 FAIL 项）。门禁规则（`verify-performance.sh` 阈值 5%、四轮交错、upper-median、fail-fast）按基线保持不变，不能提高阈值或挑选重跑。
- 根因实验（容器对容器 RTT ≈49μs、`--cpus=4`、同版 `redis:7.4.2-alpine`、-Xms/-Xmx 256m G1、250ms 轮转配对切片 60 轮，本机可稳定复现 sync 单轮 7%–13% 与 async ~6% 开销）：
  - 裸 Lettuce 关协议超时（`TimeoutOptions.timeoutCommands=false`）与 raw 基线吞吐差 ≈0%（噪声内）；协议超时走 easy `CommandTimeoutEventExecutorGroup` 时 slowdown 中位数 **6.69%**（p50 延迟 +4.27%）；把桶调度器精简为侵入式双向链表 + 去 RW-lock（微基准 383→220ns/op、134.7→56B/op，**-42% 时间、-58% 分配**）后端到端 slowdown 仍为 **6.44%**（与 6.69% 无差异）；
  - 探针“`TimeoutSource` 返回 5s、但调度器直接返回未调度 dummy Future”下 slowdown 仍有 **3.40%**（延迟 +2.70%），该份额来自 Lettuce 6.1.10 `CommandExpiryWriter.potentiallyExpire` 无条件给每条命令挂载 `onComplete` BiConsumer 及完成时 `cancel(false)` 回调，不在 easy 桶代码内。 Lettuce 6.1.10 `TimeoutOptions` 默认 `timeoutCommands=false`，即 raw 基线每命令不做任何超时调度与监听器挂载；
  - 同时 completion 侧 JMH 实测 permit 关闭 + token 释放 + metrics（含 histogram） + `nanoTime` 全链路仅 ≈110ns/56B，说明 ER-534/535 节省的几十 ns/24B 无法抵消 ~6.5% 的协议超时链路固定成本。
- 决策（修订 ER-533 的“异步保留协议超时”与 ER-534 的“不删除异步协议超时”，仅限内建单命令异步）：`SyncCommandTimeoutSource` 扩展为内建 dispatch 超时源（保留类名与 ER-533 同步行为），维护同步与托管异步两个独立的线程本地标记（`enterManagedAsync`/`exitManagedAsync` 恢复先前值且用 `ThreadLocal.set(Boolean.FALSE)` 代替 `remove` 避免每次新建 Entry；`getTimeout` 在任一标记为真时返回 `-1`）。`LettuceCommandExecutor.executeAsyncInternal` 用 try/finally 将 `command.apply(...)` 包在托管异步标记内——Lettuce `CommandExpiryWriter.write` 同步发生在调用线程内，标记精确覆盖。
- 边界：健康检查、拓扑、连接校验、pipeline（`LettuceRedisPipeline`）、事务（`LettuceRedisTransaction`）、用户自行使用 `StatefulRedisConnection.async()` 以及其他未标记异步调用全部不在托管异步标记内，继续走原 `TimeoutSource` 协议超时与 ER-520 组调度器。由于 Lettuce 的 `TimeoutSource` 返回 `-1` 只发生在 `command.apply` 同步区间且 easy 侧超时挂在 `executeAsyncInternal`（不依赖 `ClientResources` 是否 owned），不会出现“协议超时关掉了而 easy 超时没挂上”的双失情况；owned 与 external `ClientResources` 行为一致。
- easy 侧超时轮（`LettuceCommandExecutor` 内部私有轻量实现）：20ms tick、512 格（10.24s 轮转周期），桶内 `ArrayDeque` 直接存 `AsyncCommandCompletion` 引用，入桶只存引用、无 Promise/Node/lambda；`deadlineTick = nowTick + ceil(timeoutNanos/TICK) + 1`，保证不早于 `commandTimeout` 触发，最多晚 2 个 tick（40ms），桶内按完整 `long deadlineTick` 比较，支持任意正时长（含跨轮与亚秒级 timeout）。注册点在 `result.bind` 与 `stage.whenComplete` 之后；若命令已瞬时完成（`settled` 已置位）则跳过注册，`schedule` 在持有桶锁时进入 `entry` 监视器复查 `settled` 消除竞态（`settle` 翻转 `settled` 后再于桶锁内摘除，锁顺序无环）。
- 一次结算不变量：`settled`（volatile boolean）仅在 `synchronized(this)` 内翻转一次，只有赢得翻转的路径执行 `permit.close()`（非幂等，扣减 `queuedBytes`）、`closeAdmission`、观测 scope/error、metrics/slow 记录、`stopObservation` 与 `complete/completeExceptionally`。`accept(value, failure)` 与超时分支共用同一结算方法；超时分支以 `io.lettuce.core.RedisCommandTimeoutException`（6.1.10 与 7.8.0 共有 `String` 构造器，与 Lettuce 协议超时到达业务 future 的异常类型及 `asyncOutcome=FAILURE` 完全一致，保持 `StandaloneFaultInjectionContractIT.injectedLatencyStillExpiresAsynchronousProtocolCommand` 断言不变）异常完成业务 future，**不取消 Lettuce 底层命令**，迟到 `stage` 响应到达后 `accept` 直接早退不二次释放资源或改写业务 future。调用方提前 `cancel` 业务 future 不取消底层命令、不提前释放 permit；超时到达时仍由超时分支释放一次（不早于 commandTimeout 有界释放）。超时到期回调不在 timer 线程执行（交由公共异步线程池执行，拒绝时兜底直接执行），避免用户 continuation 阻塞全局到期扫描。
- 超时轮线程生命周期：每个 executor 一个懒启动守护线程（名为 `easy-redis-async-timeout`，daemon=true 不阻塞 JVM 退出），仅在桶内存在未决条目时运行，桶清空后 ~1 tick 内自动退出并把 worker 引用清回 `null`（退出检查与启动在同一把锁内，防漏启动），客户端关闭且无未决命令后不留存后台线程（兼容 `StandaloneFaultInjectionContractIT` 的 `easy-redis*` 资源线程归零断言）；executor `close()` 入口停止新接入时不动正在 drain 的在途超时保护，连接关闭会完成所有 `stage` 并由一次结算路径清理剩余超时项。
- 超时参数捕获：每次 dispatch 在 `bind` 时捕获当时的 `this.commandTimeout`（volatile 读一次），运行中的 `updateCommandTimeout` 影响后续命令，与 ER-533 `TimeoutSource` 实例更新语义一致。
- 验收要求：单测覆盖 `TimeoutSource` 在同步与托管异步标记及二者嵌套时返回 `-1`、非标记线程/恢复后返回 `commandTimeout` 纳秒值、`CommandExpiryWriter` 对托管异步不调度而对未标记异步调度；`executeAsync` 放弃业务 future 仍按超时失败且释放 permit/admission、迟到响应不二次释放不覆盖异常、正常完成不触发超时、`updateCommandTimeout` 热更新对后续命令生效、dispatch 抛异常后标记无泄漏、`executor.close()` 语义不变、客户端 `close()` 后超时守护线程退出。必须保持同步与异步 `ResultUnknownException`、observation、慢命令、backpressure 指标语义不回归。本地证据之外必须执行 `mvn -Pquality -pl easy-redis-core -am clean verify`、`scripts/verify-lettuce-compatibility.sh all`、正式 PR 全部门禁与正式四场景 `<5%`，全绿后才合入并推进新 RC。临时诊断代码不进提交。
- 本地执行证据（2026-12-30，JDK 17）：`mvn -Pquality -pl easy-redis-core -am clean verify` 通过（core 490 tests，0 failure/error/skip，Checkstyle 与依赖分析通过）；`scripts/verify-lettuce-compatibility.sh all` 通过（Lettuce 6.1.10/Netty 4.1.137 与 7.8.0/Netty 4.2.20 各 7 个真实四模式/故障套件、各 81 tests 全绿，含 `StandaloneFaultInjectionContractIT` 异步延迟超时与 `easy-redis*` 线程归零断言）。同机 Windows Docker 容器对容器本地预跑仅作参考：`sync-1/64B` upper-median 吞吐开销 2.772%（p50 1.607%）、`sync-1/4096B` 4.056%（p50 3.215%）；但本机 VM 噪声显著（`async-8/64B` 四轮吞吐开销 6.789%–11.118%、选轮 9.299%，p50 5.606%；`async-8/4096B` 出现 raw 基线两轮跌至 ~299 / ~170 ops/s 的异常塌陷，选轮结果 -31.902% 失真），不作为 `<5%` 判定依据，正式 `<5%` 仍以 PR 与候选无符号门禁的独立 runner 实测为准。

### ER-537：release 重写坐标后 Lettuce 兼容性 producer 与消费者版本对齐（2026-12-30，已确认企业级实施）

- 正式证据：`v2.0.0-RC16`（不可变 tag，绑定 `579297e9bc87dac4e8be896a0e19aaa701676528`）无符号候选 run `52683275398` 全绿（`PASS_UNSIGNED_CANDIDATE_GATES`），但 `release.yml` run `52685294086` 的 `release-artifacts` job 连续在 `verify-lettuce-compatibility.sh all` 失败（attempt 2 与 attempt 3 job `163060831501`）。`release-artifacts` 主体构建（`-Pquality,release-artifacts,docker-verify clean verify`）与 `verify-api-compatibility.sh` 均 PASS；attempt 2 `release-performance` 重跑也已 PASS（四场景吞吐/P50：sync64 `1.534%/2.064%`、async64 `3.206%/4.682%`、sync4096 `3.836%/2.546%`、async4096 `1.444%/1.881%`），升级兼容与真实签名/staging 尚未执行。attempt 3 的 `target/lettuce-compatibility` 证据 artifact `18215572783` 中 `6.1/maven.log` 明确报 `Could not find artifact io.github.wrqtec:easy-redis-core:jar:2.0.0-RC16-lettuce-compat-SNAPSHOT`，而 `install.log` 实际安装的是 `io.github.wrqtec:easy-redis-core:2.0.0-RC16`。
- 根因：`release.yml` 在构建前先执行 `scripts/prepare-release.sh`，其中 `versions-maven-plugin:2.18.0` 的 `versions:set` 把 POM `<version>${revision}</version>` 改写为字面量 `<version>2.0.0-RC16</version>`（此后 CLI `-Drevision=...` 对模块版本失效），`set-release-group.js` 同步改写模块、parent 与独立消费者 POM 的 groupId/依赖版本为发布坐标，但不改写 `<properties>` 中的 `easy.redis.version`。兼容性脚本仍假定 `-Drevision=$compat_revision` 生效并把消费者 `-Deasy.redis.version` 指到 `<base>-lettuce-compat-SNAPSHOT`，导致 producer 安装字面量版本、消费者查找带后缀版本。PR/Nightly 不做 `prepare-release.sh` 坐标重写，故此前矩阵未暴露该缺陷（RC12 release 又在更早的 API 脚本阶段失败，Lettuce 步骤从未在坐标重写后跑到）。
- 决策（最小变更、不改变门禁覆盖）：`verify-lettuce-compatibility.sh` 解析 `project.version` 后仍计算 `requested_compat_revision="${project_version%-SNAPSHOT}-lettuce-compat-SNAPSHOT"`，并用与 producer install 完全相同的 `./mvnw` 参数额外探测一次 `-Drevision="$requested_compat_revision"` 下的 `project.version`：若返回值等于请求值，说明 `${revision}` 占位生效（开发/PR/Nightly 流程），沿用隔离的 `lettuce-compat-SNAPSHOT` 坐标；若不等（`versions:set` 后的字面量发布 POM），则将 `compat_revision` 收敛为 `project_version`，使 producer `clean install` 与消费者 `-Deasy.redis.version` 解析同一字面量坐标。消费者 `pom.xml` 中核心与 test-support 依赖的 groupId 已被 `set-release-group.js` 与 producer 同步改写，Maven 解析天然校验 groupId/version 一致；脚本原有的 7 个真实套件、`dependency-tree.txt` Netty/Lettuce 精确版本、编译源文件非零检查全部保持不变。`~/.m2` 中该字面量坐标仅在一次性 `release-artifacts` runner 内被 install，不影响 `target/` 内已生成的 SBOM/制品。
- 验收与发布边界：`scripts/verify-release-scripts.sh` 增加提取该选择块的 hermetic 行为回归（覆盖 `2.0.0-SNAPSHOT` 正常占位、RC 占位、RC 字面量三种情形），并校验 producer install 命令引用同一 `$compat_revision`。本地执行证据（2026-12-30，JDK 17）：`scripts/verify-release-scripts.sh` 通过（含新增三情形版本选择 hermetic 行为测试）；在非 Git 隔离副本上先真实执行 `./scripts/prepare-release.sh`（确认根 `<version>` 变为字面量 `2.0.0-RC16`、groupId 改为 `io.github.wrqtec`、42 个 POM 坐标重写完成），再执行修复后的 `verify-lettuce-compatibility.sh all` 通过：`artifact-coordinates.properties` 记录 `projectVersion=2.0.0-RC16`、`compatibilityRevision=2.0.0-RC16`，Lettuce 6.1.10/Netty 4.1.137 与 7.8.0/Netty 4.2.20 各 7 个真实套件、各 81 tests、0 failure/error/skip，日志 `logs/er537-verify-release-scripts.log`、`logs/er537-prepare-release-sim.log`、`logs/er537-lettuce-after-release-rewrite.log`。上述本地证据仍不替代 PR 门禁、不可变候选 CI 或真实签名与 staging。`v2.0.0-RC16` tag 保持不动、不复用；修复经新 PR 合入 `release/2.0.x` 后递增为 `2.0.0-RC17`，重新走完整无符号候选门禁、不可变 tag `v2.0.0-RC17` 与完整 `release.yml`（含升级回滚、双隔离可复现、四场景 `<5%`、GPG 签名与 Central validated staging），不得豁免任何硬门禁。


### ER-538：签名 job 在 prepare-release 前下载证据污染 Git 工作区

- 触发证据：`2.0.0-RC17` 无符号候选 run `52693232609` 在 commit `752da185c5ddd8edb74e850f84501910070ed35e` 全绿（`status=PASS_UNSIGNED_CANDIDATE_GATES`，四场景正式性能吞吐/P50 分别为 `0.844%/0.215%`、`0.643%/-0.619%`、`1.358%/1.704%`、`2.060%/1.781%`），不可变带注释 tag `v2.0.0-RC17` 绑定该 commit。真实 `release.yml` run `52695319919` 中，`release-artifacts`、双隔离可复现构建、Boot 2/3/4 consumer 全部通过；`release-performance` 前两次 attempt 失败于共享 runner 物理机档位噪声（原始 P50 约 69µs 的超低 RTT 机器上 `sync-1/64` 四轮吞吐在 `-9.04%` 至 `+5.98%` 间摆动，或 `async` 占比被放大至 5.4%–7%），第三次 attempt 全绿（`1.227%/0.310%`、`4.044%/2.524%`、`2.377%/0.896%`、`1.188%/1.004%`），随后升级回滚门禁 `Boot 2/3 upgrade and rollback gate` 通过。但 `Independent GPG signatures and Central staging` 在启动 4 秒后的 `Set the real groupId in all project and BOM references` 步骤失败：`Refusing to rewrite coordinates in a dirty Git worktree.`（`logs/rc17-release-signed-attempt1.log`），随后的签名构建、验签、字节比对与 Maven Central deploy 全部被跳过，没有任何制品上传 staging。`if: always()` 的 `Upload signed-build test reports` 因 `if-no-files-found: error` 报无测试 XML 的二次错误，掩盖了主失败表象。
- 根因：`release-signed` 在 `prepare-release.sh` 之前用 `actions/download-artifact` 将可复现 manifest 下载到工作区 `.reproducibility`，而 `.gitignore` 只忽略 `.reproducible-build/` 和 `.release-evidence/`。未跟踪的 `.reproducibility/` 使 `git status --short` 非空，触发 `prepare-release.sh` 刻意的 fail-closed 脏工作区保护。`release-artifacts` job 没有先下载证据再执行 `prepare-release.sh`，因此未暴露。
- 最小决策（已确认）：
  1. 保留 `prepare-release.sh` 的脏工作区 fail-closed 检查不变（不放宽校验、不把证据目录塞进 `.gitignore` 掩盖问题），将 `release.yml` 可复现 manifest 下载到 Git 工作区之外的 `${{ runner.temp }}/release-reproducibility`，两处 `verify-artifact-manifest.sh` 同步引用 `"${{ runner.temp }}/release-reproducibility/first.sha256"`。已核对 `verify-reproducible.sh` 内部同样先执行 `prepare-release.sh` 再产出 `first.sha256`，两侧字节清单口径一致。
  2. `release-signed` 的 `if: always()` 测试报告上传 `if-no-files-found` 改为 `warn`，与 `release-artifacts` 既有测试报告上传一致，保证早期失败不被二次上传错误覆盖；核心失败本身仍由原始步骤非零退出驱动 fail-closed。
  3. 脚本位于 tag 内，绝不移动或复用 `v2.0.0-RC17` tag，也不把失败 tag 的局部 rerun 当作新版本流程；通过新 PR 全绿合入后递增 `2.0.0-RC18` 执行完整无符号候选门禁、新不可变 tag 与 `release.yml`。
- 本地证据：`bash scripts/verify-release-scripts.sh` 新增 `release-signed` 作用域静态断言（下载位于 `runner.temp` 且在 `prepare-release.sh` 之前、两处 manifest 路径一致、测试报告上传为 `warn`）及 hermetic Git 守卫测试（干净 tag 工作区通过；工作区内未跟踪 `.reproducibility` 与已跟踪文件修改均被 `Refusing to rewrite coordinates in a dirty Git worktree.` 拒绝；恢复干净后再次通过），执行通过（`logs/er538-verify-release-scripts.log`）。签名与 staging 本身未在本地执行，仍须以 RC18 真实 CI 结果为准。

### ER-539：Central Publishing 生命周期扩展导致签名构建聚合 SBOM 被跳过

- 触发证据：`2.0.0-RC18` 无符号候选 run `52702814016` 在 commit `2ba2ccc0b8f8754765c81933220f2b71a9e4e024` 首次 `attempt=1` 全绿（`status=PASS_UNSIGNED_CANDIDATE_GATES`；四场景正式性能吞吐/P50 为 `0.914%/0.902%`、`1.486%/1.645%`、`1.742%/1.866%`、`1.835%/0.330%`），不可变 tag `v2.0.0-RC18` 绑定该 commit。真实 `release.yml` run `52704817312` attempt 1 中，`release-artifacts`、双隔离可复现构建、Boot 2/3/4 consumer、正式性能门禁（`0.779%/0.689%`、`2.970%/2.526%`、`2.488%/2.435%`、`3.448%/2.335%`）和 `Boot 2/3 upgrade and rollback gate` 全部通过，ER-538 修复也生效（`prepare-release.sh` 顺利通过）。但 `release-signed`（job `163118899120`）在 `Sign aggregate SBOM` 失败：`target/easy-redis-sbom.json does not exist`（`logs/rc18-release-signed-attempt1.log`）。签名验证、字节清单比对与 Central deploy staging 上传全部 skipped，无任何上传。
- 根因：`central-publishing-maven-plugin`（`release-signed` profile 中以 `<extensions>true</extensions>` 激活）携带 `DeployLifecycleParticipant`（`AbstractMavenLifecycleParticipant`），在 `afterProjectsRead` 把所有模块 `maven-deploy-plugin` 执行配置的 `<skip>` 改写为 `true`（由 Central Publishing 的 `publish` 目标接管部署）。CycloneDX 2.9.1 `makeAggregateBom` 默认 `skipNotDeployed=true`，据此把全部 20 个 reactor 模块判定为不部署而输出 `Skipping CycloneDX goal, because module skips deploy`（`release-artifacts` 未激活 `release-signed` 故无此扩展，只跳过自身声明 `maven.deploy.skip=true` 的 `easy-redis-test-support` 并正常生成根聚合 SBOM）。无符号可复现清单 `first.sha256` 明确包含 `./target/easy-redis-sbom.json`（78 条记录），且后续 `verify` 与 `deploy` 之后都要通过 `verify-artifact-manifest.sh` 与 `verify-signatures.sh` 校验根 SBOM 字节与 `.asc`。
- 最小决策（已确认）：
  1. 在 `pom.xml` `release-signed` profile 内为同一 `make-aggregate-bom` execution 覆盖配置 `<skipNotDeployed>false</skipNotDeployed>`，并用 `<excludeArtifactId><exclude>easy-redis-test-support</exclude></excludeArtifactId>` 显式排除非部署的测试支撑模块，不重复声明 phase/goals。无签名 `release-artifacts` 构建因 `maven.deploy.skip=true` 本就排除 `easy-redis-test-support`，因此不改变无签名聚合 SBOM 的成员与字节，同时使 `release-signed` 的 `clean verify` 和 `deploy` 两个 Maven 调用都产出与 `first.sha256` 完全一致的根 SBOM。
  2. 保留 CycloneDX 默认 `skipNotDeployed=true` 给其余 profile，保留 Central Publishing 的 deploy 跳过和 `waitUntil=validated`/`autoPublish=false` staging 语义；不使用 `-Dgpg.skip` 或放宽任何签名/字节/验签门禁。
  3. 脚本与 POM 位于 tag 内，绝不移动或复用 `v2.0.0-RC18` tag；通过新 PR 全绿合入后递增 `2.0.0-RC19` 重新执行完整无符号候选门禁、新不可变 tag 与 `release.yml`。
- 本地证据：隔离副本执行 `prepare-release.sh`（`io.github.wrqtec:2.0.0-RC18`）后复现默认 signed profile 20 处 `Skipping CycloneDX goal`、根 SBOM 缺失；应用 POM 修复后在全新隔离副本先后执行无签名 `clean verify` 与 signed `clean verify`（`logs/er539-gpg-sign-test2.log` 及清单 `logs/er539-fresh-unsigned.sha256`、`logs/er539-fresh-signed.sha256`），78 条发布物（含根 `target/easy-redis-sbom.json`）哈希 **100% 一致**（根 SBOM 哈希 `ab296a1da008ccd96e004019633785d1a15aa37c3f20a2615e24df497f6cdc79`，165 组件且不含 `easy-redis-test-support`）。`verify-release-scripts.sh` 新增 `pom.xml` XML 断言并 PASS。Central 真实 staging 仍以 RC19 CI 为准。

### ER-540：`maven-gpg-plugin` 规范命名 POM 签名导致 `flattened-pom.xml.asc` 缺失

- 触发证据：ER-539 本地端到端预演在 SBOM 已生成并签名后继续执行 `verify-signatures.sh`，发现全部 JAR 与根 SBOM `.asc` 验证通过后报 `missing signature .../target/flattened-pom.xml.asc`（`maven-gpg-plugin` 3.2.8 对 POM 文件规范化复制为 `target/<artifactId>-<version>.pom` 后签名，产出的是 `<artifactId>-<version>.pom.asc`，并不生成 `flattened-pom.xml.asc`）。由于仓库从未有 RC 走到 `Verify signatures`（Maven Central `io.github.wrqtec` 当前 404，`release.yml` 此前 7 次 run 均未越过前置失败），该缺陷属于预演拦截的下一环确定性失败；若不一并修复，RC19 会在 ER-539 修复后立即卡在 `Verify signatures`。
- 根因：测试脚本 `verify-release-scripts.sh` 既有 fixture 人为构造了 `flattened-pom.xml.asc` 文件，未对齐 `maven-gpg-plugin` `GpgSignAttachedMojo` 真实产物布局，导致脚本与 `release.yml` 上传清单（`**/target/flattened-pom.xml.asc`）一直按不存在的文件名设计。
- 最小决策：
  1. `scripts/verify-signatures.sh` 遍历 `*/target/flattened-pom.xml` 时，改为验证同目录唯一规范 `*.pom`（`target/<artifactId>-<version>.pom`）的 `.asc` 签名，并强制 `cmp -s` 校验规范 `.pom` 与 `flattened-pom.xml` 字节完全一致、目录内规范 `.pom` 数量恰好为 1（fail-closed，避免漏验或错验）。规范 `.pom` 与 `.pom.asc` 正是 Maven 上传 Central 的真实文件与签名（已实测 20/20 模块规范 `.pom` 与 `flattened-pom.xml` 字节一致）。
  2. `release.yml` `Upload signed staging evidence` 上传路径改收 `**/target/*.pom` 与 `**/target/*.pom.asc`（保留 `**/target/flattened-pom.xml`），移除 `**/target/flattened-pom.xml.asc`。
  3. `verify-release-scripts.sh` 更新 fixture 为真实规范 `.pom`/`.pom.asc` 布局，并补充缺 `.pom.asc`、`.pom` 与 `flattened-pom.xml` 字节不一致、缺规范 `.pom`、缺 SBOM `.asc` 及 workflow 上传清单静态断言。
- 本地验证结果：`verify-release-scripts.sh`（更新后的 POM 验签 fixture 与负向用例、workflow 上传路径静态断言）PASS（`logs/er539-540-verify-release-scripts.log`）。随后在同一隔离副本用真实临时 GPG 密钥执行 CI 原样 signed 命令（`clean verify` 含测试）并跑 `sign-sbom.sh` 与修复后的 `verify-signatures.sh`，全部通过：`PASS: signed and verified the aggregate CycloneDX SBOM`、`PASS: verified 78 OpenPGP signatures (57 JARs, 20 POMs, one aggregate SBOM)`（临时密钥已安全清理）。

### ER-541：根模块 `flattened-pom.xml` 被字节清单校验正则拒绝

- 触发证据：完成 ER-539/ER-540 本地预演并通过第 11 步全部签名验证后，继续执行 `release.yml` 第 12/16 步共用的 `./scripts/verify-artifact-manifest.sh` 校验 `first.sha256`，报 `Unsafe or unsupported manifest entry: <sha256> ./target/flattened-pom.xml`。对照 CI `Reproduce the exact tagged release twice` 实际产出的 `first.sha256`（run `52704817312` artifact `release-reproducibility-2.0.0-RC18`，共 78 行）确认其中真实包含根模块 `./target/flattened-pom.xml` 与 `./target/easy-redis-sbom.json`（`verify-reproducible.sh` 的 `write_manifest` 按 `*/target/flattened-pom.xml` 收集，自然包含根模块 `target/flattened-pom.xml`）。若不在本地预演拦截，RC19 即使通过 SBOM 生成和全部 GPG 验签，也会在 `Match the signed build to the attested unsigned bytes` 确定性失败。
- 根因：`verify-artifact-manifest.sh` 防路径穿越白名单正则 `^([0-9a-f]{64})\ [\ *]\./([^/]+/target/[^/]+|target/easy-redis-sbom.json)$` 只允许模块级 `<dir>/target/<file>` 或根 `target/easy-redis-sbom.json`，漏掉根聚合工程的 `./target/flattened-pom.xml`。既有 `verify-release-scripts.sh` 未覆盖 manifest 路径白名单的完整 78 行真实样本。
- 最小决策：
  1. 正则允许根 `target/flattened-pom.xml`，即 `target/(easy-redis-sbom.json|flattened-pom.xml)` 作为模块级路径之外的两个合法根级条目；保留原有 `..` 穿越检查、`sha256sum --check --strict` 与 64 位小写十六进制哈希约束，不放宽为任意 `target/*`。
  2. `verify-release-scripts.sh` 新增 hermetic manifest 测试：同时覆盖 Git Bash 二进制模式 `*./` 与 GNU/Linux 文本模式 `  ./` 格式、根 `flattened-pom.xml` 单条通过、`..` 路径穿越拒绝、非法根 `target/other.json` 拒绝与哈希篡改拒绝。
- 本地验证结果：`verify-release-scripts.sh` PASS（`logs/er539-540-541-verify-release-scripts.log`）；将 CI 真实 `first.sha256` 的 78 条路径原样重建对应文件后运行修复后的 `verify-artifact-manifest.sh`，78/78 全部 `OK` 并输出 `PASS: signed build matches every byte`，含 `./target/flattened-pom.xml: OK`。

### ER-542：跨构建上下文变化导致 javadoc.jar 逐字节不一致

- 触发证据：`2.0.0-RC19`（commit `121778b31af524eeebccef0ddf61109d9049ac22`，不可变 tag `v2.0.0-RC19`）无签名候选门禁 run `52712855144` 19 job 全绿后，签名发布 workflow run `52715070693` 第 1 次 attempt 因 Lettuce 7.8 集群迁移瞬时断连（`ResultUnknownException` / `Currently not connected`，fail-closed 未重放）与性能单场景 `sync-1/4096` runner 噪声超 5% 失败；执行一次 `rerun-failed-jobs` 进入 attempt 2 后，`release-artifacts`（含 Lettuce 6.1/7.8、SBOM、许可证、Trivy）、`release-performance`、`Boot 2/3 upgrade and rollback gate`（job `163158554153`，`61106591… → 121778b3…`）、双隔离可复现与 Boot 2/3/4 consumer 全部 PASS。`release-signed`（job `163160820741`）第 8–11 步真实 GPG 签名构建、API 复核、聚合 SBOM 签名与 78 个 OpenPGP 签名密码学验签全部 PASS，但第 12 步 `Match the signed build to the attested unsigned bytes` 报 `4 computed checksums did NOT match`：78 项制品中 74 项全部 `OK`（所有主 JAR、sources JAR、tests JAR、flattened POM 与根 SBOM），仅 4 个 javadoc.jar 失败（`autoconfigure-boot2`、`autoconfigure-boot3`、`autoconfigure-boot4`、`lock`）。后续 SBOM 复验、部署策略校验与 Central staging 上传（第 15 步）全部 skipped，零上传、无 staging 残留。`release-artifacts`（默认 locale，未设 `LC_ALL`）与 `reproducible` 在这 4 个 javadoc.jar 上同样不一致，说明 `release-signed` profile 与 GPG 签名并非原因。
- 根因：在 Temurin `17.0.21.1+2` 容器（与 CI 同 JDK）离线对照实验证实 `LC_ALL=C` 与 `C.UTF-8` 产出的 javadoc jar 字节完全相同（排除 locale/编码假设）；真实原因是**无显式标签的成员级 `{@link Type#member}` / `{@link #member}` 默认显示文本依赖上下文**：在被引用成员所属类自身的文档上下文中渲染为 `<code>member</code>`（如 `PHASE`），在其他类上下文中渲染为 `<code>Type.member</code>`（如 `EasyRedisClientLifecycle.PHASE`）。JDK 17 javadoc 的索引/摘要片段生成（`index-all.html`、`allclasses-index.html`、`package-use.html`）缓存了首次渲染的标签文本供后续片段复用；一旦同一目标链接在自身类与其他类中同时被引用，哪处先被处理取决于模块/类处理顺序，而处理顺序随 reactor `-pl` 模块集合与构建路径变化。逐 entry diff 实证：`autoconfigure-boot2/3` 仅 `index-all.html` 中 `PHASE` 链接标签差异，`lock` 仅上述 3 个索引文件中 `FAIL_CLOSED` 链接标签差异（未修改代码的基线 `-pl 4` 构建 `lock` 哈希与 CI 两个 job 三者互不相同）。源码中共有 323 个无显式标签的含 `#` `{@link}`（198 个 `Class#member`、125 个 `#member`），`core` 虽含 217 个但未触发只是其处理顺序恰好在两次 CI 中一致，同样存在隐患。
- 最小决策：
  1. 不改 Maven `verify-reproducible.sh` 命令、不关闭 `reproducible` 的 `TZ=UTC LC_ALL=C`、不放宽 `verify-artifact-manifest.sh` 的逐字节 100% 比对，也不在 `release-artifacts`/`release-signed` 中补 `LC_ALL=C` 掩盖根因（问题在 `{@link}` 上下文标签缓存而非 locale）。仅给全部 323 个含 `#` 的裸 `{@link}` 补上显式标签（取 `#` 后、方法参数括号前的简单成员名，如 `{@link EasyRedisClientLifecycle#PHASE PHASE}`、`{@link LockFailurePolicy#FAIL_CLOSED FAIL_CLOSED}`、`{@link #throwing() throwing}`），使所有链接标签成为源码常量、与处理上下文无关，并按 `spring-javaformat` 0.0.48 格式化 javadoc 换行。
  2. 在 `easy-redis-build-tests` 新增 `JavadocLinkDeterminismTests.memberLinkTagsCarryExplicitLabels`：遍历所有含 `src/main/java` 的模块源文件（含 `package-info.java`），正则匹配 `{@link ...}`，凡引用体含 `#` 而缺显式标签的即列出 `文件: 标签` 并失败关闭；同时断言扫描到的成员链接数大于 300 防止空集假通过。该模块位于 `java17-modules` profile（JDK 17+ 恒激活），随 PR 门禁自动执行。
  3. 脚本与源码位于不可变 tag 内，绝不移动或复用 `v2.0.0-RC19` tag；通过新 PR 全绿合入后递增 `2.0.0-RC20` 重新执行完整无符号候选门禁、新不可变 tag 与 `release.yml`。修复后 `reproducible`、`release-artifacts`、`release-signed` 三者的 `verify` 与 `clean verify` 字节清单仍由 CI 真实交叉验证。
- 本地验证结果：新增 `JavadocLinkDeterminismTests` 在本地 Maven 执行 `TEST PASS`（初始基线含 323 处违规，修复后 0 违规；未修复源码上该断言必然失败）；`spring-javaformat:0.0.48:apply` 已执行。在与 CI 完全同版的 Temurin `17.0.21.1+2` Docker 容器内（named volume 离线仓库，`-Dmaven.repo.local` 隔离），用提交前修复后的源码以两种不同 reactor 集合、不同绝对路径与不同 locale 各执行一次 `-Pquality,release-artifacts clean verify`（仅跳过测试执行，保留全部 `package`/`verify` 阶段插件）：Build A 为 `-pl` 4 个故障模块 `-am`、`TZ=UTC LC_ALL=C`、目录 `/work/fix-sub`；Build B 为 `release.yml` 原样的 `-pl .,<全部 published-modules.txt 模块> -am` 全量发布 reactor、`LANG=C.UTF-8`、目录 `/work/fix-full`。两者交集内 **12/12 个 javadoc.jar 全部字节一致**（含原 4 个失败模块与 `core` 等 8 个模块），且两次构建 javadoc `doclint`（`all,-missing`）均零告警通过。

### ER-543：Central Portal 拒绝未带 `.asc` 的 `-cyclonedx.json` 与缺失 `developers` 元数据

- 触发证据：`2.0.0-RC20`（commit `e319b360803cd71189ef46783e8c9f69692dc59d`）无签名候选门禁 run `52731256352` 全绿（attempt 1 仅 `lettuce-compatibility` 因 Maven Central wrapper zip 下载失败，`rerun-failed-jobs` 后 attempt 2 19 job 全 PASS）后，不可变 tag `v2.0.0-RC20` 上的签名发布 run `52734684697` 前 14 步全部 PASS：第 12 步签名构建与无签名构建 78 项制品字节 100% 一致（ER-542 生效）、第 11 步 78 个 OpenPGP 签名验证通过、第 13 步聚合 SBOM 官方 Schema 复验通过（ER-540 生效）、第 14 步全部发布模块 `maven.deploy.skip=false` 通过。第 15 步 `deploy` 生成唯一 bundle 并上传 Central（deploymentId `0bdc4e6f-9927-4f92-84eb-aa92eb4cfeb5`，`autoPublish=false`，要求手工发布），Central Portal 验证状态为 failed（未公开发布任何制品，步骤 16/17 skipped）。Portal 对每个模块只报两类确定性错误：一是 `Missing signature for file: easy-redis-*-2.0.0-RC20-cyclonedx.json`，二是除根 `?type=pom` 外各模块 `Developers information is missing`；所有 JAR（含 sources/javadoc/tests）、POM 及其 `.asc` 均通过 Portal 校验（说明 POM 其余必填字段、`name`/`description`/`url`/`licenses` 及签名全部合格）。
- 根因：
  1. `release-artifacts` profile 中 `cyclonedx-maven-plugin` 2.9.1 的 `makeAggregateBom` 默认会把生成的 `target/easy-redis-sbom.json` 作为 classifier `cyclonedx` 的附加构件（attached artifact）加入 Maven project；`central-publishing-maven-plugin` 在 `deploy` 阶段按仓库命名把每个模块的附加 SBOM 复制为 `<artifactId>-<version>-cyclonedx.json`，而 `sign-sbom.sh` 只签根 SBOM 且 `.asc` 原名与重命名后的构件名不一致，导致 bundle 中所有 `-cyclonedx.json` 无同名 `.asc`，触发 Portal 的“bundle 内每个非签名文件必须带 `.asc`”规则。该附加行为并非设计目标（项目只承诺并复验聚合 SBOM）。
  2. 根 `pom.xml` 从未声明 `<developers>`；Maven 继承与 `flatten-maven-plugin`（`flattenMode=oss`）均不会生成该字段，Portal 要求非 `pom` 类型包提供非空 `<developers>` 列表。
- 最小决策：
  1. 在根 `pom.xml` `<licenses>` 后声明 `<developers>`（`<id>wrqtec</id>`、`<name>L.David</name>`、`<url>https://github.com/wrqtec</url>`），由全部子模块（含 BOM 与 parent 自身 flattened POM）继承；本地 `install` 实测根与模块 `flattened-pom.xml` 均保留 `<developers>`。
  2. 在 `release-artifacts` 的 `make-aggregate-bom` 配置中加入 `<skipAttach>true</skipAttach>`（CycloneDX 2.9.1 参数名为 `skipAttach`，不是 `attach`），`release-signed` 继承不覆盖。SBOM 文件仍写入各 `target/easy-redis-sbom.json`（根文件字节不变，保证 `verify-sbom.sh`、Trivy、许可证门禁、`sign-sbom.sh`、第 13 步复验和第 16 步 78 条字节清单全部不受影响），但不再作为 Maven 附加构件进入 install/deploy/Central bundle，bundle 仅含全部带配套 `.asc` 的 JAR 与 POM。
  3. 扩展 `scripts/verify-release-scripts.sh` 的静态 XML 门禁：强制 `release-artifacts` 的 `make-aggregate-bom` 设置 `skipAttach=true`、`release-signed` 不覆盖该配置，并断言根 POM 存在至少一个同时含 `id` 与 `name` 的 `<developer>`，使这两类 Portal 拒收条件在 PR 阶段即失败关闭。
  4. 不放宽 Portal 签名或元数据要求，不移动/复用 `v2.0.0-RC20` tag；合入后递增 `2.0.0-RC21` 重走候选门禁、新不可变 tag 与完整 `release.yml`。已在 Portal 产生验证失败的 deployment `0bdc4e6f-…` 不会被发布（保持 `autoPublish=false`）。
- 本地验证结果：`bash scripts/verify-release-scripts.sh` 在加入新断言后 PASS；`./mvnw -pl easy-redis-core -am -Pquality,release-artifacts clean install -DskipTests` 日志中 SBOM/CycloneDX 附加构件安装数为 0（修复前为每模块 `easy-redis-<mod>-...-cyclonedx.json`），根与模块 `target/easy-redis-sbom.json` 均正常生成；根与模块 `flattened-pom.xml` XML 解析确认 `<developers>` 为 `('wrqtec', 'L.David')`。真实 Portal 验证仍留待 CI `release.yml` 执行，不在本地模拟结论。

CI 复核结论（2026-12-30，`2.0.0-RC21` run `52742221001`，attempt 3 整体 `completed success`）：`release-signed` job `163261211759` 第 1–18 步全部通过，第 15 步 Central Portal deployment `d7444be7-eeae-4fca-a947-2e3ddd9c80a4` 达到 validated 状态（保持手工发布，`autoPublish=false`，RC 未公开发布），Portal 不再报 SBOM 签名或 `developers` 缺失；第 16 步 deploy 后 78 项字节清单与签名复验通过。

### ER-544：默认自动装配未绑定 Micrometer EasyRedisMetrics 导致权威告警指标缺失

触发证据：RC21 预生产演练（GO-08）在开启 `easy.redis.metrics.enabled`（默认 true）且应用存在 `MeterRegistry` Bean 的情况下，`/actuator/prometheus` 与 Prometheus 目标仅暴露 `easyredis_command_seconds` / `easyredis_command_active_seconds`（来自 `EasyRedisObservation`），`deploy/prometheus/easy-redis-alerts.yml` 11 条规则所依赖的全部 v5 指标（`easyredis_command_duration_seconds_bucket`、`easyredis_command_slow_total`、`easyredis_command_result_unknown_total`、`easyredis_pool_idle/active`、`easyredis_backpressure_*`、`easyredis_ratelimit_*` 等）一条都不存在。原始实证已归档于预生产证据 `go08-baseline-er544-missing-v5-meters.json`。

根因：Boot 2/3/4 `EasyRedisClientFactoryBean.createPhysicalClient` 将 `EasyRedisMetrics` 的缺省 supplier 写死为 `EasyRedisMetrics::noop`，全仓库生产代码没有任何自动配置或 `@Bean` 创建 `MicrometerEasyRedisMetrics`；同时 `EasyRedisObservationAutoConfiguration` 只提供 `EasyRedisObservation` 桥接，两套 SPI 并存导致“Observation 有默认适配、权威 `EasyRedisMetrics` 目录没有默认适配”。

最小决策：
1. 在 Boot 2/3/4 `EasyRedisClientFactoryBean` 的 `EasyRedisMetrics` 解析中保持用户 Bean 最高优先级与 `InstanceSpiResolver` 的分层/歧义 fail-closed 语义不变，仅将“无用户 `EasyRedisMetrics` Bean”的缺省 supplier 改为惰性工厂：`easy-redis.metrics.enabled=false`、类路径无 Micrometer（`micrometer-core` 为 optional 依赖）或无唯一 `MeterRegistry` Bean 时仍返回 `EasyRedisMetrics.noop()`；否则按当前物理实例 `instanceName` 创建独立的 `MicrometerEasyRedisMetrics(registry, instanceName, settings)`，避免多实例共享单例导致 `instance` 标签错配。
2. 将 `MicrometerEasyRedisMetrics` 的直接实例化放在独立包级辅助类 `EasyRedisMetricsSupport` 中，并通过 `ClassUtils.isPresent` 前置守卫隔离可选 Micrometer 类加载，禁止在无 `micrometer-core` 的应用中触发 `NoClassDefFoundError`。
3. 不改动 `EasyRedisObservation` 既有默认绑定，不放宽告警规则或指标目录契约；新增 Boot 2/3/4 装配测试覆盖默认绑定、用户覆盖优先、`metrics.enabled=false` 关闭、命名实例标签隔离与不绑定 `ObservationRegistry` 的独立性。

本地验证结果：Boot 2/3/4 `EasyRedisDefaultMetricsTests` 与既有装配测试通过；后续以新候选 commit 在预生产 k3s 实测 `easyredis_*` v5 指标抓取与 Alertmanager 端到端触发闭环。

### ER-545：SBOM 构建工具 js-yaml 新披露高危漏洞阻断

- 触发证据：2026-12-31 PR #25 的 `SBOM and vulnerability gate` 重跑在 Trivy 新 DB 下报 `CVE-2026-162278`（HIGH，CVSS 7.5，`js-yaml` 复杂 mapping key 别名展开无长度上限导致二次方字符串拼接与堆耗尽），`build-tools/sbom-validator/package-lock.json` 中 `js-yaml@3.15.2`（`ajv-cli` 传递依赖，`^3.14.0`），OpenVEX 校验因 npm 包非 Maven 坐标无法归入豁免而 fail-closed（修复版本 `3.15.3` / `4.3.3`）。
- 最小决策：不新增豁免，直接在 `package.json` `overrides` 中精确钉定 `js-yaml: 3.15.3`（满足 `^3.14.0` 的 patch 升级）并同步 lockfile integrity。
- 本地验证：lockfile 锁定 `3.15.3`（sha512 完整性哈希已更新）；`scripts/verify-sbom.sh` 对 RC21 CI 签名 SBOM 用官方 CycloneDX 1.6 Schema 与 AJV CLI 验证通过。

### 14.6 性能与容量

- **EventLoopGroup / ClientResources 共享**：默认共享一组 ClientResources（EventLoop、timer、DNS、executor）并有界配置，引用计数管理；共享节省线程但**不构成故障隔离**。`resource-isolation: shared|dedicated` 可为关键实例独立 EventLoop/ClientResources，配合独立 semaphore/队列/连接池控制爆炸半径，外部资源不擅自关闭；
- **批量与 Pipeline 指引**：文档给出"同节点 N 次 RTT → 约 1 次 RTT"的标准做法与基准数据，Cluster 按节点拆分，不承诺全局一次 RTT 或原子性；
- **性能基准门槛**：v1.0 发布可复现 JMH/端到端基准矩阵：Standalone/Sentinel/Cluster、不同 key/value/集合大小、单命令/Pipeline、并发连接数、读写比例、序列化/TLS；记录吞吐、p50/p95/p99/p99.9、分配率、GC、CPU/RSS 与置信区间。封装开销目标 <5% 必须按场景和分位数判断，超标需解释与优化，不能只报平均吞吐；
- **资源隔离**：阻塞命令独立池、Pub/Sub 业务池、每实例连接配额和可选独立 ClientResources；同时识别共享 Redis server、磁盘、网络仍是大故障域，不能宣称客户端隔离可消除所有相互影响。
- **容量门禁**：容量默认值是防止无界资源的安全上界，不是吞吐、RSS、SLA 或 RTO/RPO 承诺。生产容量以目标命令比例、并发、payload、尾延迟与故障余量的实测为准，按 `pods=ceil(peakOps/s/(合格单 Pod ops/s×目标利用率))` 估算并另计故障/突增余量；同时核算 in-flight、等待调用方/字节、Pipeline 批量、Pub/Sub 队列、阻塞池、连接总量、JVM heap/direct/RSS、网络/CPU 与 Redis maxmemory/碎片/fork/持久化。历史 performance/soak 仅作工具与回归基线，不能代替目标环境压测。

### 14.7 企业交付与合规

- **兼容矩阵文档**：JDK 8 / 17 / 21 / 25 与 Spring Boot 2.7 / 3.x 按上游支持范围组合，Redis 5 / 6 / 7 / 8 分线实测；Boot 2.7、Redis 5/6 标为 legacy，主线优先 Boot 3 + Redis 7/8。每个单元格记录 OS、Lettuce/Netty 精确版本、测试日期和结果，不写“理论支持”；
- **依赖收敛**：core 仅依赖 Lettuce + commons-pool2 + slf4j-api；Jackson/Fastjson2/Kryo 在独立模块，starter 默认传递 `easy-redis-serializer-jackson` 及与 Boot 对齐的 Jackson。用户排除默认实现并选择其他序列化器时给出清晰提示，不能出现默认配置缺类；
- **供应链安全**：从首个公开版本起，CI 执行依赖漏洞/许可证扫描（OWASP Dependency-Check / Trivy）、SAST，发布 CycloneDX SBOM、签名、来源 provenance 与可复现构建校验；严重/高危漏洞按 `docs/maintenance.md` 的分级响应目标处置，目标不等于完整验证或 Central 发布时间承诺，不因后续版本计划而豁免。Trivy 文件系统与发布 SBOM 必须分别执行并保留各自 SARIF；任一扫出 HIGH/CRITICAL、扫描失败或报告缺失都不得阻断另一次扫描，包装脚本分别记录退出状态，完成两项检查后汇总非零退出，禁止因 `set -e` 提前退出而只保留半份证据。密钥泄露使用独立 Trivy secret 文件系统扫描并保存第三份 SARIF，不按严重级别过滤；配置错误使用独立 misconfig 扫描保存第四份 SARIF，按 HIGH/CRITICAL 门禁。漏洞扫描成功或失败都不能跳过密钥或配置扫描，任一报告缺失或非零退出均关闭发布。CI 统一使用 digest 固定的 Trivy Docker 镜像，避免依赖 GitHub Release 二进制下载。许可证门禁以聚合发布 SBOM 的 metadata 根组件和全部 components 为输入，逐项保留坐标、版本、原始许可证与选择结果；只有至少一个完整许可证选项经 SPDX `AND`/`OR`/`WITH`/括号求值后落入显式允许列表才通过，缺失、未知名称、非法表达式和仅部分匹配的表达式均失败。报告绑定 SBOM 与政策文件 SHA-256，不允许 substring 匹配、默认接受 `NOASSERTION` 或扫描失败后沿用旧报告；允许列表只表达本项目的再分发政策，不替代 NOTICE/原文归集或法律审查；
- **维护与依赖演进**：`docs/maintenance.md` 是 1.x 支持窗口、EOL、补丁准入、安全响应和 Boot 2 legacy 的唯一政策来源。依赖变化必须同时通过真实 base/head Maven reactor 树差异门禁和既有兼容矩阵；规范化只移除 Maven 随解析热度随机附加的 `; scope not updated to compile` 非语义标注，原始树、有效 scope、路径和冲突信息必须保留。有差异时只接受与两棵树 SHA-256 精确绑定的显式登记，后续额外变化自动使登记失效。登记不证明 API、配置、格式或运行时兼容，也不替代维护者审查；Boot 4 由独立 ADR 和 ER-523 评估，不借补丁或依赖升级进入 1.x。
- **生产检查清单**：文档提供上线 checklist（容量实测、不可变制品、超时配置、告警触达、降级预案、最小 ACL/TLS、备份恢复、停机、轮换、回滚触发器与按生效治理模式完成的复核（多人双人复核，或单人终责加显式风险接受放行）），把"企业级"落到可执行的运维动作上；本地 Docker 结果不代替真实预生产环境的 SIGTERM/Pod、Alertmanager、容量和恢复签收。
- **数据与配置演进**：envelope 的 `formatVersion`、组件 metadata、`meter catalog` 和配置项分别建立兼容策略与 golden fixtures。ER-511 固定三序列化器/CacheNull 的静态 v1 字节、KeyCodec 既有固定向量、Bloom 的逻辑 key/SHA-256/bit offsets、Cache 的 key/hash 字段/ARGV/回复/channel/message、Boot2/Boot3 配置元数据和七类错误码声明顺序及稳定 code；fixtures 只能显式评审更新。滚动升级采用 expand/contract（先部署双格式读者，再切写新格式，最后移除旧格式）。旧版本无法读新格式时禁止直接回滚，必须提供降格式迁移或明确回滚屏障；key 前缀/serializer 禁止热切换。配置 generation 回滚不等于应用版本回滚；静态 golden 既不等于旧 release 能读取新数据，也不等于跨 release 演练。回滚前必须保留非空组件状态并处理锁丢失、幂等/命令 UNKNOWN 等对账事项；旧读新写、混合版本和滚动升级由 ER-512 实测。
- **迁移指引**：easy-redis 不是 Spring Data Redis 或 Jedis 的 drop-in 替代；迁移按盘点与兼容分类、expand/双跑、灰度切流、观察和 contract/退迁设置门禁。旧新客户端的配置、连接与生命周期独立；默认 Jackson envelope 不能直接读取旧 raw String/JDK/Spring JSON 字节。格式不兼容时由应用转换并写独立新 namespace，保留旧客户端与旧数据用于回退读取；生产并发写必须选择写冻结、双写、版本/fencing 或对账，新侧产生权威写入后不能只切配置回滚。Spring Data/Jedis 的 API、TTL、异常、Cluster slot、Pipeline/事务/PubSub/Scan 差异及静态值迁移示例见 `docs/migration.md`，不引入伪造透明兼容的生产 raw serializer。

---

## 15. 测试策略

- **单元与模型测试**：core 纯 Java 测试覆盖不可变配置、KeyCodec、序列化 envelope、异常翻译、游标和重试分类；对锁/幂等/限流/BF/缓存 Lua 建立参考模型和 property-based 边界测试，jcstress 验证本地状态机，ArchUnit/Revapi 固定依赖与二进制兼容；
- **四模式契约测试**：Testcontainers 在 Redis 5/6/7/8 支持线复用同一 API TCK；Standalone、Master-Replica、一主两从三哨兵、三主三从 Cluster 分别验证，另跑 slot、拓扑、replica 一致性等模式专属契约，不能因接口相同而假定语义相同；
- **装配与示例编译**：Boot2/Boot3 `ApplicationContextRunner` 覆盖仅命名实例、default + 命名 Primary 共存、FactoryBean 延迟创建、Primary/别名冲突、SPI 全局/实例隔离、Bean 覆盖、critical/non-critical readiness 聚合、FailureAnalyzer 和默认 Jackson；README/Javadoc 示例进入真实编译与冒烟测试，防止注解示例不可编译；
- **故障注入**：Toxiproxy、iptables/代理与真实 kill 制造延迟、丢包、非对称分区、DNS/NAT、主从切换、reshard/MOVED/ASK、SCRIPT FLUSH、时钟回拨和磁盘/内存策略异常；验证超时但已执行、部分写、结果 UNKNOWN、**调用方超时后许可仍占用至底层终态/连接关闭**、重连风暴、有界队列和恢复 runbook；
- **组件对抗性测试**：多线程/多进程竞争、GC 暂停、进程崩溃、固定租约到期、续期失败、停机超时、重复/乱序 close、fencing 重入 token 不变；幂等处理超时、Redis TIME 回拨、afterCommit 前后崩溃、状态丢失；BF 在 DUAL_WRITING/CANDIDATE_READY/SWITCHING 全程双写及崩溃恢复；缓存提交后崩溃、旧值回填、tombstone 过期与 reconciler；
- **升级与回滚**：跨版本序列化 golden fixtures、旧读新/新读旧、滚动升级 expand-contract、配置和 meter 兼容、回滚屏障；禁止只测空库的新版本启动。ER-512 的本地门禁必须将两个不同 Git commit 分别归档并使用唯一 Maven revision 独立构建，默认旧侧为 `HEAD^`、新侧为 `HEAD`，报告完整 SHA；这些是不可变 Git-revision artifacts，不得称为已发布 release。worker 只编译一次，旧/新 JVM 分别只加载对应 revision 的依赖 classpath，并记录 core/cache/Bloom/serializer/Boot 配置类的实际 CodeSource 与制品 SHA-256，任何交叉混入均失败。验收使用同一非空真实 Redis，覆盖 Boot 2 Standalone 三阶段以及 Boot 3 Standalone/Sentinel/Cluster 五阶段。Standalone/Sentinel 混合写入前必须通过同一缓存逻辑 channel 的 probe publish receiver count 确认两个修订的订阅均已激活；Cluster 不得把单次 publish 返回值解释成整个集群的全局订阅数，双方完成同步 subscribe 和首次缓存读取后必须通过独立就绪 marker 双向等待，再由后续双向真实缓存失效读取作为硬断言，任何 marker、业务值或超时缺失都失败。probe/就绪屏障只消除启动阶段 at-most-once 丢失竞争，不替代后续双向业务值失效断言。逐阶段覆盖旧写新读、新写旧读、旧新 JVM 并发时双向缓存 Pub/Sub 失效、Bloom 元数据与成员、Boot3 真实 binder/refresh 的配置 expand-contract，以及最终新写后启动全新旧 JVM 的回滚读取。旧/新归档中的 serializer、CacheNull、Cache、Bloom 和 Boot 配置 golden fixtures 必须逐字节一致，差异作为未声明变化失败。静态 metadata 不冒充动态兼容，配置回滚不冒充应用回滚；只有两侧均保持 v1 时才记录 `NOT_REQUIRED_BOTH_FORMATS_V1`，真实 v2 writer、降格式迁移和不兼容回滚屏障尚未提供时不得宣告完成，也不能把反序列化失败改判为预期屏障通过。脚本必须清理本次旧报告、校验精确测试报告与阶段证据并归档 classpath、制品/字节哈希、子进程日志和 Redis 诊断；本地单拓扑矩阵不替代正式旧 release、Sentinel/Cluster 混部或 ER-514 的真实预发滚动部署；
- **资源、soak 与性能**：启动/关闭和 generation 重建后检测连接、线程、timer、订阅和类加载泄漏；发布前长时间 soak 与重连风暴；JMH/端到端矩阵记录吞吐、p50/p95/p99/p99.9、分配率、GC、CPU/RSS，并设置可追踪的性能回归预算；
- **安全与发布验证**：TLS/mTLS、主机名验证、最小 ACL、noeviction 预检、监控鉴权、日志敏感数据扫描、反序列化白名单、SBOM/签名/provenance/可复现构建均设自动化门禁。

### 15.1 多进程与 24h soak 验收基线

多进程正确性测试使用真实独立 JVM，而不是用同进程线程模拟进程隔离。所有 worker 连接同一个真实 Redis 并使用相同物理 key：锁压力测试以非原子的 Redis 读改写计数检测互斥破坏；幂等测试统计跨进程唯一 claim 和业务执行次数；缓存测试验证同一批 miss 的跨进程 single-flight 与结果一致性。每个 worker 独立创建并关闭 WorkScope、client、factory 和 Lettuce resources，父进程校验退出码、逐 worker 报告和最终 Redis 状态，失败日志不得以 skip 放行。

soak 分为工具冒烟与真实 24h 两种报告，二者文件名和结论严格区分。真实运行持续执行单键命令、ZSet 写入与 SCAN、Pub/Sub、自动续期锁、独立 INFO 采集和进程内指标读取，并周期性制造在途响应丢失以验证 `RESULT_UNKNOWN` 分类、连接重建和订阅恢复。每次故障注入必须先证明连接真正断开（探活断言代理拒绝新连接）再恢复，不允许把仅重新启用代理的空操作计入故障次数；≥1h 的运行必须证明故障真实到达客户端（worker faultErrors 总和大于零）且恢复后持续有进展，监控采样通道与被测故障通道保持隔离。每个采样周期记录 heap/non-heap、线程、类加载、GC、Redis 连接数、Pub/Sub 数、活动 lease、采集错误、操作次数和 unknown 次数；结束时再次检查资源基线并输出机器可读摘要。任何未预期异常、恢复超时、计数不一致或显式资源阈值超限均使报告失败；工具冒烟不得写成 24h 通过，单机 Docker soak 也不宣称覆盖物理跨 AZ 故障。

### 15.2 性能、内存与 GC 验收基线

性能报告必须记录精确机器、JDK、Lettuce/Netty、Redis 镜像、value 大小、同步/异步、并发、预热和测量时长。真实 Redis 矩阵至少覆盖 Standalone/Sentinel/Cluster 的 64B 与 4KiB SET、16 命令 Pipeline、8 成员 ZSet 批次；Standalone 额外运行 Lettuce raw 基线。延迟记录 p50/p95/p99/p99.9、均值及均值 95% 置信半宽，吞吐以“完整调用批次/秒”为单位，Pipeline/ZSet 不把内部命令数伪装成调用吞吐。同步并发 1 与异步 8 outstanding 分开报告，不把单连接异步 outstanding 写成多连接压测。

每次测量前后记录当前线程分配量、GC 次数/耗时、heap/non-heap 和可获取的进程 RSS。正式报告使用固定环境、串行执行且不得与 soak 或其他 Docker 压测共享机器；短时长运行只用于验证工具。未覆盖的 TLS、不同集合规模、读写比例和序列化器必须显式标为未测，不能从单点结果推断端到端生产 SLA。raw 与封装结果的差异按相同场景和分位数比较，超过 5% 时保留原始报告并分析，而不是只选平均值。

**配对基准注记：** 四组 raw/wrapped 对比不能固定先跑完全部 raw 再跑 wrapped，以免把时间漂移、JIT/GC 和 Redis 状态差异系统性归给后跑者。每个场景执行四轮，顺序固定为 raw→easy、easy→raw、easy→raw、raw→easy；每轮双方都保留完整配置的预热和测量时长。按每对吞吐开销排序，选择第三小的 upper-median 整对作为既有 properties 和门禁输入，p50 比较也来自这同一对，禁止分别挑选 raw/easy 或吞吐/延迟的最佳样本。所有轮次、顺序、选择轮次与原始指标必须写入审计产物，任何运行失败都不能被后续轮次掩盖。该方法降低顺序与单次抖动偏差，不改变 5% 公式、阈值或正式测量时长，也不能把历史失败候选改写成通过。

**发布门禁：** PR 跑快速单测/装配/Standalone；每日跑全矩阵与故障注入；24h soak、关键故障场景、性能预算、供应链与升级回滚测试是 RC 的强制门禁，失败后不得仅以“已知问题”发布 1.0。Testcontainers 测试较慢是分层执行的理由，不是跳过正确性验证的理由。

---

## 16. 开源工程规范

- License：**Apache 2.0**（明确版权、专利授权与再分发义务，与 Spring 生态一致；不宣称替代企业法律审查）；
- 版本号：语义化版本。开发版本使用 `<next>-SNAPSHOT`；候选版本使用 `2.0.0-RC<n>`，Tag 为 `v2.0.0-RC<n>`；正式发布使用 `2.0.0`，Tag 为 `v2.0.0`。`v` 只属于 Git Tag，不进入 Maven 坐标；破坏性变更提升 major，向后兼容功能提升 minor，兼容修复提升 patch，具体分支与晋级规则见 ADR-31；
- groupId：暂定 `io.github.<owner>`（发布 Maven Central 的前置条件，正式申请 Sonatype Central Portal 命名空间后替换）；
- 文档：README（快速开始 + 模块导航）、`docs/design.md`（本文档）、`docs/tasks.md`（实施任务、依赖与验收门禁）、`docs/config.md`（全量配置参考）、`docs/components.md`（组件手册）、examples 模块可运行示例；
- CI：GitHub Actions（多 JDK 8/17/21/25 与 Boot/Redis 支持矩阵组合；精确依赖锁、可复现构建、签名和 SBOM）；
- 代码风格：统一 formatter（spring-javaformat 风格），Javadoc 英文、文档中文/英文双语（README 英文为主，面向国际用户）。

---

## 17. 版本路线图

| 版本 | 范围 | 验收标准 |
|---|---|---|
| v0.1 | 四模式、多实例、分组 API、独立序列化模块、防呆、健康、统一异常；**从首个公开版本即具备 Micrometer/慢日志、核心 Prometheus 告警与 runbook、重试/背压、优雅停机、ACL/TLS、SBOM/签名/安全门禁** | 四模式 TCK、装配/示例编译、停机/重连/容量测试全绿；配置元数据、meter catalog、上线 checklist 完整 |
| v0.2 | 分布式锁、限流及其告警/runbook；参数热更新、链路追踪、Resilience4j 可选降级、Grafana 模板 | 锁全状态机/GC/崩溃/故障转移、限流边界/精度、配置完整重绑与原子发布测试全绿 |
| v0.3 | 幂等、BF、多级缓存及 reconciler；连接平滑重建、热 key、多租户示例 | 组件对抗性状态机、缓存版本协议、升级回滚、generation 泄漏与 Pub/Sub 丢失窗口测试全绿；重建本身不额外拒绝新命令（正常背压除外） |
| v0.4 | 只读监控控制台与短窗口趋势，外部 exporter/Grafana 为推荐生产路径 | 单进程视图标识、采集预算、拓扑采集去重、默认关闭和强制角色鉴权测试全绿 |
| v1.0 | API/格式/配置冻结，完整文档、兼容矩阵、生产检查清单 | 关键故障矩阵、24h soak、升级回滚、性能预算、供应链和发布签名全部为强制 RC 门禁；<5% 目标按负载矩阵评估 |
| v2.0 | 共享 core + Boot 2/3/4 三条独立装配与 starter 发布线（ADR-30）；Boot 4 为新项目推荐线；按发布线公开版本、安全和兼容边界 | 三条线的真实发布物、SBOM、许可证和 Trivy 结果分别可审计；公开兼容升级和逐项漏洞处置完成；Boot 2/3/4 功能、故障和升级回归通过；剩余上游风险如实公开，不用缩减发布范围或 VEX 冒充修复 |

**2.0 与既有候选的关系（ADR-30）：** 2.0.0 尚未发布 GA，因此恢复 Boot 2/3 发布坐标不构成已发布 API 的回退。ADR-29/ER-527 的 Boot4-only 构建和证据保留为历史，不再作为当前发布范围。ER-510/ER-520 阻断继续有效，必须针对三条线全部发布物重新扫描、构建和评审；不得沿用仅 Boot 4 的清单、哈希或 GO 结论。

---

## 18. 设计决策记录（ADR）

| # | 决策 | 理由 | 状态 |
|---|---|---|---|
| ADR-1 | 核心客户端选 Lettuce | 异步模型健壮、Cluster 支持完善、生态默认 | 已确认 |
| ADR-2 | 组件层统一使用 Lettuce，自研锁等组件并参考 Redisson 成熟语义 | 统一连接与观测体系、依赖更轻；以质量测试承担自研成本 | 已确认（修订） |
| ADR-3 | 共享 core + Boot2/Boot3 双装配壳 | 核心逻辑一份；差异隔离在壳层 | 已确认 |
| ADR-4 | 多实例 = 可选顶层 default + instances 命名实例，可显式指定 Primary；实例级属性全覆盖不继承 | 仅配置 instances 时不误连本机，同时避免"值从哪来"的排查噩梦 | 已确认（评审修订） |
| ADR-5 | API 按数据结构分组 | 对齐 Redis 命令手册，学习成本最低 | 已确认 |
| ADR-6 | 只暴露有预算的 SCAN/集合迭代，不提供 KEYS 或伪装成普通读取的无界 O(N) 命令 | 防止单个危险命令阻塞 Redis 主线程 | 已确认（企业级修订） |
| ADR-7 | 默认序列化器 Jackson（白名单多态校验） | 可读性/调试体验优先，安全默认收紧 | 已确认 |
| ADR-8 | 跨 slot 默认 strict；只读可显式 auto，跨 slot 写必须调用非原子专用 API | 普通 API 默认保护原子性与结果确定性，避免 MSET 部分写入被误判为成功 | 已确认（评审修订） |
| ADR-9 | 不实现 RedLock、不做 MQ、不做分布式事务 | 控制范围，避免误导性抽象 | 已确认 |
| ADR-10 | 运行时动态增删实例第一版不支持 | 避免配置中心联动复杂度 | 已确认 |
| ADR-11 | 默认不重试；读取可显式有限重试，写操作须发送前失败证明，或使用带服务端去重记录的专用写 API 与稳定 token | 最终状态幂等不等于结果/副作用可重放，SET NX/TTL/Lua 等不能按命令名盲目重试 | 已确认（评审修订） |
| ADR-12 | 危险管理命令与业务 API 物理隔离，AdminClient 默认关闭 | 清库类事故必须从 API 层面杜绝 | 已确认 |
| ADR-13 | 优雅停机采用 admission token 与按 workload 配置的 drain 预算，超时显式 LOST/UNKNOWN；共享资源最后关闭 | 固定 5s 无法覆盖真实持锁/阻塞任务；目标是有界、可观测且不中断已接纳内部命令 | 已确认（企业级修订） |
| ADR-14 | 动态配置分两级：参数热更新（v0.2）、连接平滑重建（v0.3） | 重建复杂度高，分期交付；密码轮换不重启是重建的核心驱动力 | 已确认 |
| ADR-15 | Pub/Sub 回调投递独立业务线程池 | 防止业务慢逻辑阻塞 Netty IO 线程拖垮全部连接 | 已确认 |
| ADR-16 | 多实例默认共享 ClientResources，关键实例可配置 dedicated 资源与独立背压域 | 节省线程与控制故障爆炸半径是两个独立目标，提供显式隔离而非虚假保证 | 已确认（企业级修订） |
| ADR-17 | 监控控制台独立可选模块、默认关闭、只读、不做在线命令执行；先 Grafana 模板后控制台 | 复刻 Druid 的观测价值，规避其安全教训；监控采集不得影响业务与 Redis | 已确认 |
| ADR-18 | 参考第三方源码优先学语义后自主实现；直接复制片段保留版权/许可证并记录来源 | 遵守 Apache License 2.0 与 NOTICE 要求，保证开源发布合规 | 已确认 |
| ADR-19 | 配置错误启动失败，Redis 连接失败默认延迟暴露到健康检查；`startup-check` 可选 | 避免暂时性基础设施故障阻塞整个应用发布，同时保留严格启动模式 | 已确认（评审新增） |
| ADR-20 | 幂等采用 PROCESSING/SUCCESS_WITH_RESULT/SUCCESS_WITHOUT_RESULT/EXPIRED_UNKNOWN，处理租约与记录保留分离，事务 afterCommit 才记成功 | 结果未知必须显式对账，不能因 TTL 删除状态或立即释放而制造重复副作用 | 已确认（企业级修订） |
| ADR-21 | 默认读主；从读、跨 slot 拆分、热更新均采用能力白名单 | 显式暴露一致性与部分成功语义，不为便捷牺牲数据正确性 | 已确认（评审新增） |
| ADR-22 | Jackson/Fastjson2/Kryo 位于独立序列化模块，starter 默认传递 Jackson；不内置 JDK 序列化 | 避免 core optional 依赖类加载问题，同时保证开箱即用和反序列化安全 | 已确认（企业级修订） |
| ADR-23 | 普通缓存只承诺最终一致；跨进程旧值防护需显式 versioned 模式与 currentVersion/tombstone | 单纯删除后做版本比较没有比较基准，不能虚假承诺强一致 | 已确认（复审新增） |
| ADR-24 | Lua 默认仅运行预注册审核脚本，安全边界不依赖跨 Redis 版本一致的 ACL 脚本沙箱 | Redis 5/6/7 对脚本内部命令授权语义不同，可信脚本才是可控边界 | 已确认（复审新增） |
| ADR-25 | 所有队列、Pipeline、游标、阻塞池和 drain 都有条数/字节/时间硬上限，不提供 unlimited | 企业级故障期必须可预测地快速失败，不能靠堆内存吸收无限请求 | 已确认（企业级新增） |
| ADR-26 | 组件正确性 keyspace 默认强制 noeviction 预检；严格状态不可与可驱逐业务缓存混用 | 锁、幂等、限流和 BF bitmap 被驱逐会静默破坏语义 | 已确认（企业级新增） |
| ADR-27 | 指标、慢日志、核心告警/runbook、SBOM/签名从首个公开版本交付，关键故障测试是 RC 硬门禁 | 可观测性、安全与可恢复性不是事后增强项 | 已确认（企业级新增） |
| ADR-28 | Boot 2/3 保持独立；Boot 4 仅通过独立 Spring Framework 7 装配实施，发布坐标暂保留 `io.github.<owner>` 参数位 | 复用 core/算法/序列化器，Boot 2/3/4 starter 互斥；Owner/namespace 后续由项目所有者提供，不阻塞设计和编码 | ER-526 已完成 Boot 4.2.0 / JDK 17 本地认证；外部发布边界独立保留 |
| ADR-29 | 2.0 起受支持基线仅为 Boot 4；Boot 2/3 转 legacy 冻结，不进入受支持发布物、不再承诺修复 | 曾判断继续支持将永久阻断发布门禁，选择如实冻结；该判断后来被所有者以多 Starter 全支持目标取代 | **已由 ADR-30 取代（2026-12-23）**；保留历史记录，不再指导构建或发布 |
| ADR-30 | 2.0 起 Boot 2/3/4 三条线均受支持并发布；共享 core + 独立装配/starter；Boot 4 推荐但不强制迁移；漏洞按发布线逐项处置 | 对齐 Druid 等多 Starter 企业组件的主流分包方式，满足老项目继续使用需求；功能兼容与上游安全维护分别陈述，公开升级、依赖隔离或源码修复优先于 VEX/范围规避 | 已确认（2026-12-23 所有者批准）；ER-528 本地实施与验收已于 2026-12-24 完成，ER-510/ER-520 的外部发布边界独立保留 |
| ADR-31 | 采用受保护 `master` + `release/<major>.<minor>.x` + 不可变 RC/GA Tag 的企业级发布模型；候选与正式版本严格区分 | 同一 train 内修复可审计，GA 必须绑定通过全部门禁的候选；避免长期在功能分支发布、随意覆盖 Tag 或把 RC 当成 Central 正式版 | 已确认（2026-12-26 所有者选择）；分支/CI 实施中，真实外部治理和 RC 结果另行记录 |

**ADR-28 / ER-523 评估基线（2026-12-16）**：候选为 Spring Boot **4.2.0**、Spring Framework **7.1.0**、Java **17**，Servlet **6.1**；官方系统要求为 Java 17–27、GraalVM 25+，但本项目只先实测 Java 17，native-image 不在本轮承诺内。候选依赖以 Boot 4.2.0 BOM 为准，不允许为了通过探针而任意挑选其他依赖版本。独立实现必须复用 core/算法/序列化器，而非建立第二套业务逻辑；Boot 2/3/4 starter 互斥，绑定 DTO、条件装配、配置 metadata、AOT 和 consumer 分别验证。

**ER-526 实施授权（2026-12-23）**：项目所有者已明确解除独立实现的暂停决定。固定依赖闭包为 Spring Boot **4.2.0**、Framework **7.1.0**、Spring Data Redis **4.2.0**、Lettuce **7.8.0.RELEASE**、Netty **4.2.20.Final**、Micrometer **1.18.0**、Jackson 3 **3.1.8**，Jackson 2 显式使用 **2.21.8**。本轮只认证 Boot 4.2.0 / Java 17，并验证现有 Jackson 2 envelope 与 Boot Jackson 3 共存；不新增 Jackson 3 序列化器，不外推 Boot 4.0/4.1、其他 JDK 或 native。全部装配、consumer、真实四拓扑和本地质量/发布制品证据已完成，见 `docs/boot4-evaluation.md` 与 `target/er526-final/`；支持声明仍严格限于已认证组合。

**ER-526 互斥装配**：Boot 4 仅提供 `easy-redis-spring-boot4-starter`；Boot 3 starter 与 Boot 4 starter/autoconfigure 的冲突必须在普通启动和 AOT 路径给出可操作失败诊断。正向 consumer 证明只引入目标 starter 时的自动发现、配置、Jackson2/3 共存、AOT 和普通/refresh 运行；既有负向 consumer 继续覆盖 Boot 3-on-Boot 4、直接导入 Boot 3 装配和 AOT 拒绝。首版新增模块保持 API bootstrap，不声称跨版本 Revapi 通过。

**ER-526 实现边界补充**：Boot 4 支持声明必须绑定最终认证证据，不外推到其他 4.x minor、其他 JDK 或 native-image。最终 1127 项反应堆测试只有 Docker 可用时不执行“Docker 不可用”负例这一项环境条件跳过；Boot 3/4 真实 Chrome 冒烟和 Boot 4 四拓扑均实际执行，不能用环境 skip 替代认证。共享 core 的 Micrometer lambda supplier 必须由 binding 强引用保留；Micrometer 对 gauge state 只持弱引用，否则 GC 后 Pub/Sub 或 generation gauge 会返回 NaN。仅按固定 meter 名缓存三个 lambda supplier，不缓存无界请求标签。Boot 4 测试使用 Lettuce 7 的不可变 `RedisURI.builder` 和 URI command timeout，不沿用 Lettuce 6 已移除的 credential/default-timeout setter。

官方依据：[Boot 4.2.0 System Requirements](https://docs.spring.io/spring-boot/system-requirements.html)、[Boot 4.0 Migration Guide](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide)、[Boot 4.2.0 API](https://docs.spring.io/spring-boot/api/java/allclasses-index.html) 与 [Boot 4.2.0 BOM](https://repo1.maven.org/maven2/org/springframework/boot/spring-boot-dependencies/4.2.0/spring-boot-dependencies-4.2.0.pom)。Boot 4.0.10 / Framework 7.0.11 和 4.1.3 仅为官方其他稳定线信息，不在首轮候选范围；Boot 4.2.0 探针结果不得外推到这些版本。

**ER-523 评审结论：** 直接依赖升级不通过。临时适配可编译且 Standalone、Master/Replica、Sentinel 契约通过，但 Lettuce 7 的 Cluster 初始节点连接语义导致现有 fail-fast 配置触发 `ER-CMD-002`；Boot 3/4 又共同暴露 `easyRedisRegistryConfig` instance supplier 的既有 AOT 缺陷。诊断性 `ACCEPT_COMMANDS` 不是修复，不改变断连契约。完整结果见 [Boot 4 独立评估](boot4-evaluation.md)；后续先完成 ER-524 当前线自动发现/AOT、ER-525 Lettuce 7 核心兼容，再由 ER-526 独立实现 Boot 4 装配。当前支持声明不变。

**ADR-30 实施边界（2026-12-23）**：本决策取代 ADR-29 的受支持与发布范围，但不删除其历史记录或既有 Boot 4 证据。`config/release/published-modules.txt` 恢复为 18 个发布条目（BOM + 17 个含 Java/API 或 starter 的模块），四个 Boot 2/3 模块取消 deploy skip 并重新进入 BOM；SBOM、许可证、Trivy、API、可复现构建、consumer 和签名/staging 均按完整发布集合执行。三条线的依赖闭包不同，安全报告必须保留实际组件与版本，不能通过只在 Boot 4 上构建来消除旧线结果。公开兼容补丁优先；无公开补丁的组件必须按“依赖移除/可选能力隔离/可审计源码修复/明确剩余风险”顺序处理。若使用 OpenVEX，只能陈述经源码路径验证的不可达或不可利用结论，且 raw findings 仍完整展示。三条线分别通过真实功能与故障回归后，ER-510 才能关闭；ER-520 仍须独立 RC 复验，真实签名和外部发布未另行授权。

**ADR-30 实施结果（2026-12-24）**：ER-528 已完成18发布项恢复、逐模块 effective 部署策略、三线 consumer/装配/真实故障回归和完整供应链复验；33项目全 reactor 与20项目 quality/release-artifacts 构建通过，78个发布制品双隔离逐字节一致。当前 raw Trivy 为 FS 0 / SBOM 18（16 CVE / 18组件），OpenVEX v2 精确覆盖全部组件，filtered FS/SBOM 与 secret 为0；新增 CVE-2026-47889、CVE-2026-59414 已按官方条件和源码调用面记录，未把 VEX 当作依赖修复。完整证据见 `docs/security/known-vulnerabilities.md` 和 `docs/tasks.md` ER-528。真实签名、Central staging、外部治理和预生产仍未执行，整体发布继续 NO-GO。

**ER-512 多拓扑与 Boot 2 扩展（2026-12-23）**：统一 Git-revision 验收必须分别运行 Boot 2 和 Boot 3 consumer，禁止为了复用代码把两条 Spring 装配线放进同一 classpath。Boot 2 独立 consumer 负责真实 Standalone 的旧写新读、新写旧读、全新旧 JVM 回滚和动态配置 expand-contract；Boot 3 consumer 在既有 serializer/cache/Bloom 兼容断言上扩展为 Standalone、Sentinel、Cluster 三种真实拓扑的五阶段混合版本矩阵。跨 JVM 只传递经过完整字段校验的只读 topology 文件，Sentinel/Cluster 使用测试支持提供的 announced-address 到 host endpoint 映射；任何阶段、拓扑或 revision 缺失都使门禁失败。Cluster 的 string/cache/Bloom 键统一使用 `{er512}` hash tag，只认证同 slot 兼容路径，不把 Bloom 多键脚本包装成跨 slot 能力。Maven 退出码和 Surefire XML 必须同时通过，独立校验器复核每条阶段报告的 side/mode/revision/commit 与最终 true 断言，防止进程失败或报告缺失后误写 PASS。该扩展仍不冒充正式 v1/v2 发布制品或预生产滚动发布证据。

**ER-510 Boot 2 监控响应头缓解（2026-12-23）**：`CVE-2026-22732` 在启用 monitor 且存在 `HttpSecurity` 时有本库配置链。按 Spring 官方 workaround，仅对 `easyRedisMonitorSecurityFilterChain` 的 `HeaderWriterFilter` 启用 `shouldWriteHeadersEagerly`，不修改消费者其他安全链。公开安全链直接引用 `Filter` 子类，因此 `javax.servlet-api` 必须作为 optional compile 依赖供编译和条件装配使用，不能只在 test classpath 存在；optional 不向默认 starter 传递。定向装配与 MockMvc 回归共 8 项通过，同时断言过滤器 eager、CSP 与既有 BASIC/角色授权不变。依赖版本和 Trivy finding 保持不变；真实 Servlet 容器、应用自定义响应头覆盖/删除语义及预生产回归未执行前，只能记为“已实施官方缓解”，不能记为漏洞修复、风险接受或安全通过。

**ER-520 / ER-521 评审与发布草案纪律（2026-12-23）**：RC 评审和 Release Notes 可以先于外部发布参数准备，但文档草案不构成 RC 通过或发布授权。评审必须以唯一候选 Git commit 聚合安全、兼容、故障、性能、soak、文档和生产演练证据；任一硬门禁失败、未执行或只有本地替代证据时，候选状态保持 NO-GO。发布 workflow 要求两个完整 40 位 upgrade commit，new commit 必须等于不可变 release tag 指向的 commit；Boot 2 Standalone 三阶段和 Boot 3 三拓扑五阶段通过后才允许进入签名 staging，任一阶段失败均阻断，证据随 workflow 上传。发布说明必须醒目标注草案、当前 `SNAPSHOT` 坐标、未解决的漏洞与外部阻断，不生成虚假签名、校验值、下载链接或风险接受人。只有项目所有者明确执行发布指令、真实 owner/namespace 与签名凭据就位且 ER-520 通过后，才能运行签名、staging 或公开发布；发布后的仓库查询结果另行记录，不能由本地构建反推。

**ER-532 RC12 发布门禁修复（2026-12-29）**：RC12 无签名候选和正式性能均通过，但 release run `52476521976` 暴露两个独立的发布工程缺陷，签名、升级和 Central staging 均未执行。第一，首个公开版本尚无 stable API 基线时，`previousVersion=NONE` 必须覆盖同一首版的 `2.0.0-SNAPSHOT`、严格正整数编号的 `2.0.0-RC<n>` 与 `2.0.0`，不能因为 RC 编号递增就把首个版本误判为后续版本；`2.0.1`、其他版本线、非 RC qualifier 和非法 RC 编号仍必须拒绝，真实 `previousVersion` 的 Revapi fail-closed 路径不变。第二，可复现双构建已成功不等于证据上传成功；`actions/upload-artifact` 对 `.reproducible-build` 必须显式 `include-hidden-files: true`，签名 job 继续下载同一命名 artifact 并校验 manifest，不得改为忽略缺失证据或把成功构建记作完整 PASS。两项修复必须有独立回归，随后通过新 PR 和 RC13 全量重跑；不得移动 RC12 tag、复用失败候选或仅重跑发布工作流挑选结果。

**ADR-31 版本、分支与候选发布模型（2026-12-26）**：参考 Druid 的“同版本、多 Boot 模块、Git Tag 与 Maven 版本对应”公开实践，但不把 Druid 未公开的内部流程臆造为 GitFlow。本项目采用以下企业级规则：

1. **分支职责**：功能分支（如 `feat/m2-v02`）通过 PR 合入受保护的 `master`，禁止把功能分支直接当发布分支。首个 2.0 候选冻结后，从目标 commit 创建 `release/2.0.x`；该 minor 的 RC、GA 与后续补丁均从这条 release 线产生。`master` 与 `release/*` 禁止直接推送、force push 和删除，外部 required checks 必须真实配置并留证。
2. **版本与 Tag**：当前开发版本为 `2.0.0-SNAPSHOT`。候选依次使用 `2.0.0-RC1`、`2.0.0-RC2`，对应 `v2.0.0-RC1`、`v2.0.0-RC2`；正式版本为 `2.0.0`，对应 `v2.0.0`。`v` 只用于 Git Tag，Maven 坐标不带 `v`。候选内容变化必须递增 RC，禁止移动或复用失败候选的 Tag。GA 后 `master` 进入 `2.1.0-SNAPSHOT`，`release/2.0.x` 进入 `2.0.1-SNAPSHOT`；如尚未规划新功能，master 的下一 minor 也可经新 ADR 调整，不得悄悄停留在已发布版本。
3. **候选晋级**：`release-candidate.yml` 在 `release/2.0.x` 的明确 ref 上运行同一 commit 的完整 Nightly 可复用门禁与正式 5% 性能矩阵，只生成无签名候选证据，不自动创建 Tag、不上传 Central。该工作流通过后才可创建对应 RC Tag；随后使用既有 `release.yml` 对 RC 版本执行真实 GPG/validated staging（`autoPublish=false`）、升级回滚及 RC 评审，但不得把 RC staging 当成 GA 已公开。
4. **正式发布**：只有同一 RC commit 的性能、兼容、故障、soak、安全、签名/staging、生产 GO 和按生效治理模式完成的复核签收（多人双人复核，或单人终责与风险接受放行）全部通过，才能在该 commit 创建 `v2.0.0`。最终 GA 必须重新运行 `release.yml`，其中性能是与签名 staging 并行的硬前置门禁，不能只引用本地或历史通过记录。任何源码变化都回到新 RC；不能为了省去复验而把正式 Tag 打到未认证 commit。
5. **补丁与 hotfix**：严重修复从对应 GA Tag 创建 `hotfix/<version>`，通过同一 RC 流程后发布 `2.0.1` 等 patch，并回合 `release/2.0.x` 与 `master`。普通补丁不更改 Boot 支持线、公共 API 或数据格式；确需破坏性变化必须进入新 major。
6. **坐标与发布边界**：候选 owner 为 `wrqtec`、groupId 为 `io.github.wrqtec`，但在 Central namespace 所有权真实验证前仍是候选值，不得写成已验证。RC 与 GA 的 staging 都保持 `autoPublish=false`；Central Portal 手工发布只允许明确版本 `2.0.0`，不得发布 RC。发布分支、RC Tag 或一次绿色 CI 均不等于上线完成，最终以 Central 可查询制品、签名、校验值和归档证据为准。
7. **性能门禁复验纪律**：干净 Linux CI runner 使用 JDK 17、真实 Docker Redis，通过 `./scripts/verify-performance.sh PT10S PT2S` 执行正式矩阵；对四组 raw/wrapped 场景任一吞吐或 p50 开销 `>=5%` 均失败；三次本地失败记录保留。性能敏感的 core 执行器/传输代码、正式基准或脚本变更在向 `release/2.0.x` 提交 PR 时，必须通过同一脚本的预合并门禁并上传完整 artifact，避免把可在 PR 阶段发现的回归留到不可变候选编号上。预合并 PASS 不替代候选同 commit 复验。失败修复后生成新候选并全量重跑，不通过反复重跑挑选一次绿色样本，也不调整阈值或忽略非 PASS 报告。

### 外部待定参数（不阻塞设计与编码）

1. **发布坐标与品牌所有权**：`groupId` 暂保留 `io.github.<owner>`，GitHub owner/组织与 Maven Central namespace 使用参数位；待项目所有者后续提供真实值后统一替换，不在当前阶段臆造账号或域名。

---

## 19. 规范与参考基线

实现与验收必须以官方规范和已锁定版本源码为准，文档结论不能代替实测：

- Redis：[Commands](https://redis.io/docs/latest/commands/)、[Replication](https://redis.io/docs/latest/operate/oss_and_stack/management/replication/)、[Sentinel](https://redis.io/docs/latest/operate/oss_and_stack/management/sentinel/)、[Cluster specification](https://redis.io/docs/latest/operate/oss_and_stack/reference/cluster-spec/)、[Eviction](https://redis.io/docs/latest/develop/reference/eviction/)、[Programmability](https://redis.io/docs/latest/develop/programmability/)；
- Lettuce：[官方文档与 API](https://lettuce.io/)，重点核对连接状态机、重连、超时、拓扑刷新、背压和 ClientResources 的精确版本行为；
- Spring Boot：[System Requirements](https://docs.spring.io/spring-boot/system-requirements.html)、[Reference Documentation](https://docs.spring.io/spring-boot/index.html)、[Boot 4.0 发布公告](https://spring.io/blog/2025/11/20/spring-boot-4-0-0-available-now/)；
- Micrometer：[Reference Documentation](https://docs.micrometer.io/micrometer/reference/)；
- Testcontainers：[官方文档](https://java.testcontainers.org/)；
- 开源合规：[Apache License 2.0](https://www.apache.org/licenses/LICENSE-2.0) 与被参考实现的 LICENSE/NOTICE。
