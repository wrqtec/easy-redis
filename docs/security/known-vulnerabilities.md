# 已知高危依赖、历史可达性评估与重新处置

本记录针对 **Easy Redis 已记录源码基线及当时发布 SBOM**，不是对所有消费者应用的通用安全声明。原始漏洞不会因为 VEX 而消失；消费者增加本文所述危险配置或调用后，必须重新评估，不能直接复用本项目的 `not_affected` 结论。ADR-30 恢复 Boot 2/3/4 三条发布线后，ER-528 已按实际发布闭包重新处置和扫描；历史结果与本轮结果分开保留，不能相互冒充。

## 2026-12-26 第四轮 PR CI 新增发现（待第五轮复验）

- GitHub Actions run `51963736559` 的真实 Trivy SBOM 新增 **2 个 CVE / 4 个精确组件命中**：`CVE-2026-59282` 命中 `spring-beans:5.3.39`、`6.2.19`，`CVE-2026-59313` 命中 `spring-webmvc:5.3.39`、`6.2.19`。当时 OpenVEX version 2 报 `4 unassessed, 0 stale`，门禁正确失败关闭；FS/VEX FS/secret/misconfig 均为 exit 0，但不能据此宣布整个供应链通过。
- 直接读取 CVE 官方记录 `https://cveawg.mitre.org/api/cve/CVE-2026-59282` 与 `https://cveawg.mitre.org/api/cve/CVE-2026-59313`：前者要求将用户控制 property paths 应用于 Spring data binding，后者要求 Spring MVC functional web framework 的 SSE。全仓 Java/JS/HTML/XML 未使用 `DataBinder`、`WebDataBinder`、`ServletRequestDataBinder`、`@InitBinder`、`PropertyEditor` 注册、`RouterFunction(s)`、`SseEmitter`、`ServerSentEvent` 或 `text/event-stream`。
- OpenVEX 已升为 **version 3**，新增两条 `not_affected / vulnerable_code_not_in_execute_path`，精确覆盖四个组件；消费者增加请求绑定或 functional SSE 后必须重评。CVE 公告入口分别为 `https://spring.io/security/cve-2026-59282`、`https://spring.io/security/cve-2026-59313`。
- 2026-12-26 通过 Maven Central 实测 `spring-beans` 5.3.50、6.1.29、6.2.20 均返回 404，只有 7.0.9 返回 200；不得伪造公开同线补丁或只为消除扫描而跨 major。原始 CI 报告及第五轮复验继续作为门禁，以下旧数字保留为历史，不能冒充本轮结果。

## 当前处置状态（ER-528，2026-12-24 复验）

- 当前原始 Trivy 为 **FS 0、SBOM 18 条 HIGH/CRITICAL 结果**，对应 **16 个 CVE / 18 个精确组件命中**。相比历史新增 `CVE-2026-47889` 和 `CVE-2026-59414`；后者同时命中 Boot 2/3 autoconfigure。
- [`easy-redis.openvex.json`](easy-redis.openvex.json) 已升为 version 2，以 16 条 statement 精确覆盖 18 个组件命中。真实复验为 filtered FS 0 / SBOM 0、独立全严重级别 secret 0；`verify-vex.py` 报告 `18 exact raw component findings assessed`，新增、过期、不匹配声明及过滤后残留仍失败关闭。
- 项目不购买商业支持。本轮没有可公开升级的同线补丁：可选 Web/Security 依赖继续隔离，其余按官方前提和源码调用面逐项处置。`CVE-2026-59414` 另补 Boot 2/3 未认证 trailing-slash 回归，两个模块各 2 项 `EasyRedisMonitorWebTests` 通过。
- OpenVEX 只陈述经源码路径验证的不可达或已有内联缓解，不能替代补丁、依赖修复或风险接受；raw findings 全量保留，过滤后为零不表示上游漏洞已修复。真实签名、Central staging、外部治理和预生产仍未完成，ER-510/ER-520 与 RC NO-GO 保持。
- 下方 2026-12-23 的扫描、审计和 ADR-29 内容作为历史证据保留；本轮新增发现及复验结果单独记录，依赖或调用条件变化后必须重新扫描并复核 VEX。

