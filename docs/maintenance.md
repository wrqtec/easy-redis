# 维护、EOL 与安全响应政策（2.x Boot 2/3/4 发布线）

本文是 easy-redis 维护窗口、补丁准入、安全响应、三条 Boot 发布线、依赖升级和 Boot 4 推荐线的权威规则。自 2026-12-23（设计基线 ADR-30）起，**2.0 起 Boot 2.7.18 / Boot 3.5.16 / Boot 4.2.0 均纳入发布和维护范围**，共享 core、使用独立装配与 starter；Boot 4 是新项目推荐线，但不强制迁移。ADR-29 的 Boot 4-only / Boot 2/3 legacy 冻结决定已被取代，仅保留为历史，不再作为当前政策。ER-528 本地实施与验收已完成，但不等同发布 GO；当前漏洞处置见[已知高危依赖与发布阻断](security/known-vulnerabilities.md)，发布证据见[发布说明](release.md)，依赖门禁操作见[工程构建](build.md)。

## 1. 当前状态与支持窗口

当前坐标是 `2.0.0-SNAPSHOT`，**尚未发布 GA**。因此现在没有已激活的 2.x 维护线、90 个自然日倒计时或安全响应达标记录，也不能填写虚构的 GA/EOL 日期。

**支持线总览（2026-12-23，ADR-30）：**

| 发布线 | Boot 基线 | 状态 |
| --- | --- | --- |
| `2.x`（下一发布线） | Boot 2.7.18 / Boot 3.5.16 / Boot 4.2.0，独立装配与 starter，共享 core | 三条线均纳入发布、缺陷修复、安全处置与兼容回归；Boot 4 推荐但不强制迁移；ER-528 本地实施与验收已完成，发布硬门禁独立评审 |

首个及后续 GA 公开可用后，按下表维护，该窗口规则适用于包括 2.x 在内的任何受支持发布线；"新 minor GA"指对应正式 GA 制品已在 Maven Central 公开可用，不以 RC、tag、commit 或 staging 时间代替。

| 维护线 | 修复范围 | EOL 规则 |
| --- | --- | --- |
| 最新 `2.y.x` | 全部向后兼容的正确性、可靠性、安全和依赖修复；兼容增强按 minor 准入 | 被下一个 minor 替代后转入“前一 minor”状态 |
| 仅前一个 `2.(y-1).x` | 自新 minor GA 起 90 个自然日内，只保证严重缺陷与安全修复；不保证普通缺陷、功能或增强回移 | 90 个自然日届满即 EOL，不再承诺补丁或响应目标 |
| 更早 minor | 无维护承诺 | 已 EOL，应升级到受支持线 |

严重缺陷包括可复现的数据破坏、锁互斥失效、跨租户越界、进程崩溃或无法恢复的关键资源泄漏等；普通体验问题和新增能力不属于前一 minor 的保证范围。无法兼容回移时提供缓解措施或升级路径，不把破坏性变化伪装成补丁。

**没有固定补丁发布节奏。** 补丁按修复必要性、验证结果和发布准备情况发布；目标时间不等于制品已经发布。每次 GA 后必须在下表登记真实日期，再启动对应时钟：

| 维护线 | GA 日期 | 前一 minor 保护截止 | 实际状态 |
| --- | --- | --- | --- |
| `2.0.x` | 待首个 GA 发布后登记 | 不适用，直到出现下一 minor | 未发布 |

### 1.1 版本号与分支策略（参考 druid 的单主线滚动发布设计）

参考 alibaba/druid 的做法：单一 master 主线持续演进、`主.次.修订` 递增、按版本号打 tag 发布，不引入多层 gitflow。本项目的对应规则：

**版本号 `x.y.z`：**

| 位 | 含义 | 示例 |
| --- | --- | --- |
| 主版本 `x` | 不兼容基线/API 变更，必须附迁移指南 | `2.0.0`：Boot 2/3/4 三条发布线（ADR-30） |
| 次版本 `y` | 向后兼容的新功能与弃用声明 | `2.1.0` |
| 修订号 `z` | 向后兼容的缺陷/安全/依赖修复 | `2.0.1` |

- 开发态恒为 `x.y.z-SNAPSHOT`（当前 `2.0.0-SNAPSHOT`）；发布时由 `scripts/prepare-release.sh` 在临时副本中去掉后缀，工作区不被发布版本号污染。
- 1.x 从未发布 GA，不占号；首个公开 GA 直接为 `2.0.0`。
- 版本号只在 `pom.xml` 的 `revision` 单点定义，所有模块继承，禁止模块各自写死版本。

**Git 分支与 tag：**

