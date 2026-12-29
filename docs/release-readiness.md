# v2.0.0 RC 硬门禁评审

> **结论：NO-GO，未发布。** 本文是 2026-12-26 的 RC 评审准备稿，不是风险接受、RC 通过或发布授权。当前仍为 `2.0.0-SNAPSHOT`，最终候选 commit、真实 groupId/Owner、tag、签名和 staging 均未确定。

## 1. 当前门禁状态

历史结果只证明其对应 commit；新增源码、脚本或文档后必须在唯一候选 commit 上重跑受影响门禁。

| 门禁 | 当前状态 | 证据与阻断 |
| --- | --- | --- |
| 完整质量/API/装配 | 构建/装配 PASS；API 首版 BOOTSTRAP 已执行 | ER-528 当前工作区：33 项目全 reactor JDK 17 `clean install`（未加 quality）全部 SUCCESS；20 项目 `-Pquality,release-artifacts clean verify` 全部 SUCCESS；Boot 2/3 consumer 及 effective 检查保持 PASS。`verify-api-compatibility.sh` exit 0，输出 `BOOTSTRAP: Revapi NOT RUN; no previous stable release exists (current=2.0.0-SNAPSHOT).`；不是跨版本 Revapi PASS |
| Redis 版本/拓扑/故障 | 完整 Docker PASS；Boot 故障矩阵 PASS | 2026-12-25，候选 `b787c9f…` 的 JDK 17 / Docker 29.2.1 完整 `-Pquality,release-artifacts,docker-verify clean verify` 为 33 模块 BUILD SUCCESS，耗时 20:35；242 份 XML 共 1417 tests、0 failure/error、6 个已说明跳过。`verify-failure-matrix.sh boot` exit 0：`PASS: boot (3 real test reports)`；Boot 2/3/4 `EasyRedisGenerationRefreshIT` 各 1 test、0 failure/error/skipped。2026-12-26 在 `b334209…` 补跑 `scripts/verify-redis-compatibility.sh topologies`，Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各 93 tests（core 74、test-support 15、Boot 4 starter 4），合计 372 tests、0 failure/error/skipped，固定 digest 全部 PASS，报告在 `target/redis-compatibility/`；同日在 `a4c677c…` 执行 `verify-failure-matrix.sh all`，core/components/Boot 分别 3/5/3 份真实报告，共 26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，报告在 `target/failure-matrix/`；同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot 3/4 浏览器冒烟，各 1 test、0 failure/error/skipped，BUILD SUCCESS，SPA 渲染、鉴权与零浏览器异常断言通过 |
| 性能 / JMH | 本机连续两轮 PASS；不可变候选 CI 待执行 | 2026-12-28 自适应低开销调度后，正式 `verify-performance.sh PT10S PT2S` 连续两轮 exit 0，raw Lettuce 字节基线、upper-median 和 5% 阈值不变。第一轮 sync64 `0.394%/1.246%`、async64 `0.841%/0.125%`、sync4096 `1.480%/1.175%`、async4096 `1.271%/0.744%`（吞吐/P50）；第二轮依次 `1.944%/1.470%`、`0.101%/0.254%`、`1.636%/1.200%`、`0.822%/0.567%`。完整真实 Redis 矩阵和六项 serializer JMH 均通过，core `clean verify` 同步通过；本机报告保留在 `logs/performance-adaptive-gate-pass-1`、`logs/performance-adaptive-gate-pass-2`。历史 RC8 三次失败以及 2026-12-28 10ms 时间轮的 `5.700%/5.067%` 边缘失败和 sync64 `7.118%` 失败均保留；早期 easy 侧 external 资源矩阵未实际执行优化，不作为修复证据。本机结果不替代已合并、不可变候选的干净 CI 门禁 |
| 24 小时 soak | PASS（当前候选） | 2026-12-26 `verify-soak.sh PT24H` exit 0：requested=86,400,000ms、actual=86,403,024ms，四个独立 JVM 共 358,289,059 次成功操作、287 次经验证的断连重连、11,380 次采样；故障注入的 1,410 次 `faultErrors` 不属于测试失败。JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为 0，连接数 1→1；证据 `target/soak-24h/` |
| 升级、回滚、混合版本 | 不可变双 commit PASS；正式发布待验 | `9180b2a… → 5b34bdc…`：Boot 2 Standalone 三阶段与 Boot 3 三拓扑五阶段全 PASS，证据 `target/upgrade-compatibility/20261223T104127Z-5854/`；正式 release、Linux/预生产仍未完成 |
| 漏洞处置 | PASS（当前源码 OpenVEX 处置；依赖未修复） | 固定 Trivy 0.58.1 当前复验：raw FS 0、SBOM 18 条（16 CVE / 18 组件），新增 CVE-2026-47889、CVE-2026-59414（Boot 2/3 各一条）；OpenVEX v2 共16 statements精确覆盖18组件，filtered FS/SBOM 0。新CVE已核查官方公告和源码，Boot2/3 trailing-slash授权负例各2项通过；无公开同线升级，未伪造依赖修复。历史14/15、FS5/SBOM15保留 |
| 密钥泄露 | PASS（ER-528 当前复验） | 固定 Trivy 0.58.1 当前门禁的独立全严重级别 secret 扫描为 0 finding；不替代外部密钥管理审查 |
| SBOM / 许可证 | PASS（ER-528 当前复验） | 完整 SBOM 168 components；官方 CycloneDX 1.6 schema 与发布 invariants PASS，许可证 169/169 PASS。历史15条 SBOM 报告仅保留为旧基线证据 |
| 可复现构建 | PASS（ER-528 当前复验） | `verify-reproducible.sh` 最终 `PASS: 78 artifacts are byte-for-byte reproducible.`；历史 `5b34bdc…` 的 129 制品证据保留。当前结果不替代跨平台或签名 |
| PGP / SBOM 签名 | 未执行 | 无真实签名和验签报告；fail-closed 脚本不是签名 |
| Central staging | 未执行 | `autoPublish=false`；无真实 staging 关闭/释放证据 |
| 迁移与生产演练 | 未执行 | GO-01～GO-16、Alertmanager、Pod/SIGTERM、容量、滚动升级、备份恢复和 A/B 签收均未完成 |
| 发布治理 | 未执行 | 外部 required checks、私密漏洞渠道和真实 owner/namespace 未确认 |
| Release Notes / 升级指南 | 草案已准备 | [v2.0.0 Release Notes 草案](release-notes-v2.0.md)（含 Boot 2/3 → Boot 4 迁移指南），不是正式公告 |
| 历史基线切换（ADR-29 / ER-527，已取代） | 历史记录，不是当前门禁 | 当时发布清单为 14 模块含 BOM，JDK 17 全量 33 项目与发布物收缩 16 项目构建通过，SBOM 无 legacy 模块与旧漏洞版本；15 条原始发现与 OpenVEX 证据保留。该结果只证明当时收缩基线，不代表 ADR-30 三线工作区通过 |
| 三线发布恢复（ADR-30 / ER-528） | PASS（本地实施与验收完成；非发布 GO） | 发布清单 18 项（BOM + 17 模块）、BOM 17 项，根与 18 个发布项 effective `maven.deploy.skip` 全部 false；三条 consumer 已进入 workflow，Boot 2/3 consumer 与依赖树检查 PASS。33 项目 install、20 项目质量/发布构建、完整 SBOM/许可证、Trivy/OpenVEX/secret、78 制品可复现、API 首版 BOOTSTRAP 和 Boot 故障矩阵均已复验通过。当前候选完整 Docker 与 24 小时 soak 已通过，但正式性能门禁三次失败，真实签名/Central staging、外部治理和预生产未完成，整体发布继续 NO-GO |
| RC9 候选与发布坐标修复（2026-12-28） | RC9 unsigned candidate PASS；release consumer FAIL；RC10 修复仅本地 PASS | RC9 candidate run `52275281635` 在 `2f31b7b…` 的 Nightly 和正式性能均通过，不可变 tag `v2.0.0-RC9` 随后创建。Release run `52277866056` 的 Boot 2/3/4 consumer 因依赖分析仍检查 `io.github.easyredis` 开发坐标而失败，真实签名/Central staging 未执行，该 tag 不得复用。RC10 修复将三个 autoconfigure 和 Boot 4 starter POM 中七项依赖分析坐标改为 `${project.groupId}`，并增加 tracked POM 脚本回归检查；`scripts/verify-release-scripts.sh` PASS。隔离 release 副本以 JDK 17、`io.github.wrqtec:2.0.0-RC10-LOCAL` 执行原 CI Boot 2 consumer 命令，21 个 release reactor 项目 BUILD SUCCESS，boot2-consumer PASS（173.6s），证据 `logs/rc10-boot2-coordinate-fix.log`；该本地结果不替代 RC10 PR、不可变候选 CI 或真实 staging |
| RC10 候选与缓存 single-flight 修复（2026-12-29） | RC10 unsigned candidate FAIL；RC11 修复本地 PASS | RC10 candidate run `52282605100` 绑定 `164f513…`，正式性能通过，但完整 Nightly 的 Full JDK 8 / Docker tests 在 `ClusterMultiLevelCacheIT.concurrentMissesShareOneLoaderAndCaffeineExpiryIsBounded` 发现 loader 预期 1 次、实际 2 次，Record unsigned candidate result 未执行，未创建 tag 或 staging。根因是请求读取远端 miss 后、注册 flight 前，旧 flight 已完成并移除。RC11 修复要求新 flight 创建者在 loader 前二次读取远端并检查 `minimumVersion`。确定性真实 Redis 对照在旧实现的 standalone/cluster 均得到 loader=2，修复后均为 loader=1；缓存模块 6 项单测与 25 项 Docker 集成/故障测试全部通过，cache 及依赖的 4 个 reactor 项目 `-Pquality clean verify` PASS。证据 `logs/rc11-cache-flight-before-fix.log`、`logs/rc11-cache-flight-after-fix.log`、`logs/rc11-cache-quality-reactor.log`；不替代 RC11 PR、不可变候选 CI、真实签名或 staging |
| RC11 候选与命令超时取消队列修复（2026-12-29） | RC11 unsigned candidate FAIL；ER-530/531 PR #14 全部门禁 PASS | RC11 candidate run `52423979265` 绑定 `44c86bb…`，完整 Nightly（含前一候选失败的 Full JDK 8 / Docker tests）通过，正式性能失败且 Record unsigned candidate result 未执行，未创建 tag 或 staging。artifact `18105415393` 的四场景吞吐/P50开销分别为 sync64 `6.217%/18.354%`、async64 `5.837%/5.408%`、sync4096 `8.435%/8.823%`、async4096 `7.750%/5.455%`。RC10/RC11 归一化分配相同，cache 提交未造成分配回归；JFR 显示旧 HashedWheelTimer 的取消任务清理占用定时线程。ER-530 改为512个 deadline bucket 和调用线程取消；4线程 schedule/cancel 从 `5.719us/op` 降至 `1.461us/op`，同环境 standard 为 `1.427us/op`，GC time 从 `2435ms` 降至 `4ms`。9项调度器与7项资源生命周期测试通过，core及依赖3个reactor项目 `-Pquality clean verify` PASS，core 473项测试0失败，证据 `logs/rc12-command-quality.log`。真实Redis plain/expiring/bucket诊断1项测试通过，四轮原始结果保留且仍有波动，不作为正式5%门禁PASS，证据 `logs/rc12-timeout-after.log`。证据 `logs/rc11-performance/`、`logs/rc12-scheduler-before-us.log`、`logs/rc12-scheduler-after.log`。性能敏感 PR 新增同一正式脚本的预合并硬门禁；本地结果不替代 PR、不可变候选 CI 或真实 staging。PR #14 在 `31ce959…` 的 12 项检查全部通过，正式性能 run `52470726463` 的 sync64/async64/sync4096/async4096 吞吐/P50 分别为 `1.977%/2.963%`、`1.800%/1.651%`、`2.969%/4.366%`、`2.173%/1.767%`；合并到 `release/2.0.x` 的 commit 为 `61106591…` |
| RC12 候选与真实发布验证（2026-12-29） | RC12 unsigned candidate PASS；release FAIL；签名与 staging 未执行 | Candidate run `52473768794` 在 `61106591a4e147ab0c07fc73ea78d0e59a29de8f` 的 18 个 job 全部通过，result artifact `18124429341` 明确为 `PASS_UNSIGNED_CANDIDATE_GATES`；性能 artifact `18125562810` 的四场景吞吐/P50 为 sync64 `1.509%/1.158%`、async64 `2.003%/3.146%`、sync4096 `3.309%/3.515%`、async4096 `2.189%/0.080%`，不可变 tag `v2.0.0-RC12` 已绑定同一 commit。Release run `52476521976` 的 Boot 2/3/4 consumer 和正式性能通过，78 制品双隔离构建逐字节一致，但 API 脚本错误地以 `NONE is permitted only for the first 2.0.0 release and its SNAPSHOT` 拒绝 RC12；`.reproducible-build` 又因 `include-hidden-files: false` 无文件可上传，导致 release 失败。Lettuce evidence、升级、签名与 staging 因前置失败未执行，不能记为 PASS。浏览器首次 dispatch 实际创建 run `52476521976`；随后误建的排队 run `52476707457` 已取消且 job 数为 0，没有重复 staging。原始日志为 `logs/rc12-release-job-162340497968.log`、`logs/rc12-release-job-162340498022.log`；修复进入新 PR 和 RC13，RC12 tag 不复用。ER-532 回归先分别复现隐藏证据上传和 RC12 bootstrap 失败，修复后 `scripts/verify-release-scripts.sh` PASS，真实 SNAPSHOT API bootstrap 也通过；证据 `logs/rc13-release-scripts-red-api.log`、`logs/rc13-release-scripts-green.log`、`logs/rc13-api-bootstrap-real.log`，仍不替代 RC13 CI |
| RC13 候选与同步超时职责分离（2026-12-29） | RC13 unsigned candidate FAIL；ER-533 本地质量与双 Lettuce 矩阵 PASS | Candidate run `52483348634` 绑定 `c00c8e44755d8a0560acb4c8038da7c8479c3b08`，19 个 job 中 17 个成功，正式性能 job `162363233086` 失败且 candidate result 为 skipped；**未创建 RC13 tag，未执行签名或 staging，RC12 tag 保持不变**。sync/64B 吞吐开销 5.898%、P50 开销 13.218%，原始 artifact `18129981047` 已校验 SHA-256 `7bab6da16a57b8c9873297886d3fcc476a6b3c0c7e1efa7f3abae1b277efd773`。四轮吞吐开销为 15.216%、5.898%、5.142%、1.468%，不是单次异常轮。诊断确认同步 facade 已有 Lettuce 有界等待/取消，却仍创建协议超时调度；ER-533 候选设计仅让内建同步 dispatch 的 TimeoutSource 返回 `-1` 以复用同步等待，异步仍返回当前 timeout 并保留协议上界。不得全局关闭超时、改变 RESULT_UNKNOWN/重试矩阵或重跑挑绿；设计确认后须验证 Lettuce 6.1/7.8、动态更新、线程清理、同步超时和异步 abandonment，再经新 PR 与正式四场景 `<5%` 创建新候选。ER-533 本地 core quality 482 tests 通过，同步/异步真实超时 2 项通过，6.1.10 与 7.8.0 各 7 个真实套件、各 81 tests 全部通过；证据 `logs/er533-core-quality-verify.log`、`logs/er533-timeout-integration.log`、`logs/er533-lettuce-compatibility.log`。本地波动诊断不作为性能 PASS，正式 PR 性能与 RC14 尚未执行 |
| PR #16 正式性能复核（2026-12-29） | sync/64B PASS；async/64B FAIL；未合入、未创建 RC14 | Run `52492748002` 绑定 `49a15d9…`，其余 11 项 PR 检查通过。sync/64B 已降至 1.678%/1.534%，证明 ER-533 消除同步重复调度有效；async/64B 为 5.701%/6.162%，四轮吞吐开销 6.862%、3.634%、5.701%、4.869%，upper-median 仍失败。artifact `18133282460` 的 SHA-256 为 `403b1e9c540ddb3274f716af3ae02102c59f3bbf8ecfb8e6722596ac472b28d1`，原始文件在 `logs/pr16-performance/`。不得以较低轮次或 sync 通过替代 async 失败。ER-534 已按确认的单变量候选合并业务 future 与 core 完成 lambda，29 项生命周期/观测测试和 core quality 482 tests 通过；两轮 JMH 均稳定减少 24B/op，日志 `logs/er534-targeted.log`、`logs/er534-core-quality-verify.log`。该结果仍不替代正式 PR 性能与 RC14 |

