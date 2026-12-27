# Easy Redis 实施任务文档

> 上游设计：[design.md](./design.md)
> 当前状态：核心能力已实施并持续验收；安全、真实升级与发布门禁待完成。
> 首版范围：2.0 起同时支持并发布 Spring Boot 2.7 / 3.x / 4.2.0 三条独立 starter（ADR-30），共享 core 与组件；Boot 4 推荐但不强制迁移。Boot 2/Core 为 Java 8 字节码，Boot 3/4 为 Java 17；Boot 4 不外推其他 4.x。
> 发布坐标：暂保留 `io.github.<owner>`，GitHub owner / Maven Central namespace 后续统一替换。

---

## 1. 文档用途与执行规则

本文档将设计拆成可以开发、评审和验收的任务。任务编号在整个项目中保持稳定，后续可直接用于分支、提交、Issue、测试报告和发布检查单。

### 1.1 任务状态

- `[ ]`：未开始；
- `[x]`：实现、测试、文档和评审全部完成；
- 阻塞任务保持 `[ ]`，并在任务下记录阻塞原因，不能用勾选表示“部分完成”；
- 每个任务开始时应补充负责人和关联变更，完成时补充验证结果；本文不预设人员和时间估算。

### 1.2 实施约束

1. **设计是行为基线**：实现与设计冲突时，先确认是实现错误还是设计需要变更；后者必须同步修改 `design.md`、相关 ADR 和本任务文档。
2. **测试与实现同任务交付**：核心状态机、并发、故障和自动装配行为不得先写实现、后补一个“统一测试阶段”。
3. **企业能力前置**：有界资源、超时、优雅停机、指标、慢日志、核心告警、安全和供应链从 M1 开始交付，不在 v1.0 前临时补做。
4. **公共演进规则**：公共 API、配置和序列化格式采用 expand-contract；破坏性变更只能进入新的 major 版本。
5. **不静默降级测试**：环境不满足导致测试跳过时必须明确记录；作为发布门禁的测试不得以 skipped 代替 passed。
6. **每个里程碑都可构建、可测试、可演示**：不要等所有组件完成后才打通四种 Redis 部署模式和 Boot2/Boot3 装配。

### 1.3 统一完成定义（DoD）

每个开发任务只有同时满足以下条件才能勾选：

- 实现符合 `design.md`，公共行为有单元测试或契约测试；
- 涉及并发、网络、连接或状态机的任务有对应故障注入测试；
- Boot 相关任务在各自受支持的 Boot 2.7 / Boot 3.5.16 / Boot 4.2.0 线验证；共享 core 或组件变更必须重跑三条线的装配、consumer 和适用故障回归（ADR-30），不得只以 Boot 4 结果替代；
- core 与组件算法保持 JDK 8 API/字节码约束，Spring 集成只存在于对应装配壳；
- 新配置有元数据、默认值、校验、脱敏和失败提示；
- 新队列、定时器、线程池和缓存有容量、生命周期、取消与泄漏测试；
- 新指标使用固定 tag 白名单，日志不包含密码、完整 key/value 或高基数标签；
- 更新 Javadoc、配置参考、示例和必要的 runbook；
- 格式化、静态检查、依赖检查和模块测试通过。

---

## 2. 里程碑总览与依赖

| 里程碑 | 对应版本 | 主要交付 | 前置条件 | 退出门禁 |
|---|---|---|---|---|
| M0 | 工程基线 | Maven 多模块、构建、CI、测试基础设施、规范 | 无 | 空模块可构建；四模式测试环境可启动；质量工具可运行 |
| M1 | v0.1 | 四模式核心客户端、多实例、完整 Ops、序列化、Boot2/Boot3、核心企业能力 | M0 | 核心 TCK 四模式通过；背压/停机/安全/观测有实测；示例可运行 |
| M2 | v0.2 | 自研锁、限流、参数热更新、追踪、降级、Grafana | M1 | 锁和限流并发/故障套件通过；热更新失败可回滚；看板可用 |
| M3 | v0.3 | 幂等、BF、多级缓存、连接代次重建、热 key、多租户示例 | M2 | 组件异常状态闭环；旧 generation 有界退出；缓存重建有专项验证 |
| M4 | v0.4 | 默认关闭的只读监控控制台 | M3 | 鉴权/只读/采集预算通过；不伪装成集群聚合监控 |
| M5 | v1.0 | API 冻结、全兼容认证、24h soak、性能、安全、升级与正式发布 | M1–M4 | 所有 RC 硬门禁通过；无未接受的阻断缺陷 |

### 可并行工作流

- M0 完成后，core 配置/连接层与 serializer SPI 可以并行；
- EasyRedisClient、Ops SPI 和自动装配契约稳定后，Boot2/Boot3 两个装配壳可以并行；
- M1 核心客户端稳定后，锁与限流可并行开发；
- M2 后可并行开发幂等、BF 和缓存，但三者共享的 Lua、KeyCodec、序列化和 WorkScope 不得各自复制一套；
- 监控控制台依赖稳定的指标目录、健康模型和采集接口，不应在 M1 前提前建设。

### 关键任务依赖链

- `ER-001 → ER-002/003/004 → ER-005/006`：先建立模块与工具链，再让 CI 和发布检查实际运行；
- `ER-007 → ER-008 → ER-150`：测试拓扑先于跨模式 TCK，再形成可运行示例；
- `ER-100 → ER-101 → ER-102 → ER-140/141/142`：不可变 core 配置先于 Boot 绑定与动态 Bean 注册；
- `ER-103/104 → ER-105 → ER-106/107/108`：异常与资源策略先于连接工厂，再实现背压和重试；
- `ER-110/111 → ER-112/113/114 → ER-120`：Key 与序列化契约先于数据结构 Ops；
- `ER-105 + ER-110 → ER-121/122/123/124/125`：多 key、Pipeline、SCAN、Lua 和事务共享同一连接与 KeyCodec；
- `ER-104/105 → ER-127 → ER-133/144`：WorkScope 先于停机和 Boot 生命周期联动；
- `ER-130/131/132 → ER-224 → ER-400～405`：指标/健康先于 Grafana，再建设独立监控控制台；
- `ER-120 + ER-124 + ER-126 + ER-127 → ER-200～205/210～212`：锁和限流复用核心 Lua、Pub/Sub 与工作作用域；
- `ER-220/221 → ER-330/331`：先完成白名单参数热更新，再实现整代连接平滑重建；
- `ER-200～205 → ER-300～303/320～324`：锁验证经验与 WorkScope 成熟后再叠加高级组件，不复制第二套生命周期。

---

## 3. M0 —— 工程与质量基线

### 3.1 多模块与工具链

- [x] **ER-001 创建 Maven 父工程与模块骨架**
  建立 parent、bom、core、三个 serializer、Boot2/Boot3 autoconfigure 与 starter、lock、cache、monitor、examples、docs。
  **验收**：模块依赖方向与设计一致；starter 保持薄封装；core 无 Spring 依赖。

- [x] **ER-002 配置多 JDK 编译与依赖管理**
  core/算法模块使用 `--release 8`，Boot3 壳使用 Java 17；Lettuce 6.1 公共 API 为编译基线，两条 Boot 运行线分别链接测试。
  **验收**：误用高版本 JDK API 会构建失败；发布 BOM 只管理本项目模块，不强制覆盖用户 Boot/Lettuce/Netty 版本。

- [x] **ER-003 建立格式、架构和二进制兼容检查**
  接入 spring-javaformat、Checkstyle、ArchUnit、Revapi/Japicmp；增加可选 JPMS 与 AOT 处理边界。
  **验收**：跨层依赖、公共 API 基线和格式违规可被 CI 检出。

- [x] **ER-004 建立许可证和第三方来源管理**
  添加 Apache-2.0、NOTICE、源码头模板和依赖许可证清单；记录 Redisson 等仅参考语义的来源，直接复制片段必须单独审查。
  **验收**：发布物许可证完整，第三方来源可追溯。

### 3.2 CI、供应链与测试设施