| 名称 | 用途 | 规则 |
| --- | --- | --- |
| `master` | 唯一主开发与发布主线 | 始终为 2.x 最新开发态；功能分支验证后合回 |
| `feat/<里程碑-主题>` | 功能/里程碑分支 | 如 `feat/m2-v02`；完成后合回 master，不长期并存多条开发线 |
| tag `x.y.z`（裸版本号，druid 风格） | 发布标记 | 只打在不可变 RC commit 上，与 Release Notes、staging 证据一致 |
| `release/<x.y>`（默认不建） | 已 EOL 旧线的紧急修复短分支 | 仅在所有者另行书面批准时从对应 tag 切出；修复合入后随补丁 tag 关闭，不改变对应旧线的 EOL 状态 |

- 不采用 develop/release 多层分支；安全修复按修订号滚动发布（2.0.1、2.0.2…），不跳号冒充功能版本。
- 分支合入与发布仍受[发布检查单](release.md)的全部门禁约束，分支策略本身不是发布授权。

## 2. 补丁、minor 与 backport 准入

- **补丁 `2.y.z`**：只接收向后兼容的缺陷、安全和依赖补丁。不得删除或收窄公共 API、改变配置默认语义、破坏序列化/key/Lua/error contract，也不得夹带新功能。
- **Minor `2.(y+1).0`**：可增加向后兼容能力和弃用声明；移除 API、改变不兼容行为或提升不可兼容运行时基线必须进入新 major，并附迁移指南。
- **Backport**：修复先进入当前主线并验证，再以最小改动回移到仍受支持的分支。每个目标线独立执行对应 JDK、Boot、Redis、API、格式、真实消费者和供应链门禁，不能用主线结果替代。
- **紧急安全修复**：优先采用兼容修复和默认安全的缓解。如果必须破坏兼容，停止补丁路径，转入合适的 minor/major、升级指导和协调披露；任何例外均须项目所有者书面风险接受、责任人和后续任务，不能口头跳过。

