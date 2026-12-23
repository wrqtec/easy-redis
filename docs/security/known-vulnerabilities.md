# Known vulnerabilities and disposition

> 目的：保留可复核的漏洞处置证据。本文件不是忽略列表，不能把未修复漏洞标记为安全通过。

## 1. 当前扫描结果

**2026-12-17 重新扫描仍未通过。** 使用固定 Trivy 0.58.1 镜像和官方 Public ECR 漏洞数据库，对 `target/easy-redis-sbom.json` 的 112 个组件扫描得到 **15 条 HIGH/CRITICAL 结果**：Boot 2 依赖线 13 条，Boot 3 依赖线 2 条。原始报告为 `target/er510/trivy/sbom.sarif`；SBOM 本身已通过 CycloneDX 1.6 官方 schema 和发布不变量验证。

| 依赖线 | 组件 / 当前版本 | CVE | 级别 | Trivy 报告的修复版本 |
|---|---|---|---|---|
| Boot 2 | spring-boot 2.7.18 | CVE-2025-22235 | HIGH | 3.3.11、3.4.5 |
| Boot 2 | spring-boot 2.7.18 | CVE-2026-40973 | HIGH | 3.5.14、4.0.6 |
| Boot 2 | spring-security-crypto 5.7.14 | CVE-2025-22228 | HIGH | 5.7.16 及多个新线版本 |
| Boot 2 | spring-security-web 5.7.14 | CVE-2026-22732 | CRITICAL | 6.5.9、7.0.4 |
| Boot 2 | spring-core 5.3.39 | CVE-2025-41249 | HIGH | 6.2.11 |
| Boot 2 | spring-expression 5.3.39 | CVE-2026-41849 | HIGH | 未列出 |
| Boot 2 | spring-expression 5.3.39 | CVE-2026-41850 | HIGH | 6.2.19、7.0.8 |
| Boot 2 | spring-web 5.3.39 | CVE-2016-1000027 | CRITICAL | 6.0.0 |
| Boot 2 | spring-webmvc 5.3.39 | CVE-2024-38816 | HIGH | 6.1.13 |
| Boot 2 | spring-webmvc 5.3.39 | CVE-2024-38819 | HIGH | 6.1.14 |
| Boot 2 | spring-webmvc 5.3.39 | CVE-2026-41842 | HIGH | 6.2.19、7.0.8 |
| Boot 2 | spring-webmvc 5.3.39 | CVE-2026-41845 | HIGH | 6.2.19、7.0.8 |
| Boot 2 | spring-webmvc 5.3.39 | CVE-2026-47884 | CRITICAL | 7.0.9 |
| Boot 3 | spring-webmvc 6.2.19 | CVE-2026-47884 | CRITICAL | 7.0.9 |
| Boot 3 | spring-webmvc 6.2.19 | CVE-2026-47890 | CRITICAL | 7.0.9 |

这些结果不能被“Starter 默认关闭”“仅库依赖”或“未启动 Web 容器”整体驳回。逐条源码可达性分析只能作为正式风险接受的输入，不能代替升级，也不能把不相关模块的扫描结果删除。

Trivy 报告虽为 Security CVE-2025-22228 列出 5.7.16 / 5.8.18 等修复版本，但 2026-12-22 核验 Maven Central 与 Spring 公开发布记录后确认：公开 5.7 线最新为 5.7.14、5.8 线最新为 5.8.16，5.7.16 BOM 请求返回 404，不能执行不存在的兼容补丁，也不能把仍低于报告修复版本的 5.8.16 当成修复。同线其余漏洞仍只列出 6.x/7.x 修复版本；Boot 3.5.16 的两条 spring-webmvc 6.2.19 CRITICAL 也只列出 7.0.9。应通过项目所有者批准的兼容升级计划、充分的逐条源码调用链证据，或有负责人和到期日的书面风险接受处置；不得以临时忽略、静默改扫描范围或切换到 Boot 4 来规避。

### 7.1 2026-12-23 同线补丁复核

再次从 Maven Central 的 `maven-metadata.xml` 核验公开版本：Boot 3.5 线最新仍为 **3.5.16**，Framework 6.2 线最新仍为 **6.2.19**，Security 5.7/5.8 线最新仍分别为 **5.7.14 / 5.8.16**。Security 报告所列 5.7.16/5.8.18 仍不存在，Framework 报告只列 7.0.9 修复，不能把它伪装成当前 6.2 或 5.3 基线的兼容补丁。本次没有修改依赖，也没有将其他 major/minor 的版本当成可直接升级结果。

原始元数据与 SHA-256 已归档到 `target/er510-review-20261223/`。下一步仍是项目所有者选择并保持透明：为继续支持的具体旧线签署逐项风险接受，或通过独立兼容性评审调整受支持基线；在此之前不关闭 ER-510，也不允许 ER-520 通过。

**ER-510 仍保持未完成，ER-520 发布门禁不能通过。** 本文件没有项目所有者签署的风险接受，也不把未来版本修复日期当作当前已修复。