- [x] **ER-005 建立 CI 工作流**
  覆盖编译、单元测试、格式、架构、依赖漏洞、SBOM 和测试报告；支持 JDK 8/17/21/25 分线任务。
  **验收**：PR 快速检查与每日全量测试分离；失败日志和测试报告可下载。

- [x] **ER-006 建立可复现构建、SBOM 与签名流水线**
  接入 CycloneDX、发布签名、可复现构建检查和 Central 发布前 staging 验证。
  **验收**：同一源码产物可复现；SBOM、签名和 staging 检查从 M1 起可实际执行。

- [x] **ER-007 建立 Redis 测试基础设施**
  Testcontainers 提供 standalone、一主两从三 Sentinel、三主三从 Cluster、Master-Replica 和 Toxiproxy 测试夹具。
  **验收**：测试可重复创建/销毁环境，支持 kill master、断连、延迟、分区、reshard；失败保留拓扑和日志。

- [x] **ER-008 建立跨模式契约测试框架**
  将同一套 API 契约运行于四种部署模式，同时允许 Cluster/Sentinel 等模式专属断言。
  **验收**：新增 Ops 测试能自动覆盖所有支持模式，不能用“同接口”掩盖行为差异。

- [x] **ER-009 创建文档与示例骨架**
  建立 `docs/config.md`、`docs/components.md`、`docs/release.md`、迁移文档和 examples 导航。
  **验收**：文档中的代码示例可由编译或冒烟测试校验；占位发布坐标集中管理。

**M0 退出检查**：CI 全绿；core JDK8 检查生效；四种 Redis 测试拓扑和 Toxiproxy 可用；质量与发布工具不是只有配置占位而未执行。

---

## 4. M1 —— v0.1 核心客户端与 Spring Boot Starter

### 4.1 配置、实例模型与基础设施

- [x] **ER-100 实现不可变 core 配置模型**
  实现四模式、optional default、命名实例、Primary、连接/超时/容量/TLS/凭据配置；Boot 绑定 POJO 在 core 构造入口一次性转换。
  **验收**：core 无 `Environment/Binder`；map 与 mutable pool 参数处理明确，运行期对象不可被外部配置修改。

- [x] **ER-101 实现统一配置规范化与失败码**
  校验实例名、保留名、database、Cluster 限制、Sentinel 双凭据、timeout/capacity 范围；支持注解时间字符串。
  **验收**：所有失败使用稳定错误码与人话提示；只配置 `instances` 时不创建 default，不误连 127.0.0.1。

- [x] **ER-102 实现 InstanceContext 与 InstanceRegistry**
  建立统一实例视图、global/实例级定制器合并和生命周期归属。
  **验收**：专属定制器优先且不会被全局默认覆盖；实例名和 Primary 解析有完整单测。

- [x] **ER-103 实现统一异常与结果未知模型**
  建立 EasyRedisException、连接/超时/序列化/跨 slot/部分成功异常，保留 cause 和脱敏上下文。
  **验收**：明确区分未执行、已执行和结果未知；异常不泄露凭据或完整数据。

- [x] **ER-104 实现 ClientResources 生命周期策略**
  支持 shared/dedicated、有界 EventLoop 和引用计数；外部注入资源由外部管理。
  **验收**：多实例启动/关闭/重建后无线程和 EventLoop 泄漏；压力测试覆盖共享资源关闭顺序。

- [x] **ER-105 实现四种模式的 EasyRedisConnectionFactory**
  配置错误快速失败，Redis 暂时不可达默认延迟建连；默认读主，显式只读 replica 才允许最终一致读取。
  **验收**：Standalone/Sentinel/Cluster/Master-Replica 均通过真实连接测试；MOVED 与 ASK 语义正确；TLS 默认启用主机名验证，业务与 Sentinel 凭据分离且日志脱敏。

- [x] **ER-106 实现背压、字节预算和调用方取消语义**
  实现 max-inflight-commands=1024、max-waiting-commands=1024、max-queued-command-bytes=64MiB；调用方 Future 超时只取消结果等待。
  **验收**：只有底层命令终态或连接关闭才释放 permit/字节；饱和快速失败并计数，不会内存无界增长。

- [x] **ER-107 实现独立连接与拓扑维护**
  阻塞命令使用独立池（默认 4）；Pub/Sub 使用专用连接；实现周期拓扑刷新和必要告警。
  **验收**：BLPOP、慢订阅、拓扑变化不会占死普通命令；资源均有上限和关闭路径。

- [x] **ER-108 实现命令重试矩阵**
  默认不重试；读取显式开启有限重试并共享总 deadline，写操作仅在能证明发送前失败时按策略处理。SET NX/PX、带 TTL 写、Lua、Pipeline 和跨 slot 多 key 默认不重试。
  **验收**：Lettuce/封装层不会自动重放结果未知命令；普通 INCR/LPUSH 不会因附加 token 被误标为幂等，专用去重写 API 必须具有真实服务端去重记录后才能声明可重试。

### 4.2 Key、序列化与安全基线

- [x] **ER-110 实现 KeyCodec 与 channel codec**
  所有 key 入口统一编码，覆盖 Ops、Pipeline、SCAN MATCH、事务、组件和脚本 KEYS；租户上下文必须显式传播。
  **验收**：相同逻辑 key 在所有入口生成相同物理 key；glob 特殊字符处理有测试；channel prefix 独立配置。

- [x] **ER-111 实现序列化 SPI 与 SelfDescribing 能力**
  分离普通序列化和自描述反序列化；定义 null、缺失、空 byte[] 和异常语义。
  **验收**：SPI 不绑定 Spring Data；实现不可变且线程安全；缓存 NULL envelope 与普通空值无歧义。

- [x] **ER-112 实现 Jackson 默认序列化模块**
  提供白名单多态、显式 Class/TypeRef 读取和格式版本信息；Boot starter 默认传递匹配版本 Jackson。
  **验收**：常见 JDK 类型、泛型和多态 golden fixtures 通过；不可信输入不能绕过白名单。

- [x] **ER-113 实现 Fastjson2 与 Kryo 可选模块**
  独立条件装配，不让缺失可选类导致共享配置类加载失败。
  **验收**：三实现运行相同契约；兼容性边界和安全限制有文档。

- [x] **ER-114 建立序列化兼容与迁移工具**
  实现旧读新写、格式识别、golden fixtures、指标与回滚方案；缓存 NULL 携带版本。
  **验收**：升级/回滚测试覆盖跨版本数据；禁止无迁移方案热切换序列化器。

- [x] **ER-115 实现防呆与 AdminClient 隔离**
  不提供 KEYS；其他 O(N) 危险命令默认禁用；实现 SCAN、TTL off/warn/reject、BigKey 告警和默认关闭的 AdminClient。
  **验收**：危险操作不能通过普通 Ops 绕过；TTL PRESERVE/REFRESH 语义和脱敏日志有测试；管理操作记录 INTENT/OUTCOME，principal 通过安全 SPI 提供且不采集原始凭据。
  **范围说明（4.2 审查 H-3）**：本任务交付策略模型（`TtlPolicy`/`BigKeyPolicy`）与管理面（AdminClient/审计/默认关闭）。TTL PRESERVE（KEEPTTL）/REFRESH 与 BigKey 检查的执行钩子随 ER-120 Ops 层落地，届时补语义测试与"Ops 不可绕过"测试，未补齐前 4.3 不得签核。

### 4.3 核心操作 API

- [x] **ER-120 实现同步/异步 EasyRedisClient 与数据结构 Ops**
  覆盖 String/Hash/List/Set/ZSet/HyperLogLog/Geo 及 key 通用操作，统一 null、缺失、TTL 和异常行为。
  **验收**：同步 API 优先，async 返回组合 Future；四模式契约测试通过。

- [x] **ER-121 实现 Cluster 跨 slot 策略**
  默认 strict；auto 仅只读白名单，MGET 保持入参顺序；跨 slot 写只通过显式非原子 API。
  **验收**：部分写入抛 PartialMultiKeyException，禁止整批重放；hash tag 和结果顺序有专项测试。

- [x] **ER-122 实现 Pipeline**
  使用独占连接，收集异步句柄、关闭 autoFlush、统一 flush、总 deadline，finally 恢复并归还连接；默认最多 1000 命令/8MiB。
  **验收**：无逐条同步 await；Cluster 部分结果可定位；调用方超时不会提前释放资源许可。

