# 已知高危依赖、可达性与 OpenVEX 处置

本记录针对 **Easy Redis 当前源码及发布 SBOM**，不是对所有消费者应用的通用安全声明。原始漏洞不会因为 VEX 而消失；消费者增加本文所述危险配置或调用后，必须重新评估，不能直接复用本项目的 `not_affected` 结论。

## 当前结果

- 原始 Trivy：FS 5 条、SBOM 15 条 HIGH/CRITICAL 结果；15 条对应 14 个 CVE，`CVE-2026-47884` 同时命中 Boot 2 的 `spring-webmvc:5.3.39` 和 Boot 3 的 `6.2.19`。
- OpenVEX：[`easy-redis.openvex.json`](easy-redis.openvex.json) 使用精确 Maven PURL 和版本，逐一记录源码条件、影响说明和官方公告。14 条 statement 精确覆盖 15 个组件命中。
- VEX 过滤后：FS 0、SBOM 0；独立全严重级别 secret 扫描为 0。该结果表示“当前源码下已评估为不受影响”，**不表示依赖已经升级或上游漏洞已经修复**。
- `scripts/verify-trivy.sh` 始终保留原始 FS/SBOM 报告，再生成 `fs.vex.sarif`、`sbom.vex.sarif`。`scripts/verify-vex.py` 要求原始“CVE + PURL”与 VEX 完全一致；新增未评估结果、过期 VEX、过滤后残留、报告缺失或扫描失败均关闭门禁。
- 本轮完成官方公告条件与源码调用面核对，未逐条复现上游漏洞，也未执行 Boot 2 真实 Servlet 容器的额外响应头渗透测试。Boot 2 的 eager-header 缓解已有源码及 MockMvc 契约测试；不能把它扩展解释为消费者其他 Security 链已验证。

## 逐项处置

| CVE | 当前扫描坐标 | 官方前提与当前源码结论 |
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

官方公告统一入口为 `https://spring.io/security/<小写cve>`。Boot 2 和 Boot 3 的相关修复均位于 Enterprise 支持线；公开 Boot 2/3 基线不能假装升级到不存在的公开 5.7.x/6.2.x 补丁，也不能在 1.x 内为关漏洞直接跨到 Boot 4/Framework 7。2.0 的受支持基线切换是另一件事：经所有者批准的 ADR-29 决策，见下节。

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

2026-12-23 本地固定 Trivy 0.58.1 digest 实测：15 个原始组件命中与 VEX 完全一致，两个过滤报告及 secret 报告无结果，发布脚本契约负例通过。PR/Nightly/Release 同时保留直接原始 FS 报告和 VEX 过滤门禁；原始报告仍上传供审计。

这关闭了“存在未评估 HIGH/CRITICAL 结果”的流程缺口，不等于 Boot 2 EOL 风险消失，也不是风险接受。正式发布仍需可复现构建、真实签名/staging、升级/回滚和预生产签收，以及独立 GO 评审。依赖版本、调用条件或消费者配置变化时，必须更新 VEX 版本并重新审查。

## 基线调整决定（2026-12-23，ADR-29）

项目所有者已批准：自 **2.0.0** 起，受支持发布线仅保留 **Boot 4**（当前认证 4.2.0 / Framework 7.1.0 / Java 17）；Boot 2/3 装配与 starter 转 **legacy 冻结**，代码与本文全部证据保留，不再进入受支持发布物、不再承诺缺陷或安全修复。理由：公开同线补丁不存在或仅 Enterprise 付费提供，跨 major 至 Framework 7.x 是唯一真实修复路径；旧系统用户升级概率低，继续维护旧线缺乏实际受益人；Boot 4 独立模块已完成 ER-526 认证且实测扫描无上述结果。

与本文 OpenVEX 处置的关系：

- VEX 记录的是“当前源码可达性评估”，不是升级或风险接受；ADR-29 决定的是“未来发布与维护范围”。两者独立成立，本决定不回改任何 VEX statement、SARIF 或哈希证据。
- 2.0 发布物不再包含 Boot 2/3 模块后，其 SBOM/Trivy 范围随实际发布物公开缩小，属经所有者批准的基线变更，不是静默改扫描范围；2.0 以实际发布物的原始扫描通过为目标，不借 VEX 过滤把已移除模块的旧发现带出发布线。
- legacy 模块被用户本地构建或继续使用时，15 条原始发现及未来新漏洞由使用方自担；本文与 `easy-redis.openvex.json` 作为 legacy 风险证据永久保留，VEX 的 `not_affected` 结论仍只限于本文记录的源码条件。
- 若所有者另行决定发布 1.x 冻结版，须另行完成正式风险接受与发布评审；本决定本身不构成 1.x 发布授权。
- 本次仅文档变更：未修改依赖、构建、VEX 或发布配置，未执行新的扫描。