## 历史扫描结果（2026-12-23，待 ER-528 复验）

- 当时原始 Trivy：FS 5 条、SBOM 15 条 HIGH/CRITICAL 结果；15 条对应 14 个 CVE，`CVE-2026-47884` 同时命中 Boot 2 的 `spring-webmvc:5.3.39` 和 Boot 3 的 `6.2.19`。
- 当时 OpenVEX：[`easy-redis.openvex.json`](easy-redis.openvex.json) 使用精确 Maven PURL 和版本，逐一记录源码条件、影响说明和官方公告。14 条 statement 精确覆盖 15 个组件命中。
- 当时 VEX 过滤后：FS 0、SBOM 0；独立全严重级别 secret 扫描为 0。该结果只表示“当时所审源码下已评估为不受影响”，**不表示依赖已经升级或上游漏洞已经修复，也不表示当前工作区已复扫清零**。
- `scripts/verify-trivy.sh` 始终保留原始 FS/SBOM 报告，再生成 `fs.vex.sarif`、`sbom.vex.sarif`。`scripts/verify-vex.py` 要求原始“CVE + PURL”与 VEX 完全一致；新增未评估结果、过期 VEX、过滤后残留、报告缺失或扫描失败均关闭门禁。
- 该轮曾完成官方公告条件与源码调用面核对，未逐条复现上游漏洞，也未执行 Boot 2 真实 Servlet 容器的额外响应头渗透测试。Boot 2 的 eager-header 缓解已有源码及 MockMvc 契约测试；不能把它扩展解释为消费者其他 Security 链已验证。

## 本轮新增发现与处置（2026-12-24）

| CVE | 当前扫描坐标 | 公开修复、调用面与处置结论 |
|---|---|---|
| CVE-2026-47889 | `spring-web:6.2.19` | Jetty 12 Core reactive adapter 的 WebFlux response cookie 丢失 `sameSite`。公开修复为 Framework 7.0.9；6.2.20 仅 Enterprise，Boot 4 的 7.1.0 不受影响。Easy Redis 不提供 WebFlux/Jetty adapter 或 cookie 序列化，Boot 3 consumer 证明 optional `spring-web` 不进入 starter-only 依赖树；结论只覆盖当前源码，消费者启用该 adapter 必须重评。 |
| CVE-2026-59414 | `spring-boot-autoconfigure:2.7.18`、`3.5.16` | `EndpointRequest` / `PathRequest` 的 trailing-slash 规范化可致授权绕过；Boot 3.5.18 / 2.7.36 修复仅 Enterprise，Boot 4.2.0 不在受影响范围。Easy Redis 不调用这两个 matcher；Boot 2/3 monitor 使用显式 Servlet matcher，新增 `/easy-redis/monitor/` 和 `/easy-redis/monitor/api/overview/` 未认证负例均保持 401。消费者自己的 endpoint/security matcher 必须独立评估。 |

官方公告分别为 `https://spring.io/security/cve-2026-47889` 和 `https://spring.io/security/cve-2026-59414`。本轮再次读取 Maven Central 元数据，Boot 3.5.x / 2.7.x 最新仍为 3.5.16 / 2.7.18，Framework 6.2.x / 5.3.x 最新仍为 6.2.19 / 5.3.39；没有可执行的公开同线升级。上述 `not_affected` 是限定源码条件下的可达性结论，不是漏洞修复或消费者风险接受。

## 逐项处置（历史审计，本轮已复核原调用条件）