- [x] **ER-123 实现 Cluster 复合 SCAN 游标**
  游标包含节点、游标和拓扑 epoch，允许重复、只扫 master；默认 idle 30s、absolute 10min。
  **验收**：拓扑变化、游标过期和旧 generation 退出行为明确；不会静默换节点集合或丢游标状态。

- [x] **ER-124 实现可信 Lua 与 ScriptManager**
  默认仅预注册审核脚本，KEYS 同 slot，EVALSHA 按节点缓存并在当前节点处理 NOSCRIPT；任意 EVAL 默认关闭。
  **验收**：脚本内部命令经过审核，不能靠 ACL 假设绕过安全边界；Cluster 节点切换有实测。

- [x] **ER-125 实现 MULTI/EXEC 边界**
  事务使用独占连接，同 slot，明确 Redis 无回滚；禁止回调内混入共享连接命令。
  **验收**：排队错误、执行错误和连接中断结果可区分，连接必定归还。

- [x] **ER-126 实现 Pub/Sub 核心容器**
  使用专用连接、独立有界业务线程池（默认队列 1024）、同 channel 保序分区和 ErrorHandler；定义普通监听/锁唤醒/缓存失效各自的队列溢出策略。
  **验收**：慢监听不阻塞 Netty IO；背压拒绝、丢弃和重订阅窗口有指标与日志。

- [x] **ER-127 实现 WorkScope / WorkToken**
  公开 openScope、run/call/close 和显式异步 capture；所有组件工作统一归属实例与作用域。
  **验收**：异步传播可编译且不过度自动猜测；嵌套、异常、重复 close 和泄漏有测试。

### 4.4 可观测性、健康和停机

- [x] **ER-130 实现 Micrometer 指标目录**
  提供命令 Timer、连接池 Gauge、慢命令 Counter、背压/队列/订阅/资源指标和可选延迟直方图。
  **验收**：tag 只来自固定白名单；P99 来源真实直方图；关闭 Micrometer 时不影响核心运行。

- [x] **ER-131 实现慢日志、核心告警规则与 runbook**
  记录实例/命令/耗时和脱敏 key 模式或哈希；提供核心 Prometheus 告警和处理手册。
  **验收**：无完整 key/value；告警经过模拟触发验证，不是未测试的 YAML 摆设。

- [x] **ER-132 实现分层健康检查**
  Standalone/Sentinel 检查短超时 PING；Cluster 检查 master、slot 覆盖和拓扑；结果限频、缓存并限制并发。
  **验收**：PING 不被当作 Cluster 全可用；details 不泄露地址和凭据。

- [x] **ER-133 实现有界优雅停机**
  与 Web 停机 phase 联动：摘流量→停止订阅/入队→stopAccepting→drain→超时强制收尾→释放资源；默认 drain 30s。
  **验收**：已接纳任务可继续，未接纳任务明确拒绝；监听未完成数、锁 LOST 和资源关闭可观测。

### 4.5 Boot2/Boot3 自动装配

- [x] **ER-140 实现两套配置绑定与自动装配注册**
  分别使用 Boot2 `spring.factories` 和 Boot3 `AutoConfiguration.imports`，共享不可变 core 转换入口。
  **验收**：两条线均通过 ApplicationContextRunner；Boot4 环境给出明确不支持提示。

- [x] **ER-141 实现延迟 FactoryBean 与注入模型**
  default、命名实例和 Primary 别名按规则注册；同类型别名与 Primary 属性不重复冲突。
  **验收**：Redis 不可达时仍可装配并执行 Binder；Qualifier、Primary、ObjectProvider 和循环依赖场景有测试。

- [x] **ER-142 实现条件装配、定制器和 FailureAnalyzer**
  `easy.redis.enabled=false` 可禁用；全局/实例 SPI 分层合并；序列化、连接和组件条件装配可覆盖。
  **验收**：用户定制不会被 ConditionalOnMissingBean 错杀；配置异常转换为可行动建议。

- [x] **ER-143 生成完整配置元数据与启动摘要**
  提供 IDE 补全、默认值、废弃项、嵌套 instances 示例和脱敏摘要。
  **验收**：Boot2/Boot3 元数据均可用；密码、sentinel 密码、URI 凭据不会出现在日志。

- [x] **ER-144 接入 readiness 与 SmartLifecycle**
  支持 critical-aware readiness：critical DOWN/UNKNOWN→503，DEGRADED/noncritical→200；默认不接 liveness。
  **验收**：健康摘要保持原生类型；停机顺序与 ER-133 一致，Web 仍在处理的请求不会提前失去 Redis。

- [x] **ER-145 实现 @RedisListener Spring 集成**
  注册注解处理器、实例选择、类型反序列化和 ErrorHandler；校验方法签名和代理限制。
  **验收**：同 channel 保序、异常隔离、默认/命名实例和停机行为均有装配测试。

### 4.6 M1 集成与发布门禁

- [x] **ER-150 建立四模式核心 TCK 和 examples**
  examples 至少包含最简单实例、命名多实例、Cluster、Pub/Sub、Pipeline 和 graceful shutdown。
  **验收**：示例可实际启动；TCK 覆盖所有 Ops 和统一异常/序列化契约。

- [x] **ER-151 执行 M1 故障与安全验收**
  覆盖 Redis 未启动、超时但已执行、重连风暴、队列饱和、TLS/ACL、停机 drain 和资源泄漏。
  **验收**：无未解释的连接/线程泄漏；背压与 UNKNOWN 行为符合设计。

- [x] **ER-152 准备 v0.1 发布候选**
  完成快速开始、配置参考、限制说明、核心告警/runbook、SBOM、签名、staging 和发布检查单。
  **验收**：从空环境按文档可复现构建与运行；所有 v0.1 门禁有真实报告。

---

## 5. M2 —— v0.2 锁、限流与运行时可调能力

### 5.1 分布式锁

- [x] **ER-200 实现锁存储与原子 Lua**
  单锁使用单 Hash，owner token、重入计数、租约和可选 fencing 同事务处理；重入不重复 INCR fencing。
  **验收**：首次获取/重入/续期/解锁脚本通过原子性与 Cluster 同 slot 测试。

- [x] **ER-201 实现锁会话状态机**
  实现 ACQUIRING/HELD/LOST/RELEASE_UNKNOWN/RELEASED；固定租约按 Redis 时间和本地单调 deadline 到期转 LOST。
  **验收**：超时、GC 停顿、误释放、重入顺序和 RELEASE_UNKNOWN 对账路径有对抗性测试。

- [x] **ER-202 实现有界共享 watchdog**
  单 scheduler 按到期时间管理全部锁，支持取消、失续通知和停机归属；不得每锁创建线程。
  **验收**：大量锁下线程数稳定；Redis TIME 漂移、失续和任务未结束均有测试。

- [x] **ER-203 实现等待与唤醒**
  先订阅再尝试获取，Pub/Sub 丢消息时有定时复查；共享订阅连接和有界等待者，不每 waiter 建连接。
  **验收**：高竞争下无惊群、订阅泄漏和永久等待；等待超时可取消并释放资源。

- [x] **ER-204 实现锁程序化 API 与 @EasyLock**
  提供 `Optional<LockHandle>`、显式 fencing 配置、LockFailureHandler 和 AOP order；fail-closed 为默认。
  **验收**：try-with-resources 无未持锁执行窗口；自调用、事务顺序、SpEL 和命名实例有测试。

- [x] **ER-205 执行锁专项故障套件**
  覆盖互斥、固定租约自然到期、续期失败、停机超时、主从切换、进程崩溃、长 GC 和多进程竞争。
  **验收**：不能保证互斥的路径进入 LOST/告警；文档明确 fencing 必须由被保护资源验证。

### 5.2 限流

- [x] **ER-210 实现定点数令牌桶与可选精确滑窗**
  使用 Redis TIME、Lua 原子计算、capacity/burst、参数 generation；不用未经论证的近似算法冒充精确窗口。
  **验收**：定点运算边界、并发精度、时钟和 Cluster 单 key 测试通过。