## 2. 已修复的扫描门禁缺陷

本轮首次使用原 `scripts/verify-trivy.sh` 时，SARIF 已包含上述结果，但脚本没有向 Trivy 传递失败退出策略，因而错误返回 0 并打印 PASS。该行为是发布阻断缺陷，不是漏洞误报。

现已修复：

- 文件系统和 release SBOM 两次扫描都显式使用 `--exit-code 1`。
- `scripts/verify-release-scripts.sh` 验证两次调用都携带该参数，并用模拟扫描失败验证包装脚本不会吞掉非零退出。
- 对当前 SBOM 的真实复测返回 1，SBOM 报告仍有 15 条结果；不再输出虚假的安全 PASS。
- 缺失 SARIF、数据库下载失败和 Docker 不可用仍然失败，不能当作“无漏洞”。

门禁已经 fail-closed，不等于漏洞已经修复。

### 2.1 2026-12-22 双扫描与可达性复核

- 真实复扫又发现 `set -e` 会在 FS 返回 1 后跳过 SBOM。`scripts/verify-trivy.sh` 现分别保存 FS/SBOM 退出状态，始终执行两项扫描并检查各自 SARIF，最后汇总失败；`scripts/verify-release-scripts.sh` 新增“第一次扫描失败仍执行第二次”的负例，完整发布脚本契约通过。
- JDK 17 重建 SBOM（SHA-256 `f3c77e8db417a5b5f96911c1ee59a3b8864270e7cfe9504bd5205bdb9e08eeae`）后，完整复扫和独立重复复扫均得到 FS 0 条、SBOM 15 条，两份 SARIF 哈希分别稳定为 `edeccea8faa6d6dcf45686f8e9ca61d14b0bf8edb337d215903f71dd62a41d45` 和 `647dfe108634c9b5ee907cf685232cdf374db958c8bf2fd865dc90f40e2c0188`。最终日志 `target/er510-review-20261222-complete.log` 为 `filesystem exit=0, SBOM exit=1`，不是安全 PASS。
- 首次冷启动 FS 报告曾有 5 条 HIGH，全部属于上述 SBOM 15 条子集；保留 `target/er510-review-20261222/fs.sarif` 作为差异证据，不据此减少阻断项。
- 全仓库 Java 源码没有 `BCryptPasswordEncoder` 或 `PasswordEncoder` 引用。Boot 2 对 `spring-security-core` 的直接声明是 test，但 optional compile 的 `spring-security-config` / `spring-security-web` 又在同一构建内引入 compile 的 core/crypto；聚合 SBOM 也将 crypto 标为 `required`。默认 starter 不因 optional/test 依赖向消费者传递这些组件，但不能用“test scope”否认构建 SBOM 中的组件或启用 monitor 后的消费者风险。

### 2.2 2026-12-23 ER-526 聚合 SBOM 复扫

- 最终 `-Pquality,release-artifacts clean verify` 生成 167 组件的聚合 SBOM，包含两个新 Boot 4 模块；SBOM SHA-256 为 `b70a85372f92e5ade9a02f122afc2681fa0b041c08ace342335b6f637ad57ae1`。
- 固定 Trivy 0.58.1 再次得到 **FS 0 / SBOM 15 条（14 个唯一 CVE）**。结果仍全部是上述 Boot 2/3 条目，没有新增 Boot 4 依赖线漏洞；FS/SBOM SARIF SHA-256 分别为 `edeccea8faa6d6dcf45686f8e9ca61d14b0bf8edb337d215903f71dd62a41d45` / `647dfe108634c9b5ee907cf685232cdf374db958c8bf2fd865dc90f40e2c0188`。
- 日志和报告保存在 `target/er526-final/trivy.log`、`target/er526-final/trivy/`。Boot 4 实现既没有修复也没有隐藏既有 Boot 2/3 漏洞，ER-510 与 ER-520 继续保持阻断。

### 2.3 2026-12-23 逐条可达性与缓解

下表依据当前源码和对应 Spring/NVD 官方公告记录**分析状态**，不是风险接受。标注“本仓库未发现可达”只表示当前自带代码未满足公告前提；消费者增加相应功能后必须重新评估。