## 2. 发布 workflow 的强制边界

`.github/workflows/release.yml` 的签名 job 依赖质量/供应链、可复现构建和升级兼容 job。升级 job 要求两个完整 40 位 commit，new 必须等于不可变 release tag commit，并执行 Boot 2 Standalone 三阶段与 Boot 3 三拓扑五阶段。RC9 release run `52277866056` 已实际执行但因 consumer 坐标门禁失败；签名 job 未运行。RC10 本地修复结果不能记为不可变候选 CI 通过。

即使 workflow 全绿，本文列出的预生产和外部治理项仍需实际证据；本地文件、口头确认或自动生成的“PASS”不能替代项目所有者授权。

## 3. 转为 GO 的必要条件

1. 所有硬门禁在同一不可变 RC commit 上通过；任何例外必须关联具体 finding、影响、补偿措施、具名风险接受人、到期日和后续任务。
2. 真实版本、groupId、GitHub Owner、Central namespace、GPG 和 Central 凭据已配置并通过 fail-closed 预检。
3. 签名、验签、SBOM、许可证、可复现、升级/回滚、故障、性能、soak 和 staging 证据与 RC 摘要一致。
4. 目标预生产演练由执行人 A、独立复核人 B 和业务负责人签收；外部 required checks 与私密漏洞渠道实际可用。
5. Boot 2/3/4 三线发布与维护范围已由所有者决策（2026-12-23，ADR-30）；ER-528 本地实施与验收已完成，包括当前发布集合的逐项漏洞处置、构建与复扫、API 首版 BOOTSTRAP 和 Boot 故障矩阵。当前候选完整 Docker 与 24 小时 soak 已通过；正式性能门禁三次失败，其他发布硬门禁仍须独立满足。OpenVEX 只陈述经核验的源码可达性，不能替代补丁、长期依赖维护、剩余风险披露或消费者应用审查。
6. 项目所有者明确授权发布；未获得授权前不得运行真实签名、上传、staging 或公开发布。

## 4. 仍需要外部提供的输入

- 最终版本、真实 groupId/Owner/SCM/Central namespace；
- GPG、Central、发布环境和受保护分支/required check 配置；
- 目标预生产环境、变更单、执行人 A/B、业务负责人及验收阈值；
- Boot 2/3 是否继续发布的旧 EOL 决策已被 ADR-30 取代；当前按 Boot 2/3/4 三线维护，不购买商业支持。ER-528 当前逐项处置与复扫已完成，但当前及历史 VEX 都只覆盖已审计源码路径，不覆盖消费者扩展或应用自身代码，也不替代依赖维护与消费者审查；
- 正式发布指令。本文不会代填这些输入，也不会代替所有者批准。