- [x] **ER-211 实现 @RateLimiter 与故障策略**
  支持 SpEL、命名实例、fail-open/fail-closed、RateLimitRejectHandler 和固定 AOP 顺序。
  **验收**：Redis 作用域内共享计数；故障切换丢窗口和 fail-open 风险有显式文档与指标。

- [x] **ER-212 执行限流精度与故障测试**
  覆盖 burst、时间回拨、主从切换、脚本重载、参数变更和高并发。
  **验收**：算法结果与模型误差在声明范围内；失败路径不静默放行。

### 5.3 热更新、追踪与降级

- [x] **ER-220 实现参数热更新端口**
  仅白名单参数允许热更新；通过不可变 InstanceRegistry 替换、listener 通知和失败回滚。
  **验收**：更新顺序、并发更新、非法值、回滚和事件丢失有测试；不支持动态增删实例。

- [x] **ER-221 实现共享 ClientResources 动态重建**
  参数更新影响共享资源时先构建候选资源，成功后原子替换，失败保留旧资源。
  **验收**：部分实例更新失败不会留下半套共享 EventLoop；引用计数无泄漏。

- [x] **ER-222 实现 Boot2/Boot3 Observation/Brave 适配**
  分版本接入链路追踪，span 属性采用低基数白名单。
  **验收**：同步、异步、监听和组件调用的上下文传播正确；无 key/value 高基数标签。

- [x] **ER-223 实现可选 Resilience4j 与降级 SPI**
  熔断器独立模块，RedisFallbackHandler 不默认返回 null 或伪装成功。
  **验收**：降级是显式业务选择；配置和测试覆盖 fail-open/fail-closed 与恢复路径。

- [x] **ER-224 提供 Grafana Dashboard 和组件告警**
  建立连接、延迟、慢命令、池、锁、限流和背压看板；组件告警随对应组件交付。
  **验收**：看板查询与实际指标目录一致，使用测试数据验证。

- [x] **ER-225 执行 v0.2 发布验收**
  汇总锁/限流报告、热更新、追踪、看板、资源泄漏和文档。
  **验收**：锁和限流故障套件全部通过，新增能力在 Boot2/Boot3 均验证。

---

## 6. M3 —— v0.3 高级组件与连接代次重建

### 6.1 幂等

- [x] **ER-300 实现幂等状态存储与请求指纹**
  使用 owner token、请求指纹、processingUntil、retention 和 Lua 原子状态迁移。
  **验收**：同 key 不同指纹拒绝；占位有效期、保留期和结果 TTL 不混用。

- [x] **ER-301 实现四状态与事务同步**
  支持 SUCCESS_WITH_RESULT、SUCCESS_WITHOUT_RESULT、PROCESSING、EXPIRED_UNKNOWN；SUCCESS 只在事务 afterCommit 写入。
  **验收**：回滚、外围事务、方法返回但提交失败、结果未知和保留期清理均有测试。
  **2026-12-17 复核**：修复加入真实外围事务时 afterCommit 合法延后却被内层误报 COMMIT_UNKNOWN 的缺陷；pending 时返回 PROCESSING 快照，并要求本次回调确实执行且 afterCommit 已注册，自定义事务适配器跳过回调仍保持 UNKNOWN。Boot2/3 代理事务测试、Standalone/Cluster 各 11 项真实 Redis 契约及完整质量/Docker reactor 通过。

- [x] **ER-302 实现可选结果缓存与 @Idempotent**
  结果缓存可关闭，明确容量、大小、TTL 和序列化限制；默认失败保留占位，RELEASE 仅用于无副作用业务。
  **验收**：PROCESSING 超时默认返回需对账，不自动重跑；主从切换丢状态仍要求业务唯一约束。

- [x] **ER-303 执行幂等专项故障测试**
  覆盖重复并发、超时、事务回滚、afterCommit 失败、状态丢失、结果缓存故障和人工对账。
  **验收**：任何路径都不宣称绝对 Exactly-Once；UNKNOWN 可查询、可告警、可处理。

### 6.2 布隆过滤器

- [x] **ER-310 实现 BF 元数据与基础算法**
  元数据和 bitmap 同 slot，固定预期容量、误判率、hash 版本和 generation；禁止换参数解释旧位图。
  **验收**：数学参数、序列化、误判率抽样和容量告警有测试。

- [x] **ER-311 实现 BF 双过滤器重建**
  generation 驱动双写，从进入 DUAL_WRITING 到 active CAS 成功全程双写；快照/CAS/旧读者退出有明确状态。
  **验收**：任何失败都不能提前停止双写；重建中途崩溃可恢复，旧读者有界退出。

- [x] **ER-312 执行 BF 重建与一致性测试**
  覆盖灌入、容量耗尽、并发 add、重建、回滚、进程中断和参数版本不匹配。
  **验收**：不引入不可接受的假阴性；不支持删除和误判语义写入文档。

### 6.3 多级缓存

- [x] **ER-320 实现 Caffeine + Redis 缓存引擎**
  实现本地短 TTL、远端 TTL 抖动、带版本 NULL envelope、本地 single-flight 和 WorkScope 归属。
  **验收**：本地互斥只承诺进程内；Caffeine expireAfterWrite 上界、空值与雪崩测试通过。

- [x] **ER-321 实现普通缓存失效流程**
  DB 提交后失效 Redis/本地并广播；明确 Pub/Sub 丢失和旧值回填窗口，不宣称强一致。
  **验收**：普通 cache-aside 竞态有对抗性测试，延迟二次失效如保留必须有可验证边界。

- [x] **ER-322 实现 versioned 缓存和 reconciler**
  currentVersion/tombstone 与值同 slot，Lua 校验数据源版本；tombstone TTL 覆盖最大在途加载窗口。
  **验收**：版本写入失败、过期、Redis 故障和空值版本均进入明确降级/告警路径。

- [x] **ER-323 实现 @EasyCacheable、VersionExtractor 与缓存 AOP**
  支持 SpEL version、实例选择、缓存相关注解和固定 order；无版本时只运行普通最终一致模式。
  **验收**：跨进程旧值回填、tombstone 失效、事务顺序和版本提取失败有专项测试。

- [x] **ER-324 执行缓存故障与一致性验收**
  覆盖穿透、击穿、雪崩、失效广播丢失、数据库回滚、旧加载回填和 reconciler 恢复。
  **验收**：文档、指标和实际行为一致，不将最终一致包装成严格正确。

### 6.4 连接代次、热 key 与多租户

- [x] **ER-330 实现稳定 Client 门面下的 generation 路由**
  普通命令切新代；Pipeline/SCAN/阻塞调用固定旧代；旧代有最大保留时间和引用计数。
  **验收**：直接注入的 client 也能使用新代；旧凭据不会无限保留。

- [x] **ER-331 处理各资源类型的代次退出**
  SCAN 游标超时失效并重扫；锁超期 LOST；Pub/Sub 重订阅记录丢失窗口；连接 drain 后关闭。
  **验收**：所有资源都有有界退出和指标；禁止为等待永久任务无限延长旧代。

- [x] **ER-332 实现热 key 采样与治理入口**
  滑动窗口/TopN 低开销采样，日志使用 key 模式或哈希，指标只按实例/namespace 聚合。
  **验收**：采样开销有基准；key 不进入 metric tag；可关联本地缓存/拆 key 指南。

- [x] **ER-333 提供多租户完整示例**
  展示动态前缀、异步显式传播、实例隔离和运维注意事项。
  **验收**：跨线程/异步边界不会串租户；逻辑前缀不被描述成安全授权边界。

- [x] **ER-334 执行 v0.3 发布验收**
  汇总幂等/BF/缓存状态机报告、配置重建、资源泄漏、热 key 和文档。
  **验收**：所有异常状态闭环；旧 generation 退出与 Pub/Sub 丢失窗口有真实报告。

---

## 7. M4 —— v0.4 只读监控控制台

- [x] **ER-400 建立独立 monitor 模块和强制装配条件**
  默认关闭，仅在 Web 环境、显式启用且配置 Spring Security/鉴权角色后装配；Boot2/Boot3 Web 适配分离。
  **验收**：默认依赖不会改变业务 Web 行为；无安全角色时拒绝启用而非裸奔启动。