| CVE | 历史扫描坐标 | 官方前提与历史源码结论 |
|---|---|---|
| CVE-2016-1000027 | `spring-web:5.3.39` | 需要 HttpInvoker 暴露不可信反序列化端点；普通 Spring Framework 5.3.x 无修复。全仓无 `HttpInvoker`、`RemoteInvocation` 或 exporter，当前不可达；消费者自行暴露 HttpInvoker 时不适用。 |
| CVE-2024-38816 | `spring-webmvc:5.3.39` | 需要函数式 Web 端点与文件系统静态资源组合；Boot 2 修复在 5.3.40 Enterprise。监控台为注解 MVC + 固定 classpath 资源，无可达组合。 |
| CVE-2024-38819 | `spring-webmvc:5.3.39` | 同类函数式静态资源路径穿越；Boot 2 修复在 5.3.41 Enterprise。无 `RouterFunctions` 文件资源链，当前不可达。 |
| CVE-2025-22228 | `spring-security-crypto:5.7.14` | 需要 `BCryptPasswordEncoder.matches` 处理超长密码；Boot 2 对应修复 5.7.16 Enterprise。Easy Redis 无 BCrypt 或密码匹配调用，消费者认证代码需独立评估。 |
| CVE-2025-22235 | `spring-boot:2.7.18` | 需要 `EndpointRequest.to`、特定 endpoint 暴露/禁用及 `/null` 保护组合；Boot 2 修复在 2.7.25 Enterprise。官方受影响构件为 actuator-autoconfigure，扫描器映射到 spring-boot；本库无该调用。 |
| CVE-2025-41249 | `spring-core:5.3.39` | 需要 method security 与无界泛型父层级授权注解；Boot 2 修复在 5.3.45 Enterprise，官方构件为 spring-beans。本库 `AnnotatedElementUtils` 只扫描 Easy Redis 业务注解，不形成授权绕过。 |
| CVE-2026-22732 | `spring-security-web:5.7.14` | Servlet Security 延迟写响应头可致授权响应缺失安全头；Boot 2 修复在 5.7.22 Enterprise。Boot 2 monitor 链已在 `easy-redis-autoconfigure-boot2/src/main/java/io/github/easyredis/autoconfigure/boot2/EasyRedisMonitorAutoConfiguration.java:113-122` 调用官方缓解 `HeaderWriterFilter.setShouldWriteHeadersEagerly(true)`；VEX 仅覆盖该链。 |
| CVE-2026-40973 | `spring-boot:2.7.18` | 需要本地攻击者、`server.servlet.session.persistent=true` 和跨重启持久化；Boot 2 修复在 2.7.33 Enterprise。本库不开启持久化 session，monitor 为无状态；宿主应用开启该配置时结论失效。 |
| CVE-2026-41842 | `spring-webmvc:5.3.39` | 需要 MVC/WebFlux、文件系统静态资源和 versioned resources 三件套；Boot 2 修复在 5.3.49 Enterprise。无 `FileSystemResource`、`VersionResourceResolver` 或 `addVersionStrategy` 组合。 |
| CVE-2026-41845 | `spring-webmvc:5.3.39` | 需要 `JavaScriptUtils.javaScriptEscape`；Boot 2 修复在 5.3.49 Enterprise。全仓无该调用，前端使用 `textContent`/`createElement`，未使用 `innerHTML`。 |
| CVE-2026-41849 | `spring-expression:5.3.39` | 需要攻击者控制 SpEL 表达式文本；Boot 2 修复在 5.3.49 Enterprise。锁、限流、缓存、幂等只解析开发者注解中的固定表达式，请求参数仅是求值数据。 |
| CVE-2026-41850 | `spring-expression:5.3.39` | 同属不可信 SpEL 文本前提；Boot 2 修复在 5.3.49 Enterprise。未发现 HTTP 输入进入 `parseExpression` 作为表达式文本；动态拼接表达式属于禁用变更。 |
| CVE-2026-47884 | `spring-webmvc:5.3.39`、`6.2.19` | 需要 XSLT 视图和隐式视图名组合；Boot 2/3 对应修复分别为 5.3.50/6.2.20 Enterprise。全仓无 `XsltView`、`ModelAndView` 或隐式通配视图链。 |
| CVE-2026-47890 | `spring-webmvc:6.2.19` | 需要 SSE view fragments 且攻击者控制数据；Boot 3 修复在 6.2.20 Enterprise。全仓无 `SseEmitter`、`ServerSentEvent` 或 `text/event-stream` 片段流。 |