弃用与配置演进同时遵守[配置参考](config.md#12-配置兼容与废弃规则)和[设计基线](design.md)。静态 golden、API BOOTSTRAP 或一次自比较都不能替代真实跨 release 验收。

## 3. 安全报告、响应目标与披露

### 3.1 私密报告渠道尚未开通

**项目所有者尚未确认可用的私密漏洞报告渠道。** 请勿通过公开 Issue、PR 或讨论区提交未披露漏洞、利用细节、凭据或受影响生产信息。当前不填写猜测的邮箱、GitHub 账号或 Security Advisory 地址，也不提供看似可用但无人接收的表单。

首个 GA 前必须由项目所有者完成：确认真实私密入口、指定安全负责人、执行一次不含敏感信息的端到端接收测试，并在此记录入口、日期和证据。完成前，下述响应目标尚未投入运行，不能宣称项目已有可承诺的安全响应能力；该事项是 2.0 发布阻断项。

### 3.2 分级响应目标

渠道开通并验证后，计时从收到包含受影响版本、复现步骤和影响分析的可分析报告开始。信息不足时先请求补充；严重度调整必须记录依据，不能通过改级或重置时钟掩盖超时。

| 严重度 | 首次确认目标 | 后续目标 |
| --- | --- | --- |
| 严重 | 1 个工作日 | 7 个自然日内形成可执行缓解方案为目标 |
| 高危 | 3 个工作日 | 30 个自然日内完成代码修复为目标 |

工作日按 UTC+8 的周一至周五计算，不含当地法定节假日；项目不宣称 7×24 值守。缓解方案可以是受支持配置、临时控制或补丁，但必须说明风险和适用范围。“完成代码修复”不等于完整矩阵、GA 制品或 Maven Central 发布已完成，这些时间分别记录。

中低危问题按支持窗口和正常版本计划处理，不虚构固定时限。超时必须记录原因、当前风险、责任人和下一动作。修复验证、协调披露、受影响版本、实际发布日期及必要的 CVE/安全通告分别留痕；报告者是否署名尊重其选择。在协调披露前不公开可利用细节。

## 4. 依赖升级与兼容门禁

### 4.1 版本准入

- 补丁线默认只允许第三方**兼容补丁升级**。minor/major 依赖升级需要单独设计和完整兼容证据；安全修复若无兼容补丁，按第 2 节的例外路径处理，不能在 `2.y.z` 中静默升级。
- 第三方版本号不证明兼容。必须审查变更日志、公开 API 签名、运行时行为、许可证和传递依赖闭包；涉及 Boot 2 时还要核对显式覆盖依赖、Java 8 字节码、`javax.*` 与 Boot 2 外部消费者。
- 依赖变化不能绕过现有 JDK 8/17/21/25、Boot 2/3/4、Redis 5/6/7/8、Revapi、静态格式、真实消费者、SBOM/Trivy 和必要的 Docker 验收。首版 API BOOTSTRAP 不得写成跨版本 Revapi 通过。
- 新漏洞扫描不重置既有问题。修复、充分误报证据或正式风险接受必须逐项记录，scanner ignore 不是维护政策或风险接受。

### 4.2 未登记依赖图变化必须失败

PR 的 `dependency-review` 使用独立 base/head checkout、同一 JDK 17、head Maven Wrapper 和固定 `maven-dependency-plugin:3.8.1`，对完整 reactor 生成 verbose 依赖树并比较。树包含直接/传递依赖、scope、模块路径和冲突省略信息；省略节点不能描述为实际选中的运行时版本。规范化仅移除 Maven 随解析热度随机附加且不改有效图的 `; scope not updated to compile` 标注，原始树必须保留；其他 scope、路径和冲突信息不得清洗。Maven 解析失败、空树、比较工具错误或非法登记均失败。

有差异时，必须在 head 的 `config/compatibility/dependency-updates.tsv` 登记规范化 base/head 树的精确 SHA-256 对、升级理由、兼容影响和验证入口。新增后续依赖变化或 base 图变化会使旧登记自动失效；普通代码提交且依赖图不变时不产生无意义登记。

登记只表示“这个精确变化已进入审查”，**不表示维护者已批准，也不证明兼容**。仓库所有者仍需在外部平台配置必需评审、`dependency-review` 必需状态检查，以及对 POM/登记文件的适当 CODEOWNERS 保护；这些平台控制未在本仓库中配置完成前不得宣称已生效。

该门禁不检测相同版本号下远端制品内容被替换，也不替代 Wrapper、Maven 插件和 workflow 自身的安全审查。完整操作和产物解释见[工程构建](build.md#41-依赖树差异门禁)。

### 4.3 Lettuce 运行时依赖边界

自 ADR-30 起，Boot 2/3/4 均执行依赖演进与新认证，并按各自实际发布闭包独立留证；不能再用 Boot 4 的结果替代 Boot 2/3，也不能把旧线排除在扫描之外。公开兼容安全补丁优先，无公开同线补丁时按第 5 节的顺序处置并披露剩余风险。

Boot 2/3 发布默认继续使用 Lettuce `6.1.10.RELEASE` / Netty `4.1.137.Final`，不因兼容验证而静默升级所有用户。ER-525 为 core/monitor 增加 Lettuce `7.8.0.RELEASE` / Netty `4.2.20.Final` 的独立双版本门禁；只有同一份生产制品通过七份四模式/故障契约、实际依赖树核验和既有 Boot2/Boot3 全量回归后，才可把该精确组合登记为已验证。Boot 4.2.0 starter 由 ER-526 单独使用并认证 Lettuce `7.8.0.RELEASE` / Netty `4.2.20.Final`，不改变 Boot 2/3 默认版本。

这些登记不外推为任意 Lettuce 7.x、任意 Netty 组合、Boot2/Boot3 starter 的 7.8 端到端认证或其他 Boot 4 minor。后续修改 Lettuce/Netty 默认版本、认证组合或传递依赖时，必须重新执行依赖差异登记和[双版本门禁](build.md#lettuce-双版本核心兼容er-525)，不能用一次历史通过替代新图验证。

## 5. Boot 2 / Boot 3 发布与维护边界

自 2026-12-23（ADR-30）起，Boot 2.7.18 与 Boot 3.5.16 的装配模块和 starter 均恢复为 **2.x 发布与维护线**：

- 三条线共享 core、组件和序列化器，使用独立装配/starter，并按各自 JDK、Boot、Lettuce、真实 consumer 和故障矩阵验收；Boot 4 推荐不构成 Boot 2/3 停止发布或修复的理由。
- 项目不购买商业支持。2026-12-23 直接读取 Maven Central 官方 `maven-metadata.xml`（`lastUpdated=20261217`）：`spring-boot` 3.5.x 最新为 3.5.16，`spring-framework-bom` 6.2.x / 5.3.x 最新为 6.2.19 / 5.3.39，`spring-security-bom` 5.7.x 最新为 5.7.14；中央仓库没有历史文档提及的 6.2.20、5.3.50、5.7.22 等后续版本。不得声称已经升级或存在可直接应用的公开同线补丁。
- ER-528 已完成当前工作区的逐项重新处置与固定 Trivy 0.58.1 复扫：raw FS 0、SBOM 18 条（16 CVE / 18 组件），新增 `CVE-2026-47889` 与 `CVE-2026-59414`（Boot 2/3 各一条）；OpenVEX v2 的 16 条 statement 精确覆盖 18 个组件，filtered FS/SBOM 0，secret 0。新 CVE 已核对官方公告与源码，Boot 2/3 trailing-slash 授权负例各 2 项测试通过；没有公开同线升级，未伪造依赖修复。历史 14 CVE / 15 组件、raw FS 5 / SBOM 15 及 ADR-29 证据原样保留。VEX 不是补丁或风险接受，ER-510/ER-520 不因过滤结果销账。
- Boot 2/Boot 3 autoconfigure 的 `spring-web`、`spring-webmvc`、`spring-security-config`、`spring-security-web` 均为 optional，starter 不直接引入；Boot 2/3 consumer `clean verify` 已实测通过，依赖树负断言确认不含这些组件，并验证 autoconfigure 版本线互斥。必需的 `spring-core`、`spring-expression` 等仍须保留 raw finding 与调用面处置；consumer 通过不等于漏洞复扫或发布门禁完成。
- 当前 API compatibility 已执行 exit 0，为首版 `BOOTSTRAP: Revapi NOT RUN`，不是跨版本 Revapi PASS；`verify-failure-matrix.sh boot` PASS（3 real test reports），Boot 2/3/4 `EasyRedisGenerationRefreshIT` 各 1 test、0 failure/error/skipped。
- 2026-12-25，候选 `b787c9f…` 的完整 JDK 17 / Docker 29.2.1 `-Pquality,release-artifacts,docker-verify clean verify` 为 33 模块 BUILD SUCCESS，耗时 20:35；242 份 XML 共 1417 tests、0 failure/error、6 个已说明跳过。2026-12-26 又在 `b334209…` 执行四版本 `topologies` 矩阵：Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各 93 tests（core 74、test-support 15、Boot 4 starter 4），合计 372 tests、0 failure/error/skipped，固定 digest 全部 PASS，报告在 `target/redis-compatibility/`。同日在 `a4c677c…` 执行完整故障矩阵：core/components/Boot 分别 3/5/3 份真实报告，共 26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，报告在 `target/failure-matrix/`。同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot 3/4 浏览器冒烟，各 1 test、0 failure/error/skipped，BUILD SUCCESS，覆盖 SPA 渲染、鉴权和零浏览器异常断言。
- 2026-12-26，同一候选的 24 小时 soak 真实完成并 PASS：actual=86,403,024ms，四进程共 358,289,059 次成功操作、287 次经验证的断连重连、11,380 次采样，JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为 0。正式性能矩阵三次均未通过 `sync-1/64` 的 5% 开销门禁：第一次吞吐 0.259% / p50 5.598%，第二次吞吐 48.872% / p50 44.599%，第三次吞吐 5.387% / p50 2.293%；任一指标达到 5% 即失败，须在干净 CI runner 重跑，不得记为性能通过。
- Redis 5/6 的 legacy 标识是独立服务端矩阵，不与 Boot 2/3 客户端装配线生命周期混同；`easy.redis.legacy-warn` 只控制与 Spring Data Redis 共存时的告警，也不表示任何 Boot 或 Redis 发布线已 EOL。2.x 的 Redis 支持范围以实际认证矩阵为准。

## 6. Boot 4 推荐线支持边界

自 ADR-30 起，Boot 4 是 2.0 推荐线，与 Boot 2/3 发布线并行维护。**ER-526** 在所有者解除暂停后按独立模块实施，认证范围仅为 **Spring Boot 4.2.0 / Spring Framework 7.1.0 / Java 17**。不得通过修改一个 Boot 属性、混用 Boot 2/3/4 starter 或发布补丁把其他 Boot 4 minor 悄悄加入支持范围；Boot 4.0/4.1、其他 JDK 组合和 native-image 不因本轮实现自动获得支持。

[评估记录](boot4-evaluation.md)保留最初 ER-523 的 NO-GO 结论及后续 ER-524、ER-525、ER-526 的实施证据。每次依赖或运行方式变化仍须重新验证配置 metadata、公共契约、Jackson 2/3 共存、AOT、真实 Redis 四模式、依赖闭包和既有 Boot 2/3 回归；未执行项必须在发布台账中明确保留。

## 7. 维护记录责任

维护者必须在 PR 和发布记录中区分：实际执行的测试、未执行项、外部审批、真实发布日期和仍开放风险。branch protection、CODEOWNERS、私密渠道、安全负责人及实际响应达标情况不能由文档或脚本自动推定。政策变更本身也需要评审，不能用于追溯性缩短既有支持承诺或掩盖超时。