- [x] **ER-401 实现服务端只读采集器**
  使用独立 ACL 账号和连接，限制 INFO/CLUSTER/SENTINEL 采集频率、并发和超时；主业务故障时采集隔离失败。
  **验收**：采集预算和 critical 策略有测试；监控不能拖垮业务或 Redis。

- [x] **ER-402 实现客户端指标与短窗口趋势接口**
  对齐 Micrometer 指标目录、慢命令、热 key、BigKey 和本地环形缓冲。
  **验收**：页面明确标记单进程/单实例视图，不伪装成整个应用集群的聚合数据。

- [x] **ER-403 实现静态单页与只读 REST API**
  提供总览、节点、Cluster、Sentinel、客户端视图和趋势；不提供任意命令、写操作或敏感配置。
  **验收**：鉴权、CSRF/XSS、只读和敏感字段测试通过；禁止公网暴露写入部署文档。

- [x] **ER-404 验证看板、告警和 runbook**
  监控页面与 Grafana 使用同源指标，明确各自适用场景和差异。
  **验收**：没有重复建设出互相矛盾的指标定义；告警链接到处理手册。

- [x] **ER-405 执行 v0.4 发布验收**
  完成安全测试、采集开销、浏览器冒烟、Boot2/Boot3 和文档。
  **验收**：默认关闭、鉴权、只读、采集预算及单进程视图说明全部通过。

---

## 8. M5 —— v1.0 稳定化与正式发布

### 8.1 兼容、故障与性能认证

- [x] **ER-500 执行完整兼容矩阵**
  对 JDK 8/17/21/25、Boot 2.7/3.x、Redis 5/6/7/8 和 Lettuce 受支持组合逐项认证；每个 Redis 大版本分别验证 ACL/Lua 行为。
  **验收**：文档只列实测组合；不支持项明确说明，不写“理论支持”；Boot4 不在首版矩阵。

- [x] **ER-501 执行全量故障注入矩阵**
  覆盖断连、慢节点、超时但已执行、分区、Sentinel 切换、reshard/MOVED/ASK、背压、停机和配置重建。
  **验收**：每条路径验证状态、结果、指标和资源回收；结果未知不能伪装成失败或成功。

- [x] **ER-502 执行多进程与 24h soak**
  多进程压测锁、幂等和缓存；长时间运行连接重建、订阅、watchdog、扫描和指标采集。
  **验收**：无线程/连接/定时任务/订阅/内存泄漏；指标和资源曲线稳定，失败有归档报告。

- [x] **ER-503 执行 JMH 与真实负载性能验收**
  固定 Lettuce/JVM/预热/负载，分别评估单命令、Pipeline、序列化、锁、缓存和观测开销。
  **验收**：核心封装相对原生 Lettuce 的目标开销 <5%；不适用场景说明基线和原因，不用单一数字掩盖回归。

### 8.2 安全、兼容演进与文档

- [ ] **ER-510 完成安全与供应链验收**
  执行依赖漏洞、密钥泄露、许可证、SBOM、签名、可复现构建和 staging 验证。
  **验收**：高危漏洞有修复或正式风险接受记录；发布产物来源和签名可验证。
  **当前进度（2026-12-22）**：CycloneDX 1.6 SBOM 验证通过；`f9651c9` 的双隔离构建中 117 个发布制品逐字节一致。JDK 17 重建 SBOM 后使用 Trivy 0.58.1 完整复扫，SBOM 仍有相同 15 条 HIGH/CRITICAL（Boot 2 线 13、Boot 3 线 2），FS 为 0；首次冷启动 FS 的 5 条均为 SBOM 子集，独立重复复扫与完整复扫报告逐字节一致。Trivy 包装脚本除既有 `--exit-code 1` 修复外，本次又修复 FS 失败导致 SBOM 未执行的问题，现始终分别执行、检查报告并汇总退出状态，负例契约通过。Security 报告所列 5.7.16 / 5.8.18 在公开仓库不存在，未修改依赖、未接受风险。新增聚合 SBOM 许可证政策门禁，根组件和 112 个依赖共 113 项通过，缺失、未知、不合规许可证及非法/不合规表达式均 fail-closed，PR/Nightly/Release 已接线并上传报告；发布链路 Shell 的 Git 可执行位也已修正并纳入回归检查。漏洞处置、真实签名和 Central staging 仍未完成，不能销账；许可证通过不替代法律审查。复扫证据：`target/er510-review-20261222-complete.log`、`target/er510-review-20261222-complete/`。

  **当前进度（2026-12-23）**：14个 CVE / 15个组件命中已逐项关联官方公告、当前源码条件和消费者措施。`docs/security/easy-redis.openvex.json` 使用精确 PURL 登记 `not_affected`；`verify-vex.py` 拒绝未处置、过期或不匹配声明，`verify-trivy.sh` 与 PR/Nightly/Release 直接 FS 门禁均保留 raw 报告并执行 VEX 过滤门禁。真实复扫 raw FS 5 / SBOM 15、filtered FS 0 / SBOM 0、secret 0；失败关闭契约通过。CVE-2026-22732 的 Boot 2 monitor 专用链另有官方 eager headers 缓解，8项定向装配/MockMvc测试通过。OpenVEX不是依赖修复、消费者应用保证或风险接受；Boot2/3 EOL与Enterprise补丁策略仍待维护决策，真实签名/staging未完成，ER-510不销账。
  **门禁补充（2026-12-23）**：`verify-trivy.sh` 新增独立全严重级别 secret 文件系统扫描和 `secret.sarif`，与 FS/SBOM 漏洞扫描互不跳过，报告缺失或任一非零均失败；PR/Nightly/Release 均改为前序失败后仍执行 wrapper、核验四份报告并上传。独立漏洞/secret失败契约通过。真实复扫为 FS 5条、SBOM 15条、secret 0条，日志和哈希在 `target/er510-review-20261223-final/`；secret 通过不抵消漏洞阻断。
  **可复现证据（2026-12-23）**：不可变 commit `5b34bdc5ddbecba4d4996929a609165461fa40ca` 的仓库外 archive 以JDK17完成两次隔离质量/发布构建，129个发布制品逐字节一致，证据 `target/reproducible-5b34bdc-20261223T105303Z/report/`；不替代跨平台、签名或staging。
  **最终候选复扫（2026-12-23）**：SBOM schema/不变量与169/169许可证PASS；原始 Trivy FS 5、SBOM 15、secret 0 均留证。后续 OpenVEX 复扫在相同 SBOM 上逐项精确匹配15个组件结果，filtered FS/SBOM 均无 finding；新增、过期、不匹配声明及过滤后残留均有负例验证。RC 的“未处置漏洞”阻断已解除，但 Boot2/3 EOL/Enterprise 决策、真实签名/staging、外部治理和预生产仍未完成，ER-510与整体RC继续按各自边界跟踪。
  **ADR-30 三线复验（2026-12-24）**：完整发布集合 raw Trivy FS 0 / SBOM 18（16 CVE / 18 组件），新增 CVE-2026-47889 与 CVE-2026-59414 已按官方条件和源码调用面处置；OpenVEX v2 精确覆盖18组件，filtered FS/SBOM 0、secret 0，失败关闭门禁 PASS。20项目 quality/release-artifacts 构建、SBOM schema/不变量、169/169许可证、API BOOTSTRAP（current=2.0.0-SNAPSHOT）和78个发布制品双隔离逐字节比较通过。OpenVEX 不是依赖修复或消费者风险接受；真实签名、Central staging、外部治理和预生产仍未执行，ER-510 保持未勾选。

- [x] **ER-511 冻结公共 API、配置和格式基线**
  以 Revapi 建立 1.0 基线；核对配置废弃、序列化 envelope、key 前缀和错误码兼容策略。首版无旧稳定制品时必须明确 BOOTSTRAP，不能伪造跨版本通过。
  **验收**：后续 1.x 只能向后兼容扩展；破坏性变更必须进入新 major。