| CVE | 当前源码结论与必要措施 | 处置状态 |
|---|---|---|
| [CVE-2025-22235](https://spring.io/security/cve-2025-22235) | 本库未使用 `EndpointRequest.to()`；消费者不得把禁用/未暴露 endpoint 形成 `null/**` 与受保护 `/null` 组合。Boot 2.7.25 为 Enterprise。 | 消费者条件可达；未修复 |
| [CVE-2026-40973](https://spring.io/security/cve-2026-40973) | 本库未启用持久化 session；消费者应保持 `server.servlet.session.persistent=false` 并保护主机临时目录。Boot 2.7.33 为 Enterprise。 | 消费者条件可达；未修复 |
| [CVE-2025-22228](https://spring.io/security/cve-2025-22228) | 本库无 BCrypt 调用；使用方应限制 BCrypt 输入长度或采用合适 encoder。公开 5.7 兼容补丁不存在。 | 消费者条件可达；未修复 |
| [CVE-2026-22732](https://spring.io/security/cve-2026-22732) | monitor 启用且存在 `HttpSecurity` 时，本库 Security chain 确实配置 CSP；按官方 workaround 对该 chain 的 `HeaderWriterFilter` 启用 eager headers，并回归 CSP/BASIC/角色。 | 已实施局部缓解；容器/预生产待验，依赖未升级 |
| [CVE-2025-41249](https://spring.io/security/cve-2025-41249) | 本库扫描业务注解而非 method-security 授权注解；消费者不得把授权注解只放在带 unbounded generics 的父层级。Framework 5.3.45 为 Enterprise。 | 消费者条件可达；未修复 |
| [CVE-2026-41849](https://spring.io/security/cve-2026-41849) / [CVE-2026-41850](https://spring.io/security/cve-2026-41850) | lock/ratelimit/cache/idempotency 的 SpEL 文本来自开发者注解，方法参数仅作为求值数据；不得把请求或配置中的不可信文本变成表达式。5.3.49 为 Enterprise；限制参数长度不是修复。 | 当前自带入口未发现不可信表达式；未修复 |
| [CVE-2016-1000027](https://nvd.nist.gov/vuln/detail/CVE-2016-1000027) | 未使用 Spring HTTP Invoker/`RemoteInvocation`；Redis serializer 不是该链。不得向不可信方暴露 HTTP Invoker。NVD 文本与 CPE 范围不一致，不能宣称 5.3.39 已修复。 | 本仓库未发现可达；未修复 |
| [CVE-2024-38816](https://spring.io/security/cve-2024-38816) / [CVE-2024-38819](https://spring.io/security/cve-2024-38819) | monitor 只有注解 MVC 的固定 `classpath:` 资源，没有 functional `RouterFunctions` + `FileSystemResource` 组合。HTTP Firewall/容器缓解不能替代升级，尤其容器不能作为 38819 的通用缓解。 | 本仓库未发现可达；未修复 |
| [CVE-2026-41842](https://spring.io/security/cve-2026-41842) | 未配置文件系统 versioned resources；消费者若启用 MVC/WebFlux、文件系统静态资源和 version strategy 三件套须整改。 | 本仓库未发现可达；未修复 |
| [CVE-2026-41845](https://spring.io/security/cve-2026-41845) | 未调用 `JavaScriptUtils.javaScriptEscape`；固定 CSP 字符串不是该 API。浏览器输出须使用对应上下文的编码。 | 本仓库未发现可达；未修复 |
| [CVE-2026-47884](https://spring.io/security/cve-2026-47884)（Boot 2/3 各一条） | 页面是固定 `@RestController` 响应，无 `XsltView` 或隐式 `/**` view rendering；消费者增加该组合仍可达。5.3.50/6.2.20 为 Enterprise，7.0.9 属跨 major。 | 消费者条件可达；未修复 |
| [CVE-2026-47890](https://spring.io/security/cve-2026-47890) | Boot 3 monitor 无 SSE view fragments；不得让攻击者控制的数据进入 SSE fragment 流。6.2.20 为 Enterprise，7.0.9 属跨 major。 | 消费者条件可达；未修复 |

`CVE-2026-22732` 的代码改动只作用于本库专用 monitor chain，并新增过滤器 eager 配置及原有 CSP/授权回归。它不把 Security 5.7.14 变成已修复版本，真实 Servlet 容器、响应头覆盖/删除语义和预生产仍须验证。其余条目没有公开 OSS 的同 major 修复路线时，只能由项目所有者选择 Enterprise/兼容基线升级或按第 3 节正式接受风险；当前 15 条扫描结果和 ER-510/ER-520 阻断全部保留。

## 3. 可接受处置的最低证据

每条豁免或风险接受至少需要：

1. 精确的 CVE、依赖坐标、版本和当前 Trivy SARIF 证据。
2. 影响条件及对应源码调用链；仅关闭自动配置、无 Web 容器或“生产不用”不足以证明不可达。
3. 可实施的升级/隔离措施；无法立即修复时，记录补偿控制、责任人和明确到期日。
4. 项目所有者的书面接受记录，以及修复后重新扫描并关闭记录的步骤。

Spring Security 5.7 的 CVE-2025-22228 若未来出现公开兼容补丁，仍需单独验证 Boot 2.7、JDK 8、配置 metadata、消费者和全部 Security 条件路径，且不能借此忽略同线其他漏洞；不得引用尚未发布的 5.7.16 / 5.8.18 作为已执行升级。

## 4. 与其他发布门禁的关系

- SBOM schema 通过只证明文件结构和基本发布不变量，不证明依赖无漏洞。
- 可复现构建只证明同一输入产生相同字节，不证明这些字节安全。
- 真实 GPG 签名、Maven Central staging、required checks 和预生产签收仍需对应环境实际执行。
- 依赖、Trivy 镜像或 JDK 版本变化后必须重新扫描；本文件不自动继承到未来版本。