官方公告统一入口为 `https://spring.io/security/<小写cve>`。上述历史审计认为 Boot 2 和 Boot 3 的相关修复均位于 Enterprise 支持线；公开 Boot 2/3 基线不能假装升级到不存在的公开 5.7.x/6.2.x 补丁，也不能为关漏洞直接跨到 Boot 4/Framework 7。当前 ADR-30 决策恢复三条发布线，不购买商业支持；ER-528 必须重新核对这些前提并逐项执行公开升级、移除、隔离、可审计源码修复或剩余风险披露，不能原样沿用历史结论。

## 源码调用面

三版本唯一由 Easy Redis 自身创建的 Web 入口是可选监控台：

- `EasyRedisMonitorAutoConfiguration`：仅在显式启用 monitor、Servlet WebMVC/Security 和非空 `required-role` 同时满足时装配；注册专用 Security 链、API、页面及固定 classpath 静态资源。
- `EasyRedisMonitorController`：只读 DTO/API；动态 `instance` 仅用于快照查询，不进入文件路径、SpEL 或反序列化。
- `EasyRedisMonitorPageController`：固定返回 `ClassPathResource("easy-redis-monitor/index.html")`。
- 锁、限流、缓存、幂等 AOP 会执行 SpEL，但表达式来自开发者注解。用户控制器调用这些注解方法时形成 Web → AOP → SpEL → Redis 链；Easy Redis 不自动创建这些业务 HTTP 端点。
- 示例 `examples/multi-tenant` 另有 HTTP → Redis 调用链，但未使用 Easy Redis 的 SpEL 业务注解。

## 门禁与发布边界

```bash
./scripts/verify-trivy.sh target/easy-redis-sbom.json target/trivy
python scripts/verify-vex.py docs/security/easy-redis.openvex.json \
  --raw target/trivy/fs.sarif --raw target/trivy/sbom.sarif \
  --filtered target/trivy/fs.vex.sarif --filtered target/trivy/sbom.vex.sarif
```

历史实测（2026-12-23，固定 Trivy 0.58.1 digest）：当时 15 个原始组件命中与 VEX 完全一致，两个过滤报告及 secret 报告无结果，发布脚本契约负例通过。PR/Nightly/Release 同时保留直接原始 FS 报告和 VEX 过滤门禁；原始报告仍上传供审计。上述数字不是 ER-528 新工作区的复验结果。

这在历史基线关闭了“存在未评估 HIGH/CRITICAL 结果”的流程缺口，不等于 Boot 2 EOL 风险消失，也不是风险接受，更不证明 ER-528 新工作区已通过。正式发布仍需完成三线逐项重新处置和复扫、可复现构建、真实签名/staging、升级/回滚和预生产签收，以及独立 GO 评审。依赖版本、调用条件或消费者配置变化时，必须更新 VEX 版本并重新审查。

## 历史基线调整决定（2026-12-23，ADR-29，已被 ADR-30 取代）

以下内容为当时决策及其与历史 OpenVEX 证据的关系，保留用于审计，不再描述当前发布政策：

项目所有者曾批准：自 **2.0.0** 起，受支持发布线仅保留 **Boot 4**（当时认证 4.2.0 / Framework 7.1.0 / Java 17）；Boot 2/3 装配与 starter 转 **legacy 冻结**，代码与本文全部证据保留，不再进入受支持发布物、不再承诺缺陷或安全修复。当时的理由：公开同线补丁不存在或仅 Enterprise 付费提供，跨 major 至 Framework 7.x 是真实修复路径；旧系统用户升级概率低，继续维护旧线缺乏实际受益人；Boot 4 独立模块已完成 ER-526 认证且当时实测扫描无上述结果。