- [ ] **ER-512 验证升级、回滚与混合版本**
  覆盖旧读新写、配置 expand-contract、序列化 golden fixtures、BF/cache 元数据和滚动发布。
  **验收**：升级与回滚步骤可重复执行；混合版本期间无未声明的数据格式断裂。
  **当前进度（2026-12-22）**：早期 `f9651c9 → 5bb22e6` 矩阵暴露反向缺陷，新 JVM 广播 v1 消息后旧 JVM 仍返回本地 v3；根因是 `MultiLevelCacheImpl` 的 Caffeine replacement 回调误删 `keysByEncoded`，使后续同实例失效降级 NOOP。`740d305` 已修复并保留 `target/upgrade-compatibility/20261222T073820Z-109/` 失败证据。本次以 old=`740d3052671823919aa7e3ebd8913fe9cfa6d04c`、new=`9180b2a8f13a3e2c679f07e2257507786c27cac5` 两个显式完整 Git hash 重跑，最终证据 `target/upgrade-compatibility/20261222T104059Z-95/result.properties` 为 PASS：独立构建两个 revision，五个 old-seed/new-upgrade/mixed-old/mixed-new/fresh-old-rollback JVM 阶段全 PASS，8份 fixtures 字节一致，旧写新读、新写旧读、双向缓存失效、双向 Bloom、Boot 3 expand-contract 和全新旧 JVM 回滚全部为 true；唯一 Surefire XML 为1项、0 failure/error/skipped。门禁现拒绝缺失、符号或短 revision，consumer 和测试类路径均来自 new Git archive；发布脚本负例契约通过。JDK17 下 `./mvnw -Pquality -Dinvoker.skip=true verify` 的30个模块 BUILD SUCCESS，996项单元测试0失败、2项环境 skip 未计通过，Invoker 明确跳过。正式 release、v2、Boot2/动态配置/Sentinel/Cluster 扩展及预生产仍未执行，ER-512 保持未完成。

  **不可变验收（2026-12-23）**：修复旧构建误用JDK8的预检和Cluster把单次PUBLISH接收数误作全局就绪的测试缺陷；Standalone/Sentinel仍要求两个订阅者，Cluster以双方同步订阅后的peer-ready屏障及双向真实缓存失效硬断言验收。统一入口以 old=`9180b2a8f13a3e2c679f07e2257507786c27cac5`、new=`5b34bdc5ddbecba4d4996929a609165461fa40ca` 完整执行通过，证据 `target/upgrade-compatibility/20261223T104127Z-5854/result.properties`：Boot 2 Standalone 三阶段、Boot 3 Standalone/Sentinel/Cluster 五阶段、双向读写/缓存/Bloom、expand-contract和全新旧JVM回滚均PASS。正式release、真实v2、Linux/预生产仍未覆盖，ER-512保持未完成。

- [x] **ER-527 为 Boot 3 装配增加 Boot 4 fail-closed 版本守卫**
  自动发现、全部公开入口的直接导入和 AOT 处理统一拒绝 Boot 4+ 与未知/非法版本，提供完整迁移诊断和 Boot 4.2.0 隔离 consumer；只明确不支持，不增加 Boot 4 支持声明。
  **验收**：Boot 3 正常启动/AOT 不回归，Boot 4 每条入口均明确失败，依赖树证明使用真实 Boot 4.2.0 与 Boot 3 artifact。
  **2026-12-17 结果**：Boot 4.2.0 隔离 consumer 的 5 个直接入口、AOT、自动发现及 `easy.redis.enabled=false` 均明确拒绝，FailureAnalyzer 给出当前支持版本和移除/迁移建议；5 个 Invoker consumer 与完整 30 模块 quality/Docker reactor 全部通过。

- [x] **ER-513 完成用户文档和示例**
  完成 README、config、components、四种模式、多实例、锁/限流/幂等/BF/缓存、监控、TLS/ACL、故障处理和 FAQ。
  **验收**：示例编译并通过冒烟；文档明确最终一致、Pub/Sub 丢失、非 RedLock、非 MQ、非分布式事务等边界。

- [ ] **ER-514 完成迁移与生产运行手册**
  提供 Spring Data Redis/Jedis 迁移映射、容量估算、上线 checklist、告警处理、停机、密码轮换和回滚。
  **验收**：按文档可完成一次从旧客户端迁移和预生产上线演练。
  **当前进度（2026-12-15）**：迁移/生产手册、独立 namespace 示例、密码 fail-closed 回归及本地 Standalone ACL 轮换演练已交付；真实预生产的迁移、Alertmanager、Pod/SIGTERM、容量、滚动升级与备份恢复仍需外部环境签收，因此不勾选。
  **外部阻断复核（2026-12-23）**：GO-01～GO-16 和五项预生产签收均未执行；生产手册已链接当日 NO-GO RC 评审。目标环境、执行人 A/B、业务负责人和原始证据未提供，不能由本地测试代签。

### 8.3 发布

- [ ] **ER-520 执行 RC 硬门禁评审**
  汇总兼容、故障、soak、性能、安全、许可证、SBOM、签名、staging、文档和未解决问题。
  **验收**：无阻断缺陷；任何例外都有明确风险接受人和后续任务，不能口头跳过。
  **当前进度（2026-12-23）**：`docs/release-readiness.md` 按候选 commit 汇总各门禁并给出 NO-GO。14 CVE / 15组件命中的 OpenVEX 源码处置和失败关闭门禁已完成，漏洞行不再是未处置阻断；Boot2/3 EOL/Enterprise策略、正式候选复验、签名/staging、外部 required checks、私密漏洞渠道和预生产签收仍未关闭。当前只是评审草案，不是 RC 通过、依赖修复或发布授权。

- [ ] **ER-521 准备 v2.0 正式发布**
  生成 Release Notes、升级指南、完整制品和校验信息；真实发布操作在获得项目所有者明确执行指令后进行。
  **验收**：发布内容与 RC 一致，版本号和坐标正确，发布结果可验证。
  **当前进度（2026-12-23）**：新增 Release Notes 草案（现 `docs/release-notes-v2.0.md`，ER-527 更名）并接入 README/release 导航；发布 workflow 增加两个不可变 upgrade commit、tag/new 绑定和 Boot 2/3 升级签名前置门禁。版本仍为 SNAPSHOT，真实坐标、签名制品、校验值、staging 和发布结果均不存在，保持未完成。

- [x] **ER-522 建立 1.x 维护策略**
  定义补丁版本、安全修复、Boot2 legacy 支持边界、依赖升级和后续 Boot4 独立评估入口。
  **验收**：维护规则公开且不会通过依赖升级悄悄破坏 1.x 兼容性。
  **结果（2026-12-16）**：维护政策、完整 reactor 依赖树门禁、精确 hash 登记和 PR 证据上传已完成；真实 base/head 无依赖差异，发布脚本/门禁自测和 JDK17 全量质量构建通过。GitHub required check 与私密漏洞渠道仍是首个 GA 前的外部阻断项，不记为已配置；Boot4 由 ER-523 独立评估。

- [x] **ER-523 独立评估 Spring Boot 4 支持**
  先更新 ADR-28，再评估 Boot 4/Framework 7/Jakarta/JDK 精确基线、独立装配、公共契约、依赖闭包、AOT 和真实 Redis 矩阵；不得借依赖补丁把 Boot 4 悄悄加入 1.x。
  **验收**：设计与独立实施任务经评审后明确支持版本和真实验证结果；评估前仍不支持 Boot 4，不承诺日期。
  **结果（2026-12-16）**：Boot 4.2.0/Framework 7.1.0/Java 17 隔离探针完成，直接依赖升级不通过，当前支持声明不变。临时生产源码适配可编译，Standalone、Master/Replica、Sentinel 契约通过；Cluster 受 Lettuce 7 初始节点连接与 fail-fast 语义差异阻断。Boot 3/4 均暴露 `easyRedisRegistryConfig` instance supplier 的既有 AOT 缺陷。诊断性 `ACCEPT_COMMANDS` 只用于根因确认，不作为修复；native-image、其他 minor/JDK 和完整 metadata 认证未执行。详见 [Boot 4 独立评估](boot4-evaluation.md)。

- [x] **ER-524 修复当前 Boot 装配完整性与 AOT 基线**
  修复 Boot 2/3 Observation/Refresh 自动发现缺口及 Boot 3 `easyRedisRegistryConfig` instance supplier 的 AOT 处理；通过公开自动装配链路验证条件、别名和配置，不只显式实例化自动配置。
  **验收**：Boot 2/3 现有测试与全量质量门禁通过，Boot 3 独立 consumer 的 AOT 上下文处理通过；不改变公共配置语义，不把 Boot 4 混入当前 artifact。
  **结果（2026-12-16）**：两条 Boot 线均通过公开 `@EnableAutoConfiguration` 验证完整发现；Boot 3 改为静态配置 `@Bean` 与标准 `ImportBeanDefinitionRegistrar + BeanFactoryAware`，单一配置快照及客户端语义保持不变。独立 consumer 的 AOT 生成、编译、独立 JVM 上下文刷新和普通启动通过。JDK17完整 `-Pquality clean verify` 与 `-Pquality,docker-verify clean verify` 均为30个模块 BUILD SUCCESS，分别耗时08:05和15:05；红绿日志与验收证据见 `target/er524/`。未执行 native-image，Boot 4 仍由 ER-526 独立实现。

- [x] **ER-525 完成 Lettuce 7 核心传输兼容设计**
  复用 Lettuce 6/7 共有 API，解决 Cluster 初始节点连接就绪、命令超时及动态更新差异；保留 `REJECT_COMMANDS`、有界等待、未知结果、取消和资源关闭语义，不以 `ACCEPT_COMMANDS` 或扩大重放规避失败。
  **验收**：Lettuce 6.1.10/7.8 双基线编译和真实 Redis 四模式契约通过，故障注入及 Boot 2/3 既有基线无回归；设计评审明确运行时依赖升级边界。
  **结果（2026-12-17）**：core/monitor 已迁移到共有 URI builder、凭据/TLS/timeout API；Cluster 初始 WRITE 与 READ 连接按同一 command-timeout deadline 就绪，失败取消并关闭连接。独立 consumer 对 Lettuce 6.1.10.RELEASE/Netty 4.1.137.Final 和 7.8.0.RELEASE/Netty 4.2.20.Final 各运行七份真实四模式、故障与 resharding 套件，各80项通过且零跳过。JDK17完整 `-Pquality,docker-verify clean verify` 的30个模块 BUILD SUCCESS，耗时13:12；证据见 `target/lettuce-compatibility/`。默认 Lettuce 6.1 依赖不变，starter 7.8、Boot 4 与 native-image 未认证。

- [x] **ER-526 独立实现 Spring Boot 4 装配与认证**
  在 ER-524、ER-525 完成后新增 `easy-redis-autoconfigure-boot4` / starter，适配 Framework 7、Health、Security、Observation、Web Server 和 Jackson 2/3；当前 Boot 3 artifact 在 Boot 4 环境必须给出明确不支持诊断，starter 互斥。
  **验收**：独立 consumer 的配置绑定、metadata、自动发现、公共/序列化/错误契约、AOT 和真实 Redis 四模式矩阵通过，Boot 2/3 回归通过；只认证明确列出的 Boot 4 minor 与 JDK，验收前仍不支持 Boot 4。
  **固定范围**：Boot 4.2.0 / Framework 7.1.0 / Java 17，Lettuce 7.8.0.RELEASE / Netty 4.2.20.Final；复用 core、算法和既有 Jackson2 envelope，验证与 Boot Jackson3 共存，不新增 Jackson3 serializer。
  **实施内容**：独立 autoconfigure/starter/smoke、正向与负向 consumer、AOT、metadata/health/lifecycle/observation/security/web/refresh 契约及真实 Standalone/MasterReplica/Sentinel/Cluster starter 测试。Boot 2/3/4 starter 互斥并给出迁移指引；新增首发 API 不冒充跨版本 Revapi。
  **发布边界**：同步 BOM/Invoker/CI/classfile/API/SBOM/license/Trivy/reproducibility 接线。完成以最终无失败、无未解释跳过构建、真实四拓扑和证据目录为准；Docker 可用时条件跳过的“Docker 不可用”负例不属于认证缺口，Boot 4.0/4.1、其他 JDK、native、Linux/预生产仍须单独验证，ER-510/ER-520/ER-521 的独立阻断不因本项关闭。
  **结果（2026-12-23）**：Boot 4.2.0 / JDK 17 独立实现、consumer/AOT、Jackson2/3 共存和三条 starter 互斥均通过。33 模块质量与发布制品构建通过；真实 Chrome 全量复验 1127 tests、0 failure/error，仅保留 Docker 可用时不执行其负例的一项环境 skip。四个 Redis major 的 starter 四拓扑共 372 tests、零跳过，Boot 2/3/4 故障组通过。许可证 168/168、SBOM schema 和 129 个制品双隔离字节比较通过；可复现验证使用预置共享 Maven 缓存，原冷缓存脚本超时未记 PASS。Trivy 仍为 FS 0 / SBOM 15，ER-510 继续阻断。证据见 `target/er526-final/`；GitHub Linux、其他 JDK/minor、native、真实签名/staging 和预生产未执行。

- [x] **ER-527 执行 2.0 基线切换与发布物收缩（ADR-29）**
  经所有者决策（2026-12-23，旧系统升级概率低且旧线无公开同线安全修复），2.0 起仅发布 Boot 4 主线；Boot 2/3 四个模块转 legacy 冻结。开发版本统一为 `2.0.0-SNAPSHOT`；BOM 移除 legacy 条目（17→13）；发布模块单一来源 `config/release/published-modules.txt`（14 模块，含 BOM）；发布相关 Maven 命令（pr/nightly/release supply-chain、release-signed 构建与 deploy、verify-api-compatibility.sh、verify-reproducible.sh）统一为 `-pl .,<清单> -am`；legacy pom 显式 `maven.deploy.skip=true`；API 基线 NONE 引导更新为 2.0.0；`docs/migration.md` 新增 Boot 2/3 → Boot 4 迁移指南。
  **验收**：发布物构建/SBOM 只含 14 个受支持模块（含 BOM）且不含 legacy；legacy 全量回归（编译、测试、Invoker 消费者）保持通过；发布脚本自测试与发布契约测试通过；legacy 15 条原始漏洞证据永久保留，OpenVEX 不因 SBOM 收缩而 stale；迁移指南交付（2.0 发布阻断项）。
  **结果（2026-12-23，JDK 17）**：全量 `-Pquality clean verify` 33 个 reactor 项目全部 SUCCESS（含 4 个 legacy 回归与发布契约测试，新增 legacy 冻结/清单一致性/BOM 收缩断言通过）；发布物收缩 `-pl .,<清单> -am -Pquality,release-artifacts clean verify` 16 个项目（parent+14 清单+test-support 闭包）全部 SUCCESS。`target/easy-redis-sbom.json` 中 legacy 模块（autoconfigure-boot2/3、spring-boot2/3-starter）零出现，旧漏洞版本 5.3.39/5.7.14/6.2.19/2.7.18/3.5.16 零出现；Spring 组件为已修复的 spring-webmvc 7.1.0 / spring-security-core 7.2.0。`scripts/verify-release-scripts.sh` 自测试 PASS；`verify-api-compatibility.sh` 输出 BOOTSTRAP current=2.0.0-SNAPSHOT。未执行：Trivy 实扫（本机无 trivy，推送后由 CI 执行）、Docker 四拓扑、完整 release 演练与真实签名/staging——仍属 ER-520/ER-521 边界，不因本项关闭。
  **历史边界（2026-12-23，ADR-30）**：上述结果仅证明 ADR-29 当时的收缩实现，不再代表当前发布范围；其中“本机无 Trivy”已被后续 Docker 可用性复核纠正。Boot 2/3 恢复发布与漏洞处置由 ER-528 执行，本项不重新勾选或回改历史证据。