与本文 OpenVEX 处置的历史关系：

- VEX 记录的是“当时源码可达性评估”，不是升级或风险接受；ADR-29 决定的是“当时的未来发布与维护范围”。两者独立成立，本记录不回改任何 VEX statement、SARIF 或哈希证据。
- 当时的 2.0 发布物不再包含 Boot 2/3 模块，其 SBOM/Trivy 范围随实际发布物公开缩小，属经所有者批准的基线变更，不是静默改扫描范围；当时以实际发布物的原始扫描通过为目标，不借 VEX 过滤把已移除模块的旧发现带出发布线。
- 当时 legacy 模块被用户本地构建或继续使用时，15 条原始发现及未来新漏洞由使用方自担；本文与 `easy-redis.openvex.json` 作为历史风险证据保留，VEX 的 `not_affected` 结论仍只限于本文记录的源码条件。
- 当时若另行发布 1.x 冻结版，须另行完成正式风险接受与发布评审；该决定本身不构成 1.x 发布授权。
- 当时仅文档变更：未修改依赖、构建、VEX 或发布配置，未执行新的扫描。

## 当前基线与处置要求（ADR-30 / ER-528，进行中）

- 所有者已恢复并批准维护 Boot 2.7.18 / 3.5.16 / 4.2.0 三条发布线，共享 core、独立装配/starter；Boot 4 推荐但不强制迁移。ADR-29/ER-527 的收缩实现与扫描结果只保留为历史，不能作为当前发布边界。
- 当前发布清单已恢复 18 项（BOM + 17 个模块），四模块已移除本地 deploy.skip，根及全部发布项的 Maven effective `maven.deploy.skip=false` 已逐项核验。Boot 2/3/4 consumer、33 项目全 reactor、20 项目 quality/release-artifacts 构建均通过；完整发布 SBOM 为 168 components，官方 schema/不变量通过，许可证 169/169 通过；双隔离构建 78 个发布制品逐字节一致。
- 2026-12-23/24 直接读取 Maven Central 官方 `maven-metadata.xml`（`lastUpdated=20261217`）：`spring-boot` 3.5.x 最新仍为 3.5.16，`spring-web` 6.2.x / 5.3.x 最新为 6.2.19 / 5.3.39，`spring-security-core` 5.7.x 最新为 5.7.14。中央仓库没有历史文档所称的 6.2.20、5.3.50、5.7.22 等后续版本，不得声称已升级或已有公开同线补丁。
- 项目不购买商业支持。本轮 16 CVE / 18 组件已逐项复核：公开兼容升级优先，无补丁则评估依赖移除、可选能力隔离、可审计源码修复，最后披露剩余风险；OpenVEX 只作为补充可达性证据，raw 报告保留 18 条组件结果，未通过缩减发布物制造清零。
- 可选能力隔离的当前设计与实测证据：Boot 2/Boot 3 autoconfigure 的 `spring-web`、`spring-webmvc`、`spring-security-config`、`spring-security-web` 均为 optional，starter 不直接引入这些 Web/Security 组件。Boot 2/3 consumer `clean verify` 已实测通过，`src/it/boot2-consumer/verify.groovy` 与 `src/it/boot3-consumer/verify.groovy` 的 dependency-tree 负断言确认 starter-only 消费树不含这些组件，并验证 autoconfigure 版本线互斥。必需的 `spring-core`、`spring-expression` 等仍须保留 raw finding 与调用面处置，不能称依赖已修复。
- OpenVEX version 2 只新增本轮两个 CVE 的精确 statement，并保留原有 statement 的适用边界；本轮完整 Trivy/OpenVEX 门禁已通过。ER-510 仍因真实签名/staging 等独立验收未完成而不销账，ER-520/RC 继续 NO-GO，外部治理和预生产不能由本地检查代签。