- [x] **ER-528 恢复并维护 Boot 2/3/4 三条发布线（ADR-30）**
  经所有者确认，采用共享 core + 三条独立装配/starter 的企业组件方案；Boot 2/3 四个模块取消冻结与 deploy skip，恢复 BOM、发布清单、API/SBOM/license/Trivy/可复现构建和 release consumer，Boot 4 保持推荐线。逐线升级所有可用的公开兼容安全补丁；无公开补丁的依赖按移除、隔离、可审计源码修复、剩余风险公开的顺序处置，不通过缩减发布物或 VEX 制造清零。
  **验收**：发布清单为 BOM + 17 个模块且与实际构建一致；三条线 consumer、装配和适用故障回归通过；每条发布线的依赖闭包和 raw Trivy 结果独立可审计；原14 CVE / 15组件及本轮新增2 CVE / 3组件（合计16 CVE / 18组件）逐项有处置结论和适用回归测试；SBOM、许可证、可复现构建和发布脚本负例按完整三线执行；文档不再宣称 Boot 2/3 停止发布或修复。真实签名、staging、外部治理和预生产仍归 ER-510/ER-520/ER-521，未完成前不解除发布 NO-GO。
  **负责人**：Claude Code；关联设计 ADR-30。开始于 2026-12-23，工作区变更完成与验证前保持未勾选。
  **结果（2026-12-24，JDK 17）**：发布清单恢复18项，根及全部发布项 effective `maven.deploy.skip=false`；Boot2/3 consumer、装配、AOT和依赖隔离通过，Boot2新增真实consumer测试。33项目全 reactor `clean install` 与20项目 `-Pquality,release-artifacts clean verify` 全部 SUCCESS；`verify-failure-matrix.sh boot` 的 Boot2/3/4 三份真实报告各1项、0 failure/error/skipped。API 为 BOOTSTRAP current=2.0.0-SNAPSHOT；发布脚本失败关闭自测通过。完整 SBOM 168 components、官方 schema/不变量 PASS、许可证169/169 PASS；双隔离78个发布制品逐字节一致。固定 Trivy 0.58.1 实扫 raw FS 0 / SBOM 18（16 CVE / 18组件），新增 CVE-2026-47889 与 CVE-2026-59414 逐项核查官方公告和源码；无公开同线补丁可升级，OpenVEX v2 精确评估18组件，filtered FS/SBOM 0、secret 0，raw报告完整保留。Boot2/3 trailing-slash 未认证回归各2项通过。真实签名、staging、外部治理和预生产未执行，ER-510/ER-520/ER-521 与 RC NO-GO 不因本项完成而解除。
  **补充验收（2026-12-25～26，候选 `b787c9f…`）**：完整 `-Pquality,release-artifacts,docker-verify clean verify` 的33模块 BUILD SUCCESS，耗时20:35；242份 XML 共1417 tests、0 failure/error、6个已说明跳过，跳过项不计为通过，2026-12-26 在 `b334209…` 补跑 `scripts/verify-redis-compatibility.sh topologies`，Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各93 tests（core 74、test-support 15、Boot 4 starter 4），合计372 tests、0 failure/error/skipped，固定 digest 全部 PASS，证据在 `target/redis-compatibility/`。同日在 `a4c677c…` 执行 `scripts/verify-failure-matrix.sh all`，core/components/Boot 分别3/5/3份真实报告，共26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，证据在 `target/failure-matrix/`。同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot3/4 `EasyRedisMonitorBrowserSmokeTests`，各1 test、0 failure/error/skipped，BUILD SUCCESS；SPA渲染、401/403鉴权、写方法拒绝及零浏览器异常均由脚本硬断言。24小时 soak 真实完成并 PASS：actual=86,403,024ms，四进程358,289,059次成功操作、287次经验证的断连重连、11,380次采样，JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为0，证据在 `target/soak-24h/`。正式性能矩阵三次均未通过 `sync-1/64` 的5%开销门禁：第一次吞吐0.259% / p50 5.598%，第二次吞吐48.872% / p50 44.599%，第三次吞吐5.387% / p50 2.293%；任一指标达到5%即失败。六个 JMH 结果条目已产生，但整体性能门禁仍为 FAIL，须在干净 CI runner 重跑，不得因 soak 通过而销账，也不以反复重跑挑选通过样本。

---

## 9. 跨里程碑测试与发布门禁

| 门禁 | 最低执行阶段 | 必测内容 | 通过标准 |
|---|---|---|---|
| 单元与格式 | 每个 PR | 配置、KeyCodec、序列化、异常、状态机、格式和架构 | 全绿，无被忽略的失败 |
| Boot 装配 | 每个涉及装配的 PR | Boot2/Boot3/Boot4 ApplicationContextRunner、别名、条件、元数据、错误提示 | 三条线都通过 |
| 四模式 TCK | M1 起每日，发布前全量 | 同一 API 契约 + 模式专属语义 | 四模式通过，专属差异有断言 |
| 并发/状态机 | 对应组件开发任务内 | 锁、幂等、BF、缓存、watchdog、WorkScope | 正常和异常状态均闭环 |
| 故障注入 | M1 起每日，RC 全量 | 网络、进程、拓扑、超时未知、重连、背压、停机 | 行为与文档一致，资源可恢复 |
| 资源泄漏 | 每个里程碑 | 连接、线程、EventLoop、scheduler、订阅、游标、generation | 重复启动/关闭/重建后回到基线 |
| 安全 | 每个里程碑 | TLS/ACL、脱敏、反序列化、监控鉴权、依赖漏洞 | 无未接受的高危问题 |
| 性能 | M1 建基线，M2–M4 防回归，RC 全量 | 延迟、吞吐、序列化、组件、观测开销 | 目标与场景同时记录，无异常回归 |
| soak | 里程碑短跑，RC 24h | 长时运行、泄漏、指标和资源曲线 | RC 24h 报告通过 |
| 发布供应链 | M1 起每个 RC | SBOM、签名、可复现构建、staging | 实际执行并保留报告 |

---

## 10. 推荐实施顺序

首批只启动以下任务，避免同时铺开所有 API：

1. `ER-001`～`ER-009`：工程、CI 和测试设施；
2. `ER-100`～`ER-107`：不可变配置、实例模型、连接和有界资源；
3. `ER-110`～`ER-115`：KeyCodec、序列化和安全基线；
4. `ER-120` 先完成 String/Hash 与通用 key 操作，打通四模式 TCK；
5. 同步推进 `ER-140`～`ER-144` 的最小 Boot2/Boot3 装配闭环；
6. 核心链路稳定后再补齐其余 Ops、Pipeline、SCAN、Lua、Pub/Sub 和 WorkScope；
7. M1 退出后才进入锁、限流和后续高级组件。

**当前建议的第一项开发任务：`ER-001`。**

---

## 11. 任务变更记录

| 日期 | 变更 | 原因 |
|---|---|---|
| 2026-11-18 | 初版任务分解，建立 M0–M5 与 ER 编号 | 根据已确认设计文档形成可执行 backlog |
| 2026-11-19 | M0 全部任务（ER-001~ER-009）完成并通过退出检查 | JDK17 全量 `clean verify`（quality+release-artifacts）绿；非占位坐标 dry-run 发布演练通过；`verify-reproducible.sh` 首过（62 个产物字节一致，证据留存 `.reproducible-build/`）；测试设施 16 单测过、Docker 缺失时 fail closed |
| 2026-11-25 | M1 全部任务（ER-100~ER-152）完成 | JDK17 全量 `-Pquality,release-artifacts clean verify` 绿（23 模块，含四模式核心 TCK 与六示例，surefire 587 测试基线）；ER-151 故障与安全验收本地五项全绿+两项需 CI；发布门禁复验：质量门/制品/SBOM/可复现构建（87 产物字节一致）通过，四模式 TCK 与故障注入 IT 需 CI（Docker），签名/staging 需凭据 fail-closed 干跑通过；证据与状态见 `docs/release.md` 检查单与报告区 |
| 2026-12-24 | ER-528 完成，ADR-30 取代 ADR-29 的发布范围 | 所有者批准恢复 Boot2/3/4 三发布线；18发布项、consumer/effective部署策略、完整质量/SBOM/license/API/reproducibility/Trivy/OpenVEX及三线故障回归通过；新增2 CVE完成源码处置。真实签名/staging与外部治理未完成，ER-510/ER-520/ER-521保持开放 |
