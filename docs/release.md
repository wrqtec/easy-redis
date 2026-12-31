# 发布说明

当前开发坐标为 `io.github.easyredis:2.0.0-SNAPSHOT`，真实 GitHub Owner、Maven Central namespace、SCM 和版本只在发布临时副本中替换。当前没有执行签名、上传或公开发布。

## 2.0 企业级版本、分支与发布操作（ADR-31）

本规则参考 Druid 的同版本多模块发布方式，具体 RC、保护分支和 Central staging 规则以本项目 ADR-31 为准。GitHub 远端在下列命令中显式使用 `github`，避免误推到默认 Gitee `origin`。

| 阶段 | Maven 版本 | Git 分支 / Tag | 允许结果 |
|---|---|---|---|
| 功能开发 | `2.0.0-SNAPSHOT` | `feat/*` → PR → `master` | 开发，不是发布 |
| 候选 1 | `2.0.0-RC1` | `release/2.0.x` + `v2.0.0-RC1` | 验收和 validated staging，不公开 |
| 候选修复 | `2.0.0-RC2` | 新 commit + `v2.0.0-RC2` | 重跑全部门禁 |
| 正式 GA | `2.0.0` | 已认证 RC commit + `v2.0.0` | Central 手工发布 |
| 后续补丁 | `2.0.1-SNAPSHOT` → `2.0.1` | `release/2.0.x` / `hotfix/2.0.1` | 同一 RC 流程 |
| GA 后开发 | `2.1.0-SNAPSHOT` | `master` | 下一 minor |

### 1. 合入主线并冻结发布分支

功能分支必须先通过 GitHub PR 合入 `master`，不要在本地直接强推或绕过评审。PR 合入后：

```bash
git fetch github --prune
git switch master
git pull --ff-only github master
# 确认 PR 合并后的 commit 就是本次候选基线。
git rev-parse HEAD
git switch -c release/2.0.x
git push -u github release/2.0.x
```

若 `release/2.0.x` 已存在，不得重复创建；修复通过 PR 合入该分支，并使用下一个 RC 号。`master`、`release/*` 应通过 GitHub Rulesets 禁止直推、force push 和删除；`v*` Tag 也应设置不可变保护。外部保护配置必须截图或导出留证，文档不能代替真实设置。

### 2. 运行无签名 RC 门禁

在 GitHub Actions 选择 **Release candidate gates**，ref 选择 `release/2.0.x`，`candidate_version` 输入 `2.0.0-RC1`。也可在已安装并登录 `gh` 的维护机执行：

```bash
gh workflow run release-candidate.yml \
  --repo wrqtec/easy-redis \
  --ref release/2.0.x \
  -f candidate_version=2.0.0-RC1
gh run watch --repo wrqtec/easy-redis --exit-status
```

该工作流把候选版本绑定到唯一 commit，运行完整 Nightly 兼容/供应链矩阵和正式性能门禁。只有全部通过才进入下一步；结果中的 `PASS_UNSIGNED_CANDIDATE_GATES` 明确不是签名、生产 GO 或 GA 发布。失败后修复并递增 RC，不能移动旧 Tag 或挑选一次偶然绿色结果。

### 3. 创建不可变 RC Tag 并验证真实 staging

从候选结果 `candidateCommit` 复制完整 40 位 commit，不能凭当前本地 HEAD 猜测：

```bash
CANDIDATE_COMMIT=<候选结果中的完整40位commit>
git fetch github --tags
git cat-file -e "${CANDIDATE_COMMIT}^{commit}"
git tag -a v2.0.0-RC1 "$CANDIDATE_COMMIT" -m 'easy-redis 2.0.0 RC1'
git push github v2.0.0-RC1
```

对 RC 调用 `release.yml`，输入 `version=2.0.0-RC1`、`owner=wrqtec`、`group_id=io.github.wrqtec`，以及经评审的 `upgrade_old_commit` 和等于上述候选 commit 的 `upgrade_new_commit`。owner/namespace 必须先在 Central 验证；GPG/Central 凭据只放 GitHub `release` 环境 secrets。`autoPublish=false`，RC staging 不得作为 GA 公开。

### 4. RC 全绿后创建 GA Tag

必须确认同一 `CANDIDATE_COMMIT` 的 Nightly、性能、升级回滚、安全、真实签名/staging、生产 GO-01～GO-16 完成并按 docs/production.md 第 1 节生效的治理模式（多人 A/B 双人复核，或单人维护者终责 + 显式风险接受清单）完成复核签收与 changeId 登记。任一源码变化都返回新 RC。没有变化时：

```bash
git tag -a v2.0.0 "$CANDIDATE_COMMIT" -m 'easy-redis 2.0.0'
git push github v2.0.0
gh workflow run release.yml \
  --repo wrqtec/easy-redis \
  --ref release/2.0.x \
  -f version=2.0.0 \
  -f owner=wrqtec \
  -f group_id=io.github.wrqtec \
  -f upgrade_old_commit=<已评审的完整40位旧commit> \
  -f upgrade_new_commit="$CANDIDATE_COMMIT"
```

最终 `release.yml` 会再次执行性能门禁；它现在是签名 staging 的硬前置。所有 job 通过后，由发布负责人在 Central Portal 对明确的 `2.0.0` validated staging 执行手工发布。不得发布 RC，不得以“staging 已验证”代替公开仓库查询。GA 后分别通过 PR 将 `master` 改为 `2.1.0-SNAPSHOT`、`release/2.0.x` 改为 `2.0.1-SNAPSHOT`，并归档 commit、workflow run、制品/签名 SHA-256、Central 查询和手工发布记录。

---

本地普通发布制品与供应链检查：

```bash
./mvnw -Pquality,release-artifacts clean verify
./scripts/verify-sbom.sh target/easy-redis-sbom.json
./scripts/verify-licenses.sh
./scripts/verify-trivy.sh target/easy-redis-sbom.json target/trivy
# 同一入口输出 fs/sbom、VEX 过滤后 fs/sbom、secret、misconfig 六份 SARIF；任一项非零或缺失都失败。
./scripts/verify-reproducible.sh
```

签名发布由独立 `release-signed` profile 和 `.github/workflows/release.yml` 处理；缺少真实 Owner、GPG 或 Central 凭据必须失败。Central 仅 validated staging，`autoPublish=false`。

workflow 必须提供 `upgrade_old_commit` 和 `upgrade_new_commit` 两个完整 Git commit，new 必须等于不可变 release tag 的 commit；Boot 2 Standalone 三阶段和 Boot 3 Standalone/Sentinel/Cluster 五阶段全部通过后才进入签名 staging。当前状态见 [RC 硬门禁评审](release-readiness.md)，版本说明见 [Release Notes 草案](release-notes-v2.0.md)；两者均不是发布授权。

完整门禁、空 API Javadoc 边界和凭据要求见 [build.md](build.md)。发布前还必须完成目标版本的 Docker 四模式、跨 Boot/JDK、Revapi、Trivy、可复现和外部消费端验证；skip 或不可用的检查不得写成通过。

维护窗口、EOL 与安全响应以 [maintenance.md](maintenance.md) 为准。每个 PR 必须通过完整 reactor 的 `dependency-review`，登记依赖差异不等于兼容证明。首个 GA 前，项目所有者还必须把该检查设为外部 required check，并开通、验证真实私密漏洞报告入口和负责人；当前这些外部能力均未配置，不能宣称已经具备。

---

## v0.1 发布检查单

v0.1 不执行真实发布；本检查单是把"发布前必须全绿"的门禁逐条落到当前真实状态。状态取值：**本地已验证**（本机真实跑过，结果见下文报告区）、**需 CI**（依赖 Linux/Docker/矩阵环境，本地不能宣称通过）、**需凭据**（依赖真实 Owner/GPG/Central，v0.1 一律 fail closed 干跑）。

| # | 门禁 | 命令 / 入口 | 状态（2026-11-25 核实） |
|---|---|---|---|
| 1 | 质量门（Checkstyle/PMD/SpotBugs/测试/覆盖率等 `quality` profile 全部检查） | `./mvnw -Pquality clean verify` | **本地已验证：通过**（2026-11-25 重跑，javadoc `{@link}` 与编码缺陷修复后 23 模块 BUILD SUCCESS，见报告区 §1） |
| 2 | 发布制品（javadoc jar、flattened POM、SBOM 聚合） | `./mvnw -Pquality,release-artifacts clean verify` | **本地已验证：通过**（2026-11-25 重跑 BUILD SUCCESS，17:58 min，javadoc jar 全部产出，见报告区 §1） |
| 3 | 契约测试（core 全量单测 + Boot2/Boot3 装配契约 + 序列化三实现） | 随 `verify` 执行 | **本地已验证：全绿**（在跳过 javadoc 的完整 `verify` 中全部模块 SUCCESS，见报告区） |
| 4 | 四模式 TCK（Standalone/Master-Replica/Sentinel/Cluster，Testcontainers） | `./mvnw -Pdocker-verify verify` | **需 CI（需 Docker）**：本地未运行，不得写成通过 |
| 5 | 故障验收（超时/重连/背压/停机故障注入） | core 单测 + `docker-verify` 故障套件 | **部分本地已验证**（ER-151：七类场景中五类有本机可运行单测，全部通过，见报告区 §7）；**真实网络故障注入需 CI（需 Docker）**：本地未运行 |
| 6 | SBOM 生成 + schema 校验 | `verify` 产物 `target/easy-redis-sbom.json` → `./scripts/verify-sbom.sh` | **本地已验证：通过**（2026-11-25 脚本端到端跑通：官方 CycloneDX 1.6 schema 校验 + release invariants 全过；serialNumber 冲突已裁决——invariants 放宽为"缺席合法、存在必须 UUID URN"，可复现构建优先，见报告区 §2） |
| 7 | 签名（jars + SBOM，`sign-sbom.sh` / `verify-signatures.sh`） | `release-signed` profile | **需凭据**：`GPG_PRIVATE_KEY` 等缺失时 `check-release-environment.sh --signed` fail closed（已干跑验证，exit 1，不打印凭据） |
| 8 | 可复现构建（两份隔离副本逐产物 sha256 比对） | `./scripts/verify-reproducible.sh` | **本地已验证：通过**（2026-11-25：87 个产物字节级一致，证据留存 `.reproducible-build/`（first/second.sha256、双份构建日志、result.txt），见报告区 §3） |
| 9 | Staging dry-run（坐标重写 + validated staging，autoPublish=false） | `prepare-release.sh` + `release.yml` staging job | **坐标重写：本地已验证通过**（临时副本 dry-run，见报告区）；**实际上传 staging：需凭据**（v0.1 不执行） |
| 10 | 发布环境 fail-closed | `./scripts/check-release-environment.sh [--artifacts|--signed]` | **本地已验证：通过**（5 个用例干跑，全部符合预期，见报告区） |

## 从空环境复现构建与运行

前置（全部真实可获取，无隐藏步骤）：

- JDK 17（主构建；Boot 3 模块与示例需要）+ JDK 8（仅当单独编译 core/Boot2 的 Java 8 字节码基线时用于核对；主构建在 JDK 17 下通过 `release=8` 产出 8 字节码，无需本机安装 JDK 8）。
- Maven 不需要预装：使用仓库自带 `./mvnw`（Windows 用 `mvnw.cmd`），首次构建需访问 Maven Central。
- Docker 仅在跑 `-Pdocker-verify`（四模式 TCK/故障验收）时需要；不启用该 profile 则不需要。
- 文档类门禁额外需要 `curl`、`node`/`npm`（`verify-sbom.sh` 下载并校验 pinned CycloneDX 1.6 schema）。

步骤：

```bash
git clone <repo> && cd easy-redis

# 1. 质量门 + 单测（默认 quality 已启用；-Pjava17-modules 在 JDK17+ 自动激活 Boot3 与示例）
./mvnw clean verify

# 2. 发布制品（javadoc jar + flattened POM + 聚合 SBOM）
./mvnw -Pquality,release-artifacts clean verify

# 3. SBOM 校验（官方 CycloneDX 1.6 schema，pinned commit + sha256）
./scripts/verify-sbom.sh target/easy-redis-sbom.json

# 4. 可复现构建（两份隔离副本、独立本地仓库、逐产物 sha256 比对，约 25 分钟）
./scripts/verify-reproducible.sh

# 5. 需 Docker 的四模式 TCK 与故障验收（发布前必跑）
./mvnw -Pdocker-verify verify

# 6. 发布环境与坐标（fail closed；占位坐标/缺失凭据必须失败）
./scripts/check-release-environment.sh --artifacts
```

Windows 注意：javadoc 编码已固化在根 pom（`<encoding>UTF-8</encoding>`），GBK 区域不再需要 CLI 追加 `-Dencoding=UTF-8`（2026-11-25 起）。

## v0.1 门禁真实报告（2026-11-23/24 本机实测）

### 1. 质量门 + 发布制品构建 — 通过（2026-11-25 复验）

命令：`./mvnw -Pquality,release-artifacts clean verify`（JDK 17，Windows 11，GBK 区域，临时干净副本）。

结果（2026-11-25）：**BUILD SUCCESS**，23 个模块，总耗时 17:58 min；质量门（Checkstyle/PMD/SpotBugs/javaformat/覆盖率）全部通过，core 全部测试（含四模式 Ops/pipeline/transaction/scan/script/pubsub/健康/停机/指标/ER-151 故障与安全套件 28 项）、Boot2/Boot3 装配与 readiness/@RedisListener 测试、三个序列化实现测试全绿，javadoc jar 全部产出，聚合 SBOM 生成。

历史根因（2026-11-23/24 发现，已修复）：

- **真实代码缺陷（已修复）**：boot2/boot3 `RedisListenerErrorHandler.java` 的 javadoc `{@link io.github.easyredis.core.exception.EasyRedisSerializationException}` 引用了不存在的类（实际类名为 `RedisSerializationException`），doclint `all` 下报 `error: reference not found`。→ 已改为正确类名，任何平台均可通过。
- **环境性缺陷（已修复）**：根 pom 的 `project.build.sourceEncoding=UTF-8` 未透传给 javadoc，GBK 平台对含 em-dash 的源文件报 `unmappable character`。→ 根 pom `maven-javadoc-plugin` 已显式配置 `<encoding>UTF-8</encoding>` 与 `<docencoding>UTF-8</docencoding>`，不再依赖平台默认编码，亦无需 CLI 追加 `-Dencoding=UTF-8`。

### 2. SBOM 校验 — 通过（2026-11-25 复验，脚本端到端跑通）

对象：`target/easy-redis-sbom.json`（2026-11-25 由完整 `-Pquality,release-artifacts clean verify` 构建产出）。

- **脚本端到端：通过（2026-11-25）**：`./scripts/verify-sbom.sh` 完整跑通——pinned commit `55343ba1` 的三个 schema 下载并核对 sha256，ajv（pinned lockfile `npm ci`）官方 CycloneDX 1.6 schema 校验 `valid`，release invariants 全部通过。2026-11-24 的 raw.githubusercontent.com 超时为一次性网络波动，非脚本缺陷。
- **serialNumber 冲突：已裁决并解决（2026-11-25）**：保留根 pom `includeBomSerialNumber=false`（可复现构建优先——随机 UUID 会让两份隔离构建的 SBOM sha256 必然不同），`verify-sbom.sh` invariants 放宽为"serialNumber 缺席合法；存在时必须是 UUID URN"。CycloneDX 规范中 serialNumber 为可选字段，此裁决不降低合规性。
- 历史记录（2026-11-24）：schema 曾手工补齐后按脚本同等参数校验通过（96 个 components，`metadata.component=io.github.easyredis:easy-redis-parent:1.0.0-SNAPSHOT`）。

### 3. 可复现构建 — 通过（2026-11-25 复验）

命令：`./scripts/verify-reproducible.sh`（2026-11-25，临时干净副本，两份隔离构建使用独立本地仓库）。

结果：**PASS: 87 artifacts are byte-for-byte reproducible.**（含 SBOM；清单排除 `target/it/`、`target/local-repo/` 等时间戳测试脚手架）。证据留存：`.reproducible-build/`（`first.sha256`、`second.sha256`、`first-build.log`、`second-build.log`、`source.txt`、`result.txt`、`reproducibility.diff` 为空）。

历史（2026-11-23）：first 副本曾在 `attach-javadocs` 失败（javadoc `{@link}` 缺陷 + GBK 编码），修复后本次通过。

### 4. 发布环境 fail-closed 干跑 — 通过（5/5 符合预期）

`./scripts/check-release-environment.sh`（2026-11-23）：

| 用例 | 退出码 | 输出要点 |
|---|---|---|
| 无 env + `--artifacts` | 1 | `RELEASE_OWNER is missing or blank` |
| `RELEASE_OWNER=easyredis`（占位） | 1 | `is the development placeholder` |
| 真实三件套（`somebodyreal`/`io.github.somebodyreal`/`9.9.9-DRYRUN`）+ `--artifacts` | 0 | `Release environment validated (--artifacts); no credential values were printed.` |
| 同三件套 + `--signed`（无 GPG/Central env） | 1 | `GPG_PRIVATE_KEY is missing or blank` |
| `RELEASE_VERSION=1.0.0-SNAPSHOT` | 1 | `Snapshot versions must not enter a release workflow.` |

全部用例不打印任何凭据值（脚本设计上只回显校验结论）。

### 5. 坐标重写 dry-run — 通过

命令：临时副本（tar 排除 `.git`/`.reproducible-build`/`target`）上 `RELEASE_OWNER=somebodyreal RELEASE_GROUP_ID=io.github.somebodyreal RELEASE_VERSION=9.9.9-DRYRUN ./scripts/prepare-release.sh`（2026-11-23）。

结果：exit 0；输出 `Updated 70 groupId and 4 standalone parent/dependency version references in 21 POMs.` 与 `Release coordinates verified: groupId=io.github.somebodyreal, version=9.9.9-DRYRUN, owner=somebodyreal.`。抽查顶层 pom `groupId` 已改写；副本中残留的 `io.github.easyredis` 字样仅为 `automatic.module.name`（Java 模块名，非 Maven 坐标，属预期）。临时副本已删除，未污染工作区。

### 6. 需 CI / 需凭据（本地不可宣称）

- 四模式 TCK、**真实网络故障注入 IT**（`StandaloneFaultInjectionContractIT`：Toxiproxy 中途断连→ER-CMD-002 / 延迟注入→超时路径 / 断连恢复自动复用）、跨 Boot/JDK 矩阵、Revapi、Trivy：需 CI（Docker/矩阵环境），v0.1 本地未运行。
- GPG 签名与 Central staging 上传：需真实凭据，v0.1 仅以上述 fail-closed 干跑为证，不执行真实签名与上传。

### 7. ER-151 故障与安全验收 — 本地五项全绿 + 两项需 CI（2026-11-25）

任务范围：Redis 未启动、超时但已执行、重连风暴、队列饱和、TLS/ACL、停机 drain、资源泄漏七类场景。验收标准：无未解释的连接/线程泄漏；背压与 UNKNOWN 行为符合设计。ER-151 不改 `src/main` 生产代码，仅补测试与登记。

| 场景 | 覆盖位置（本机可运行单测） | 本机结果 |
|---|---|---|
| Redis 未启动 | `LettuceConnectionFactoryTests`（懒连接失败、`connectTimeout` socket 选项生效）＋ `ReconnectStormFailFastTests`（连接获取失败逐命令 fail fast）＋ `ResourceLeakVerificationTests`（失败连接的 close 周期无泄漏） | 通过 |
| 超时但已执行 | `RetryTests.executorNeverReplaysUnknownResults`（ER-CMD-002 不重放、maxAttempts=1）＋ 需 CI：`StandaloneFaultInjectionContractIT.injectedLatencyDrivesTheCommandTimeoutPath` | 单测通过；IT 未运行（需 Docker） |
| 重连风暴 | `ReconnectStormFailFastTests`（50 次命令 50 次连接获取，无堆积无盲重试；`TlsAclConfigurationTests.baseOptions…` 锁定 `REJECT_COMMANDS`＋lettuce 默认自动重连退避语义）；恢复自动复用需 CI：`…clientAutomaticallyServesTrafficAgainAfterReconnect` | 单测通过；IT 未运行（需 Docker） |
| 队列饱和 | `BackpressureGuardTests`（ER-BP-001/ER-BP-002、close 释放许可）＋ `BackpressureRecoveryTests`（饱和拒绝后许可释放、executor 恢复可用；异步许可持有至完成） | 通过 |
| TLS/ACL | `RedisUrisTests`（URI 级 ssl/verifyPeer/凭据/sentinel）＋ `TlsAclConfigurationTests`（TLS→RedisURI ssl+verifyPeer 映射、ACL username/password 主从一致、无密码 ACL、baseOptions 断连语义） | 通过 |
| 停机 drain | `WorkScopeManagerTests`（含新增 drain 中断路径）、`EasyRedisShutdownCoordinatorTests`（阶段顺序/超时强制/幂等）、`DefaultEasyRedisClientShutdownDrainTests`（drain 期间新命令拒绝、drain 超时脏关闭上报、并发 close 单飞、close 幂等） | 通过 |
| 资源泄漏 | `ResourceLeakVerificationTests`（lettuce 线程数前后对比：失败连接 close 周期、共享 resources 引用计数、并发 close 单飞）＋ `EasyRedisClientResourcesTests`（owned/external 关闭语义） | 通过 |

- **中途断连 → ER-CMD-002**：仅 `StandaloneFaultInjectionContractIT.midCommandDisconnectSurfacesResultUnknownWithoutReplay` 覆盖，需 Docker，本机未运行，不宣称通过。
- **发现的设计缺口（不修，登记 ER-152 候选）**：`docs/design.md:638` 要求 TLS 走 Lettuce `SslOptions`（TLS1.2/1.3、CA/PEM、可选 mTLS），当前生产实现仅 `RedisURI` 级 `ssl/verifyPeer`（`RedisUris.applyCommon`），无 `SslOptions` 组装；另 sentinel+TLS 组合下 sentinel 子 URI 是否同样启用 ssl 存在设计歧义。两者均不影响 M1 门禁（本机无真实 TLS/Redis 环境），列入 ER-152 时与设计负责人确认。
- 门禁 1/2 登记的 javadoc `{@link}` 缺陷（boot2/boot3 `RedisListenerErrorHandler`）已于 2026-11-25 修复并复验通过（见 §1）。

### 证据更新记录

- 2026-11-23：主构建失败根因定位（javadoc `{@link}` 缺陷 + GBK 编码）；可复现构建失败证据留存 `.reproducible-build/`；check-release-environment 5 用例干跑；prepare-release dry-run（70+4 处改写，21 POMs）。
- 2026-11-24：`-Dencoding=UTF-8 -Dmaven.javadoc.skip=true` 全量构建 BUILD SUCCESS（17 模块，core/boot2/boot3/序列化契约测试全绿）产出 SBOM；CycloneDX 1.6 官方 schema 校验通过（96 components）；发现 serialNumber 门禁冲突；`verify-sbom.sh` 端到端受本机网络限制未跑通（schema 手工补齐后同等校验通过）。
- 2026-11-25：javadoc `{@link}` 缺陷修复（`RedisSerializationException`）+ 根 pom javadoc 显式 UTF-8 编码；`verify-sbom.sh` serialNumber 不变量放宽（缺席合法，裁决=可复现构建优先）；boot2/boot3 配置元数据 hints 修正（mode `master-replica`、read-preference `master/replica/prefer-replica`）；`-Pquality,release-artifacts clean verify` 复验 BUILD SUCCESS（23 模块，17:58 min，门禁 1/2 转"通过"）；`verify-sbom.sh` 端到端跑通（门禁 6 转"通过"）；`verify-reproducible.sh` 复验 PASS（87 产物字节级一致，门禁 8 转"通过"，证据留存 `.reproducible-build/`）；ER-150 四模式 TCK+六示例交付（587 测试基线）；ER-151 故障与安全验收 28 项新单测全绿。

## 3. v0.2 M2 本机验收记录

2026-12-02 在 Windows 11、JDK 17、Docker 29.2.1 上完成以下补充验收。Redis 使用固定 digest 的 `7.4.2-alpine` 镜像，Toxiproxy 使用 `2.12.0`；为避免外网镜像仓库超时，本机将已按 digest 拉取的镜像映射为测试参数中的本地引用。所有 Redis/Lua/故障测试均启动真实容器，没有 mock、embedded Redis 或条件跳过。

| 范围 | 实际结果 |
| --- | --- |
| `easy-redis-test-support` | 单元测试 17 项（仅“Docker 不可用”用例因本机 Docker 可用而条件跳过）；真实 IT 16 项通过，覆盖 Cluster、MasterReplica、Sentinel、Standalone、Toxiproxy、Prometheus |
| `easy-redis-core` | 单元测试 409 项通过；真实 IT 73 项通过：Cluster 20、MasterReplica 17、Sentinel 17、Standalone 16、StandaloneFaultInjection 3 |
| `easy-redis-lock` | 单元测试 90 项通过；真实 IT 3 项通过：真实 Lua/锁等待、Sentinel failover/fencing、Redis kill fail-closed，以及真实 OS 多进程互斥 |
| `easy-redis-ratelimit` | 单元测试 12 项通过；真实 IT 3 项通过：真实 Lua burst/并发/script reload、Sentinel failover 窗口、Redis kill 异常传播 |
| Grafana/Prometheus | 22 panels、19 个查询、11 条告警、22 个固定规则样例通过；规则由 Prometheus `v2.53.0` 的 promtool 验证 |
| M2 质量门禁 | JDK 17 下 format/license/Checkstyle/dependency analysis 通过；相关 core、lock、ratelimit、resilience4j、Boot2、Boot3 测试全部通过 |

事务修复已覆盖四种拓扑的同一合同：Cluster 跨槽在发送任何 Redis 命令前失败，其余事务使用按拓扑发现的独立 master 连接。`MULTI`、业务命令、`EXEC` 固定在同一物理连接；Sentinel 每次借用重新发现 master。故障注入用例验证命令在途断链返回 `ResultUnknownException`，不自动重放。

上述数字是 M2 验收记录，不替代第 1 节正式发布前的跨 Boot/JDK、Revapi、SBOM/Trivy、可复现构建和外部消费端检查。M3 的连接 generation、外部配置源、审计持久化等仍未包含在 v0.2 中。

## 4. v0.3 M3 幂等阶段验收记录（进行中）

2026-12-02 完成 ER-300～303，尚不代表整个 M3 已达到发布候选。`easy-redis-idempotency` 单元测试 18 项通过；真实 Redis IT 22 项通过，其中 Cluster/Standalone 状态合同各 10 项、Toxiproxy/Redis kill 故障合同 2 项，均非 skip。

Boot2/Boot3 分别通过 4 项真实 Spring 代理幂等测试和 4 项事务同步测试，覆盖普通/null 结果重放、不同指纹拒绝、PROCESSING 并发、无结果失败、超限 UNKNOWN、rollback RETAIN/RELEASE。全反应堆 18 个模块的 format、license、Checkstyle、dependency analysis 与测试通过。

故障验收包含 12 方并发仅一个 owner、处理租约到期 UNKNOWN、afterCommit 失败、精确 owner/generation/fingerprint 对账、状态丢失后允许新占位但旧 owner 完成失败、Redis kill 和脚本在途 partition 的 `ResultUnknownException`。人工对账流程见 `docs/observability/runbook.md`。这些证据不构成绝对 Exactly-Once 承诺，业务数据库仍需唯一约束。

ER-310～312 新增 `easy-redis-bloom`：单元测试 4 项通过；Standalone/Cluster 真实 IT 各 5 项，另有真实 Redis/Toxiproxy/OS 进程故障 IT 3 项，合计 13 项通过。覆盖参数数学、容量告警、误判率抽样、双写回填、500 个并发 writer、SWITCHING 写入、旧 reader 刷新、abort/resume、DUAL 中强杀恢复、CAS 后强杀退休，以及脚本在途 UNKNOWN 和 Redis kill。全反应堆 19 个模块质量门禁通过。普通 BF 不支持单删；新增 bit 计数是近似统计而非唯一元素数。

2026-12-03 完成 ER-320～324 `easy-redis-cache`：单元测试 3 项通过；Standalone/Cluster 真实 IT 各 9 项，另有版本/Redis 故障 IT 3 项，合计 21 项通过。覆盖 local/remote/NULL/tombstone、Caffeine expireAfterWrite、single-flight、stale refresh、TTL 抖动、Pub/Sub 版本失效、afterCommit、reconciler、版本损坏、staleIfError、过期重建、在途 loader 与无通知直写恢复。Boot2/Boot3 各通过 2 项真实 Spring `@EasyCacheable` 代理测试。全反应堆 19 模块质量通过，Boot2 Starter 对齐 Caffeine 3.1.8。缓存仍只承诺显式版本边界下的最终一致，不宣称强一致。

2026-12-08 完成 ER-330 generation 路由核心：`GenerationRoutingClient` 支持直接注入新 client、readiness、普通/嵌套异步命令路由、scope/AutoCloseable lease 和旧代有界关闭。core 单元测试 415 项通过，其中 generation 6 项；真实 Redis generation IT 1 项通过，覆盖普通命令切代及 Pub/Sub 订阅固定旧代。全反应堆 19 模块质量通过。Boot 自动轮换及各资源专属退出指标仍由 ER-331 完成。

2026-12-08 完成 ER-331 有界资源退出：SCAN 游标绑定 generation 并在跨代恢复时失败，旧 session 到期失效；长生命周期 scope 迁移新代，旧 WorkToken 失效；固定租约与 watchdog 锁均在原代退出后转为 LOST；Pub/Sub 支持连续换代重建。core/lock/test-support 合计 527 项单元测试及质量门禁通过。本阶段未以单元测试替代真实 Redis 验收。

2026-12-08 完成 ER-332 热 key 治理：默认关闭，采样后按含动态租户前缀的物理 key 计算带密钥 HMAC-SHA-256，10 桶滑动窗口和每桶容量均有界，map 不保存原始 key。`easyredis.hotkey.*` 指标只带 instance 标签。独立 opt-in 微基准记录 disabled/1%/100% 的吞吐和分配，1% 采样为 32,356,805 ops/s、30.91ns/op、相对 disabled 额外 5.54B/op；这不是 JMH 或端到端 SLA。相关反应堆 805 项单元测试通过，完整数据见观测 runbook。

2026-12-09 完成 ER-333 多租户完整示例：新增 `examples/multi-tenant`，覆盖动态前缀和 `instance-isolated` 两种模式、H2 独立表、显式异步租户传播及安全边界；同时修复 Boot2/Boot3 动态 `KeyPrefixStrategy` 装配和 `@EasyRedisInstance` 构造器注入。示例 6 项单元测试与 2 项真实 Redis IT 通过，Boot2/Boot3 各 101 项单元测试通过。

2026-12-09 完成 ER-334 发布验收修复：Boot2/Boot3 通过 opt-in `easy.redis.refresh.generation-enabled` 和 `generation-max-retention` 将候选物理 client 发布到稳定 generation 门面，候选失败保留旧代，回滚生成下一代；每代 wrapper 同时关闭物理 client 和对应连接工厂。core 431 项单元测试与 75 项真实 IT 通过，其中新增 Pub/Sub 注入订阅失败测试验证消息丢失窗口、失败指标和下一代重试恢复；Boot2/Boot3 各 104 项单元测试及各 1 项真实 Redis/Toxiproxy IT 通过，验证故障时保持旧代、数据保留、连接恢复、旧代引用归零及线程退出。

最终 `JAVA_HOME=jdk17 ./mvnw -Pquality,docker-verify verify` 在 Docker Desktop 29.2.1 上通过全部 28 个 reactor 模块，BUILD SUCCESS，耗时 9 分 36 秒。同步修复旧示例未以命令行参数覆盖 Docker 端点、Pub/Sub raw envelope 和 pipeline raw INCR 的测试假设，以及 Boot 2 smoke 未显式管理 Caffeine 3.1.8 的问题。

## 5. v0.4 M4 只读监控验收记录

2026-12-09 完成 ER-400 独立监控装配：`easy-redis-monitor` 不再是 Boot Starter 的传递依赖，默认关闭；启用时必须显式配置 `easy.redis.monitor.required-role`，缺少 Web MVC 或 Spring Security 依赖时启动失败并给出 artifact 提示。Boot2/Boot3 各有 6 项装配条件测试，monitor 有 2 项角色校验测试，build contract 检查两个 Starter 均不暴露 monitor。`./mvnw -Pquality -pl easy-redis-monitor,easy-redis-autoconfigure-boot2,easy-redis-autoconfigure-boot3,easy-redis-build-tests -am verify -DskipITs` 的 19 个相关 reactor 模块全部通过。

2026-12-09 完成 ER-401 服务端只读采集：每个实例使用显式 monitor-only ACL、独立 Lettuce 连接和 ClientResources，仅执行 PING/INFO 及白名单 CLUSTER/SENTINEL 子命令，不保留原始响应或敏感字段。`ServerMonitorGroup` 对实例独立调度并共享全局并发预算，覆盖单飞、超时、last-good/STALE、critical 启动失败与有界关闭。monitor 15 项单元测试通过；Standalone/Cluster/Sentinel 各 3 项真实 Redis IT 通过，共 9 项，验证最小 ACL、写命令/管理命令 NOPERM、失败隔离和线程退出。`./mvnw -Pquality,docker-verify -pl easy-redis-monitor verify` 通过。

2026-12-09 完成 ER-402 客户端指标与本地趋势：`MicrometerClientMetricsSource` 按逻辑实例读取 `easyredis.*` Counter/Gauge/Timer，标签仅保留 instance/command/outcome/resource，并携带既有热 key HMAC 快照；不伪造不存在的 BigKey 专属指标。`ClientMetricsMonitor` 提供 PROCESS_INSTANCE 单进程快照和默认30分钟的有界趋势，series/总点数硬上限、溢出计数、Counter/Timer delta 和 reset 标记均已覆盖测试，关闭后调度线程退出。monitor 21 项单元测试通过，`./mvnw -Pquality -pl easy-redis-monitor -am verify -DskipITs` 通过。

2026-12-09 完成 ER-403 只读监控 API 与 SPA：Boot2/Boot3 使用各自 Spring Security API 配置高优先级专用安全链，HTTP Basic 用户必须具备显式角色，未认证401、角色不足403；只开放 GET API、静态页面和 self CSP，没有命令或写操作接口。SPA 不依赖构建链或 CDN，动态内容只通过 textContent 写入，并明确 PROCESS_INSTANCE、application、pod 和 scrapeTime。monitor 21 项、Boot2/Boot3 各 112 项单元测试通过，包含真实 MockMvc 鉴权、静态资源、CSP、未知实例和写方法拒绝测试；`./mvnw -Pquality -pl easy-redis-monitor,easy-redis-autoconfigure-boot2,easy-redis-autoconfigure-boot3 -am verify -DskipITs` 通过。

2026-12-09 完成 ER-404 监控语义验收：Grafana 升级到 meter catalog v5，新增 generation/PubSub/hot-key 四组查询面板，现27 panels、26条PromQL；本地SPA与Grafana分别明确PROCESS_INSTANCE/delta/reset和Prometheus跨进程rate/histogram_quantile语义。`scripts/verify-dashboard.js` 支持FunctionCounter并校验28个目录指标、名称/标签、布局、runbook链接和真实告警锚点；11条部署告警全部链接到具体处置章节。完整Node校验、promtool 2.45.3规则和样本测试、`AlertRulesContractTests` 2项测试均通过。

2026-12-09 完成 ER-405 v0.4 发布验收：使用Node.js 22驱动真实Chrome，在Boot3随机端口Tomcat、真实Spring Security、`DefaultClientMetricsMonitor` 和静态SPA上验证401/403、只读API、写方法拒绝、实例数据与趋势渲染，浏览器异常为0；截图保存在 `easy-redis-autoconfigure-boot3/target/monitor-browser-smoke.png`。常规构建中该测试默认跳过，显式开启后缺少Node/Chrome或页面异常会失败，不以MockMvc冒充浏览器验收。Boot2的112项MVC/装配回归与Boot3的113项测试（仅未开启的真实浏览器用例跳过1项）均通过，相关reactor quality通过。

JDK17单线程微基准实测：INFO解析100,000次为233,941.879 ops/s、4,274.566 ns/op、8,167.245 B/op；从200个Micrometer meter读取本地快照10,000次为4,845.180 ops/s、206,390.660 ns/op、483,904.065 B/op。它们只描述本机解析/读取开销，不是Redis端到端SLA或生产容量承诺；默认禁用不会创建采集器或调度线程。复现命令见 `docs/config.md` 9.4节。

## 6. v1.0 M5 稳定化验收记录（进行中）

2026-12-09 完成 ER-500 Redis 版本与部署模式矩阵：在 JDK 17、Lettuce `6.1.10.RELEASE`、Docker Desktop 29.2.1 下，对 digest 固定的 Redis `5.0.14`、`6.2.14`、`7.4.2`、`8.0.3` 分别执行 core 四模式 TCK 70 项及真实 INFO/认证/Lua 3 项、test-support 四模式/Toxiproxy 15 项。每版本均为 73+15 项通过且0 failure/error/skipped，四版本合计352项。Redis 5 实测 `requirepass` 和 ACL 命令不可用；Redis 6–8 实测 ACL 用户允许 key/Lua、越权 key 返回 `NOPERM`。报告保存在 `target/redis-compatibility/`，复现入口为 `scripts/verify-redis-compatibility.sh`；脚本会清理旧 Surefire XML，并对报告缺失、测试失败和非零 skip fail closed。

真实矩阵暴露了测试基础设施对旧版 Cluster 新参数及 Sentinel Docker hostname 的假设：Redis 5/6 Cluster 改用容器 IP；Sentinel 全版本使用稳定容器 IP，避免被杀 master 的 DNS 名称消失后反复进入 tilt。修复后真实 kill master、quorum、promotion 和客户端重发现均通过，没有放宽超时或跳过模式。Nightly 新增四版本并行门禁；该矩阵与既有 JDK 8/17/21/25、Boot 2.7.18/3.5.16 全模块验收互补，不冒充完整笛卡尔积。本机 JDK 17 和 JDK 21 的 `-Pquality verify` 均完成28个模块 BUILD SUCCESS，包含 Boot 2.7.18/Boot 3.5.16 与全部示例。本机未安装 JDK 8/25，不把这两个运行时标为本地通过，CI 结果仍以实际运行为准。

2026-12-10 完成 ER-501 真实故障注入矩阵：`scripts/verify-failure-matrix.sh all` 串联 core 9 项、cache/idempotency/bloom/lock/ratelimit 14 项和 Boot2/Boot3 配置重建2项，共25项真实测试，10份指定报告均0 failure/error/skipped。core 覆盖在途断连与慢节点、超时但 INCR 已执行且最终仅加一、unknown/failure 指标、等待者上限拒绝后的恢复、clean/dirty drain、Lettuce 线程退出、同一 client 的 Sentinel failover，以及非空 slot 的 ASK→MOVED→稳定 owner；Boot 两侧均验证配置重建、readiness 失败保留旧代和资源回收。报告与日志保存在 `target/failure-matrix/`，Nightly 新增独立 `failure-matrix` 门禁。

真实验收发现并修复两个生产缺陷：等待者数超过上限而被拒绝时，`BackpressureGuard` 原先在计数清理的 finally 之前抛出异常，导致 waiting/queued 指标永久偏高；现所有计数增加后的路径统一归还，并有阻塞/拒绝/释放单测和真实背压 IT。Cluster 的 `CLUSTER NODES` 使用 IP 而 ASK/MOVED 公告 hostname 时，Lettuce 默认 membership 校验会把同一节点误判为 unknown partition；现禁用该校验、保留有界 redirects 和 adaptive refresh，并由真实非空 slot 迁移回归。可信集群与网络出口边界见 `docs/design.md`。该矩阵不冒充跨 AZ 物理分区、宿主机掉电或内核级丢包证明。本任务最终变更已在 JDK 17 和 JDK 21 上分别串行完成 `-Pquality verify`，28个模块均 BUILD SUCCESS；未把并行 Maven 共享 target 目录的构建竞争计为产品失败，也未把未运行的 JDK 8/25 标为本地通过。

2026-12-13 完成 ER-502 多进程与 24h soak：JDK 17 下通过 `scripts/verify-soak.sh PT24H` 驱动四个独立 SoakWorker JVM、真实 Redis 与 Toxiproxy，实际运行 `actualMillis=86401951`，完成287次故障重连，summary 与四个 worker 均为 PASS。锁、幂等、缓存、core 分别完成16,757,832、23,969,265、326,505,620、68,658次成功操作；故障窗口异常计数分别为906、422、0、182，不作为测试失败。11,376份资源采样中四类操作数均单调增长，堆内存存在正常 GC 回落且未超过已提交的266,338,304字节，运行期线程数稳定，结束后四个 worker 的 Lettuce 线程均为0，Redis connectedClients 首尾均为1。JUnit 1项、0 failure/error/skipped，Maven BUILD SUCCESS；汇总、JUnit XML、Maven 日志、worker 日志、资源采样与线程转储保存在 `target/soak-24h/`。

真实验收发现并修复两处锁恢复缺陷：首次订阅唤醒通道失败时，waiter 已在 FIFO 和总数中登记但没有回滚，瞬时故障最终会耗尽 `maxWaiters`；看门狗异步标记 LOST 后，注销逻辑误读看门狗线程的 ThreadLocal，导致获取线程残留旧会话并持续拒绝重进。现订阅失败在同一临界区回滚队列、计数和 waiter，LOST 会话通过获取线程原有的 `ownerSessions` 按 `(lockName, session)` 跨线程注销；旧 handle 仍按 ER-LOCK-001 失效，后续独立获取创建新会话。锁模块93项测试通过，修复后8分钟故障回归通过（锁88,432次成功操作、0 faultErrors），随后完整24小时运行通过。两次失败现场分别保存在 `target/soak-24h-failed-20261212-170318/` 和 `target/soak-24h-failed-20261212-172730/`，8分钟回归证据在 `target/soak-regression-fixed/`。

2026-12-11 推进 ER-510 安全与供应链：发布工作流改为固定 digest 的 `scripts/verify-trivy.sh`，同时扫描工作区与聚合 SBOM；SBOM schema、独立签名覆盖、发布脚本 fail-closed 自测与解析器 fuzz 均通过。可兼容组件已升级（Jackson 2.21.7、Micrometer 1.15.12、AssertJ 3.27.7、Netty 4.1.137.Final、Logback 1.2.13、SnakeYAML 2.2、fast-json-patch 3.1.1），但 Boot 2.7.18/Security 5.7.14/Framework 5.3.39 及 Boot 3.5.16 的 Framework 6.2.19 仍剩 15 项 HIGH/CRITICAL；其中 Boot 2.7 对应 OSS 无上兼容修复，不能用 ignore 伪造成清零。逐项结果和发布阻断状态见 [已知高危依赖与发布阻断](security/known-vulnerabilities.md)。任务尚需正式风险接受记录或基线决策后才能勾选。

2026-12-22 复核 ER-510 公开修复版本与真实复扫：未修改任何依赖。Trivy 报告为 CVE-2025-22228 列出 Security 5.7.16 / 5.8.18，但 Maven Central 与 Spring 公开发布记录没有这些版本，5.7.16 BOM 请求返回 404；公开 5.7 线最新为 5.7.14、5.8 线最新为 5.8.16，不能按原报告执行不存在的兼容补丁，也不能把 5.8.16 当成修复。该 CVE 影响 `BCryptPasswordEncoder` 未强制 72 字节上限；全仓库 Java 源码没有该类或 `PasswordEncoder` 引用，Boot 2 依赖树确认 `spring-security-crypto:5.7.14` 由 `spring-security-core:5.7.14:test` 引入，optional `spring-security-config` / `spring-security-web` 为 compile 路径。这只是所有者风险评估输入，不构成漏洞消除或发布豁免。

本次实际发现并修复另一个 Trivy 包装脚本缺陷：此前 FS 检出 HIGH/CRITICAL 后，`set -e` 使 SBOM 扫描未执行。现在 FS/SBOM 分别保存退出状态、始终执行两项扫描并检查各自 SARIF，最后汇总失败；`bash scripts/verify-release-scripts.sh` 通过，包含“第一次扫描失败仍执行第二次”的负例契约。JDK 17 重建 SBOM 的 SHA-256 为 `f3c77e8db417a5b5f96911c1ee59a3b8864270e7cfe9504bd5205bdb9e08eeae`；使用 `public.ecr.aws/aquasecurity/trivy-db:2` 完整复扫，日志 `target/er510-review-20261222-complete.log` 明确以 `filesystem exit=0, SBOM exit=1` 失败。`fs.sarif` 0 条、SHA-256 `edeccea8faa6d6dcf45686f8e9ca61d14b0bf8edb337d215903f71dd62a41d45`；`sbom.sarif` 仍为 15 条、SHA-256 `647dfe108634c9b5ee907cf685232cdf374db958c8bf2fd865dc90f40e2c0188`。独立输出目录再次复扫得到完全相同的两份报告哈希。

更早冷启动 FS 曾报 5 条 HIGH，均为上述 SBOM 15 条的子集，报告保留在 `target/er510-review-20261222/fs.sarif`；该差异不减少阻断项，也不作为风险接受。本轮没有消除 15 条漏洞，没有执行真实 PGP/TSA 签名、Central staging、Linux 完整门禁或正式发布，ER-510 继续保持未完成。

2026-12-14 完成 ER-511 公共 API、配置与格式基线：发布模块统一接入 Revapi `check`，旧制品使用显式完整 GAV，`failCriticality=error`，旧制品及其依赖无法解析时均失败；PR、Nightly、unsigned/signed release 在 staging 前调用统一入口。当前没有已发布稳定版本，`config/compatibility/api-baseline.properties` 明确为 `previousVersion=NONE`，本地输出 `BOOTSTRAP: Revapi NOT RUN; no previous stable release exists (current=1.0.0-SNAPSHOT).`，不能据此宣称已经通过真实跨版本二进制兼容比较。发布脚本自测覆盖 bootstrap、非法/缺失基线、真实参数、Maven 失败、group 不匹配、自比较、工作流接线及 Revapi POM 契约，结果为 PASS；另以不存在的旧制品坐标实际执行 Revapi，确认解析失败会阻断构建，日志在 `target/api-compatibility/`。首个稳定版本发布后必须登记真实坐标，后续缺失基线不得回退到 NONE。

静态 v1 fixtures 已冻结 Jackson/Fastjson2/Kryo 与 CacheNull 的写入字节和读取结果，复用 KeyCodec 既有固定向量，并新增 Bloom 逻辑 key/SHA-256/bit offsets、Cache key/hash 字段/Lua ARGV/回复/channel/message、Boot2/Boot3 配置元数据和七类错误码基线。两个 Boot 基线各包含8组、64项配置和5个 hints，递归保留名称、类型、默认值、来源与完整 deprecation；错误码基线固定73个常量的声明顺序、完全限定枚举名、常量名、稳定 code 和全局唯一性。fixtures 无自动更新机制，格式变化必须显式评审。JDK 17 下完整 `./mvnw -Pquality verify` 的28个模块 BUILD SUCCESS，包含 golden、装配、依赖分析、格式、许可证与示例测试。此次未执行 v2 格式、真实跨 release 读写、混合版本或滚动升级，这些仍属于 ER-512，不把静态 golden 或自比较等同于线上升级证明。

2026-12-14 完成 ER-513 用户文档和示例：补齐 Standalone、MasterReplica、Sentinel、Cluster 部署指南，实际 TLS/ACL 安全边界、故障排查、FAQ 和五组件指南，并修正文档中会导致 default/命名 Primary alias 冲突的示例。新增 `examples/components` Boot 3 模块，同一真实 Redis 集成测试执行锁、令牌桶、幂等声明/回放、Bloom 和多级缓存；2项无 Redis 装配测试与1项 Failsafe 集成测试均0 failure/error/skipped。Cluster 示例仍只验证 wiring，真实 CRUD 由 core `ClusterCoreClientContractIT` 覆盖，不宣称示例已完成 Cluster CRUD、跨 slot 或 TLS 环境验收。文档明确最终一致、Pub/Sub 丢失、非 RedLock、非 MQ、非分布式事务等限制，所有相对链接检查通过。

真实示例暴露了内部 Lua 协议误用业务 serializer 的生产缺陷：锁、限流、幂等和 Bloom 原先用 typed `execute` 解码 Lua bulk string，Jackson envelope 校验会拒绝回复；Bloom 的数值 ARGV 也会被包装成 JSON envelope。现统一使用 `executeRaw`，原始 ARGV 仅接受 `byte[]`、字符串和标量并按 UTF-8 编码，回复保持原始字节；typed `execute` 的业务序列化契约不变，非法 raw 参数在命令分发前失败。core 新增同步/异步 raw 协议和 typed 隔离回归，四个组件真实 Redis 调用通过。JDK 17 下完整 `./mvnw --batch-mode --no-transfer-progress -Pquality clean verify` 与 `-Pquality,docker-verify clean verify` 均为29个模块 BUILD SUCCESS，分别耗时05:56和14:10，日志归档在 `target/er513/`。

2026-12-15 推进 ER-514 迁移与生产运行手册：新增 Spring Data Redis/Jedis API、序列化、TTL、异常和连接生命周期迁移指南，以及容量工作表、上线门禁、Alertmanager/SIGTERM 演练、ACL 轮换、UNKNOWN 对账与四类回滚的企业生产手册。新增 `examples/migration`，使用独立 `StringRedisTemplate` 与 `EasyRedisClient` 读取旧 raw value/PTTL、执行应用转换并写不同物理 key，验证默认 Jackson envelope、目标 TTL 和旧源不变；2项无 Redis 装配测试及1项真实 Standalone Failsafe IT 均0 failure/error/skipped。该非发布示例为匹配 Boot 3.5 的 Spring Data Redis 使用 Lettuce 6.6.0.RELEASE，不改变发布模块的6.1.x基线，也不扩展 ER-500 认证矩阵。

密码轮换保持 fail-closed：`HotUpdatePolicy` 保留嵌套禁止字段的真实路径，`credentials.password` 在任何 refresher/候选 client 前被拒绝；core 新增回归验证 refresher 未调用且旧 registry 不变。新增 `EasyRedisRollingPasswordRotationIT`，在真实 Standalone Redis 上演练 ACL 新旧密码重叠、旧新 context 并存、先关闭旧 context、撤旧密码后新 client 持续可用及旧凭据 `WRONGPASS`，1项0 failure/error/skipped。JDK 17 下完整 `-Pquality clean verify` 与 `-Pquality,docker-verify clean verify` 均为30个模块 BUILD SUCCESS，分别耗时05:14和12:10；首轮格式失败及最终日志归档在 `target/er514/`。本地示例和 ACL 演练不等于真实预生产迁移、Alertmanager、Pod/SIGTERM、容量、滚动升级或备份恢复签收，ER-514 因此保持未勾选。

2026-12-16 完成 ER-522 维护政策与依赖演进门禁：公开最新 1.y.x 全量修复、前一 minor 自新 minor GA 起90个自然日的严重缺陷/安全修复窗口、EOL、Boot 2 legacy、依赖准入和严重/高危响应目标；当前无 GA，目标尚未投入运行，不虚构支持日期。新增 `scripts/verify-dependency-diff.sh` 和 PR `dependency-review`，使用 head Wrapper/JDK17/dependency-plugin3.8.1 比较完整 verbose reactor 树；差异只接受精确 SHA-256 五列登记，登记不证明兼容。自测覆盖直接/传递/scope/路径/冲突、错误登记、CRLF、冷解析、JDK/Maven/空树/diff 失败和目录安全，发布脚本自测及 YAML 解析通过。真实 base/head 比较最终为 `PASS_NO_DEPENDENCY_CHANGE`，两树 SHA-256 均为 `f17e28279f87946adb333b9d166908487a319af274938170e0c4ed5e5e186809`；首轮冷解析伪差异保留并转化为预热回归，未删除 scope 信息。JDK17完整 `-Pquality clean verify` 为30个模块 BUILD SUCCESS，耗时10:21，日志与证据在 `target/er522/`。未实际运行 GitHub PR job；外部 required check、私密漏洞渠道及接收验证仍是首个 GA 前阻断项。Boot 4 继续不支持，由 ER-523 独立评估。

2026-12-16 完成 ER-523 Boot 4 独立评估：在隔离副本和唯一版本制品上评估 Boot 4.2.0 / Framework 7.1.0 / Java17，主工作树未修改生产代码或支持声明。临时生产源码适配的11个相关模块编译成功，独立 consumer 自动发现上下文与真实 Standalone 通过，Standalone/MasterReplica/Sentinel 契约分别16/16、17/17、17/17；Cluster 因 Lettuce 7 在 slot 初始连接 pending 时执行 `REJECT_COMMANDS` 而出现1 failure、6 errors，未修改 Boot3/Lettuce6 基线20/20通过。原生 Lettuce7 Cluster 读写与显式 `ReadFrom.MASTER` 通过；诊断性 `ACCEPT_COMMANDS` 使候选 Cluster20/20通过，但该改动已恢复且不作为修复。Boot3/4 consumer 均暴露 `easyRedisRegistryConfig` instance supplier 的既有 AOT 缺陷，native-image 未运行。结论为直接升级 NO-GO，新增 ER-524 当前线装配/AOT、ER-525 Lettuce6/7核心兼容、ER-526独立Boot4装配任务。JDK17完整 `-Pquality clean verify` 为30个模块 BUILD SUCCESS，耗时06:01；首次置于 `target` 的日志被 `clean` 删除后已从隔离目录重跑并归档至 `target/er523/`，不将缺失日志当作证据。

2026-12-16 完成 ER-524 公开装配与 Boot 3 AOT 基线：Boot 2 `spring.factories` 和 Boot 3 `AutoConfiguration.imports` 补齐 Observation/Refresh，消除真实应用默认没有刷新能力、可选 Observation 不生效的发现缺陷。Boot 3 改用静态配置 `@Bean` 和标准 `ImportBeanDefinitionRegistrar + BeanFactoryAware`，删除不受 AOT 支持的 instance supplier，同时保持单一配置快照、客户端命名、qualifier、primary、alias 与 lazy 契约。公开入口红测在修复前分别为 Boot 2 六项中五项失败、Boot 3 七项中两项失败，修复后全部通过；两个装配模块完整回归分别为119项通过、121项通过且一个既有浏览器测试跳过。独立 Boot 3 consumer 在原实现上准确复现 `instance supplier is not supported`，修复后完成 AOT 生成、生成源码编译及单一 application classloader 独立 JVM 中的真实上下文刷新，普通启动同时通过，客户端未提前连接 Redis。直接 consumer 与 Maven Invoker 均实际执行 AOT 测试，每次成功运行保留生成源码、资源、类文件和 runtime 日志。JDK17完整 `-Pquality clean verify` 为30个模块 BUILD SUCCESS，耗时08:05，完成于2026-12-16T17:06:01+08:00；`-Pquality,docker-verify clean verify` 同为30个模块 BUILD SUCCESS，耗时15:05，完成于2026-12-16T17:21:52+08:00。独立只读复审确认注册单例、无跳测旁路和证据真实性，无新增发现。日志、Surefire XML、生成制品与哈希归档在 `target/er524/`。该结果不等于 native-image 或 Boot 4 已认证，ER-525/526 保持独立。

2026-12-22 推进 ER-510 第三方许可证验收：新增聚合 SBOM 许可证门禁，覆盖根组件和全部依赖，按 SPDX `AND`/`OR`/`WITH` 及括号完整求值，不以 substring 或未知名称放行；报告绑定 SBOM 与显式允许列表 SHA-256。PR、Nightly、Release 均在 Trivy 前执行同一入口并上传报告；同时将发布链路直接执行的 Shell 脚本统一为 Git `100755`，并由发布脚本契约测试检查，避免 Linux CI 因 `100644` 权限在执行门禁前失败。fail-closed fixtures 覆盖缺失许可证、未批准 copyleft、部分合规 AND、非法表达式、NOASSERTION、未规范化名称、错误例外、空输入和无效政策；当前真实 SBOM 的根组件及112个依赖共113项全部通过。政策与证据见 [第三方依赖许可证政策](security/license-policy.md)。这是项目许可证政策自动验收，不替代法律审查；15条 HIGH/CRITICAL、真实签名、Central staging 和正式发布认证仍未完成，ER-510 不销账。

2026-12-22 推进 ER-512 升级、回滚与混合版本验收：新增 `scripts/verify-upgrade-compatibility.sh` 和非发布 consumer，将 `f9651c9`、`5bb22e6` 分别归档并构建为唯一 revision，以隔离 classpath 的独立 JVM 连接同一真实 Standalone Redis；归档提交、依赖树、制品 SHA-256、CodeSource、阶段属性和 Redis 诊断统一归档。8份 v1 fixtures 逐字节一致，旧写新读、新写和 Boot 3 配置 expand-contract 通过；混合阶段旧→新缓存失效和双向 Bloom 通过，但新→旧方向失败，旧 JVM 在收到版本4消息后仍保留本地版本3，超时并未被 TTL、loader 或订阅未就绪掩盖。完整门禁以1项 failure、退出码1结束，最终回滚和 PASS 汇总路径未执行，证据保存在 `target/upgrade-compatibility/20261222T073820Z-109/`。

真实矩阵定位出当前源码中的缓存缺陷：Caffeine `RemovalCause.REPLACED` 在本地值替换时误删 `keysByEncoded`，使后续更高版本 PubSub 消息被忽略。`MultiLevelCacheImpl` 现仅在非替换原因时删除映射；新增确定性回归在修复前稳定得到 `expected: "remote-new" but was: "replacement"`，修复后3项通过，真实 `StandaloneMultiLevelCacheIT` 10项通过且均0 failure/error/skipped。独立只读复审确认 Windows Python 回退、长路径哈希和混合进程清理已修复，无剩余实现发现；同时确认不可变旧制品仍保留缺陷，不能将当前修复冒充历史制品已通过。JDK 17 完整 `-Pquality -Dinvoker.skip=true verify` 为30模块 BUILD SUCCESS，耗时01:46，完成于2026-12-22T15:46:04+08:00，日志在 `target/er512-quality.log`。该次运行尚未形成包含修复的全绿混部/回滚 revision 对；后续修复后双 revision 结果如下。

2026-12-22 形成首个全绿的修复后双 revision 对：old=`740d3052671823919aa7e3ebd8913fe9cfa6d04c`，new=`9180b2a8f13a3e2c679f07e2257507786c27cac5`，两者均从不可变 Git archive 独立构建，consumer 也取自 new archive。最终证据 `target/upgrade-compatibility/20261222T104059Z-95/result.properties` 为 `REAL_REDIS_TWO_REVISION_MATRIX_PASS`：JDK17、真实 Standalone Redis，五个 old-seed/new-upgrade/mixed-old/mixed-new/fresh-old-rollback JVM 阶段全部 PASS；8份 v1 fixtures 字节一致，旧写新读、新写旧读、双向缓存失效、双向 Bloom、Boot 3 expand-contract 和全新旧 JVM 回滚均为 true，唯一 Surefire XML 为1项、0 failure/error/skipped。两轮前置运行 `20261222T102906Z-1761`、`20261222T103705Z-923` 分别因证据哈希截取偏移和 summary 缺少 `status=PASS` 被门禁拒绝，未计为通过；修复收窄为正确解析64位哈希、补齐状态字段和使用归档 consumer，没有放宽业务断言。

同一 new revision 的 `bash scripts/verify-release-scripts.sh` 负例契约通过，覆盖缺失 ER512 ref 和 `HEAD^/HEAD` 拒绝。JDK17 下 `./mvnw -Pquality -Dinvoker.skip=true verify` 的30个模块 BUILD SUCCESS，耗时02:00，996项单元测试0失败、2项环境 skip 未计通过，日志为 `target/er512-quality-9180b2a.log`；该命令明确跳过 Invoker 且未启用 `docker-verify`，不冒充发布级完整矩阵。上述结果仍不是正式 release、真实 v2、Boot2/动态配置、Sentinel/Cluster、Linux 或预生产滚动升级证明，ER-512 继续保持未完成。

2026-12-23 推进 ER-510 漏洞逐条处置：完成15条 HIGH/CRITICAL 的官方公告、实际调用链和跨 major 边界复核，结果见 [已知漏洞与处置](security/known-vulnerabilities.md)。对 CVE-2026-22732 的 Boot 2 monitor 专用安全链实施 Spring 官方 eager headers 缓解，保留 CSP、BASIC 和角色授权；由于公开安全链直接引用 `Filter` 子类，`javax.servlet-api` 改为 optional compile 依赖。定向 clean test 共8项，0 failure/error/skipped，BUILD SUCCESS，完成于2026-12-23T15:31:39+08:00。未执行真实 Servlet 容器、自定义响应头覆盖/删除、完整质量矩阵或 Trivy 复扫，未关闭任何扫描 finding，也没有风险接受人。

2026-12-23 扩展 ER-512 多拓扑与 Boot 2 验收：Boot 3 consumer 覆盖 Standalone、Sentinel、Cluster 五阶段，Boot 2 独立 consumer 覆盖真实 Standalone 三阶段及动态 expand-contract；跨 JVM 传递完整 topology，证据由 `scripts/verify-upgrade-evidence.py` 独立复核。首轮 Cluster 因 Bloom 键跨 slot 被 `ER-CMD-003` 拒绝，改用 `{er512}` hash tag；第二轮 Cluster 订阅 ready 断言错误使用单节点 PUBLISH receiver 计数，改为本地信号加双方 ready marker，并保留双向缓存失效断言。第三轮本地工作树冒烟三拓扑全部通过，1项 IT、0 failure/error/skipped，独立校验 PASS，证据原写入 `target/upgrade-compatibility/local-topology-smoke-20261223T071608Z/evidence-rerun2/`，但该目录随后被全量 `clean` 清理，不能作为仍可复查的验收证据；会话日志只保留调试结果，正式结论必须由后续不可变双 commit 重跑产生；该运行使用占位 revision，仅证明机制，不是不可变 commit 验收。

Boot 2 独立矩阵使用 old=`9180b2a8f13a3e2c679f07e2257507786c27cac5`、new=`81d68f6234739b6fc4cd809d056e5b5cfa901464` 完成三阶段，1项 IT、0 failure/error/skipped，Boot 2 class major=52，证据在 `src/it/upgrade-compatibility-boot2-consumer/target/boot2-evidence/`。统一脚本、发布 workflow 接线、最终格式/质量检查及新 commit 的端到端验收仍需实际执行；正式 release、真实 v2、Linux 和预生产仍未覆盖，ER-512 不销账。

2026-12-23 准备 ER-520 / ER-521 发布材料：新增 [RC 硬门禁评审](release-readiness.md) 和 [v1.0.0 Release Notes 草案](release-notes-v2.0.md)，总体状态为 NO-GO。发布 workflow 新增两个不可变 upgrade commit 输入、tag/new commit 绑定、Boot 2/3 升级 job 和签名前置依赖；本地尚未执行该 GitHub workflow，也没有执行签名、Central staging 或公开发布。15条漏洞、真实 owner/namespace、外部 required checks、私密漏洞渠道和预生产签收仍是发布阻断项。

2026-12-23 当前工作树完整复验：JDK 17 执行 `-Pquality,release-artifacts,docker-verify clean verify`，33个模块 BUILD SUCCESS，耗时20:39，完成于16:12:16+08:00；245份 Surefire/Failsafe XML 共1420 tests、0 failure/error、6 skipped。跳过项为两个无 Chrome 浏览器用例、一个 Docker 可用时不执行的不可用负例，以及未启用专项 profile 的 PerformanceBenchmark/SerializerBenchmark/Soak，不能据此宣称浏览器、性能或 soak 验收完成。日志与汇总保存在 `target/er510-review-20261223-final/`。

同一工作树的 SBOM 官方 CycloneDX 1.6 schema、发布不变量和169/169许可证通过。三路 Trivy 0.58.1 扫描均实际执行：FS 5条 HIGH、SBOM 15条 HIGH/CRITICAL、secret 0条；FS 5条均为既有15条子集，最终按预期以 `filesystem exit=1, SBOM exit=1, secret exit=0` 阻断。`secret.sarif` 非空且无 finding，只表示该扫描版本和当前工作树未检出密钥，不替代外部密钥管理审查。15条漏洞和真实签名/staging仍未完成；可复现与升级验收结果见下文。

2026-12-23 ER-512 不可变双 commit 验收最终通过：old=`9180b2a8f13a3e2c679f07e2257507786c27cac5`，new=`5b34bdc5ddbecba4d4996929a609165461fa40ca`，证据 `target/upgrade-compatibility/20261223T104127Z-5854/`。两个revision分别archive、独立构建；Boot 2 Standalone 三阶段和 Boot 3 Standalone/Sentinel/Cluster 五阶段全部PASS，双向缓存/Bloom、expand-contract及fresh-old-rollback均有硬断言。Standalone/Sentinel要求两个缓存订阅者，Cluster使用双方同步订阅后的peer-ready屏障并由真实双向缓存失效验收，未把Cluster单节点PUBLISH接收数误作全局就绪。此前 `20261223T082340Z-298` 因旧构建误用JDK8失败，`20261223T101444Z-2041` 因Cluster测试就绪条件错误失败，均不记为通过；正式release、真实v2、Linux/预生产仍未执行。

2026-12-23 对 commit `5b34bdc5ddbecba4d4996929a609165461fa40ca` 的仓库外 archive 完成两次隔离 `-Pquality,release-artifacts clean package`；JDK 17、33模块均成功，129个发布制品逐字节一致，`reproducibility.diff` 为空，证据 `target/reproducible-5b34bdc-20261223T105303Z/report/`。`source.txt` 明确 source archive 无Git元数据，并以 `workflow_sha=5b34bdc…` 固定来源，避免把调用方工作树误记为候选。该结果不替代Linux、跨平台或真实签名验证。

最终候选复扫于19:50完成：SBOM schema/发布不变量和169/169许可证通过；Trivy仍按预期为FS 5、SBOM 15、secret 0，三路退出 `1/1/0`。SBOM SARIF SHA-256仍为 `647dfe108634c9b5ee907cf685232cdf374db958c8bf2fd865dc90f40e2c0188`，secret SARIF仍为 `edeccea8faa6d6dcf45686f8e9ca61d14b0bf8edb337d215903f71dd62a41d45`，证明与此前结果逐字节一致；FS报告为 `25c9793c71077eec0bd0f644d408ee5c33fb4d5872de098365db5e2fc1789e9a`。当时RC继续NO-GO。

随后在同一 SBOM 上完成14 CVE / 15组件命中的官方条件与源码调用链审计，并以 `docs/security/easy-redis.openvex.json` 登记精确 PURL 的 `not_affected`。Trivy raw FS/SBOM报告继续保留5/15条，VEX过滤后均为0，secret为0；`verify-vex.py` 对未处置、过期、不匹配声明和过滤后残留失败关闭，PR/Nightly/Release的直接FS门禁同步接线。该结果只关闭“未处置漏洞”阻断，不表示依赖修复或消费者应用安全；Boot2/3 EOL/Enterprise策略、真实签名/staging、外部治理和预生产仍是RC边界。

2026-12-25～26 对不可变候选 `b787c9ff8293abee8f69773b8849e23e91774c98` 补充长时验收：JDK 17 / Docker 29.2.1 完整 `-Pquality,release-artifacts,docker-verify clean verify` 为33模块 BUILD SUCCESS，耗时20:35；242份 XML 共1417 tests、0 failure/error、6个已说明跳过。24小时 soak 真实完成并 PASS：actual=86,403,024ms，四个独立 JVM 共358,289,059次成功操作、287次经验证的断连重连、11,380次采样；故障注入的1,410次 `faultErrors` 不属于测试失败，JUnit 1 test、0 failure/error/skip，最终 Lettuce 线程合计为0，连接数1→1，证据 `target/soak-24h/`。2026-12-26 在 `b334209…` 补跑 `scripts/verify-redis-compatibility.sh topologies`，Redis 5.0.14 / 6.2.14 / 7.4.2 / 8.0.3 各93 tests（core 74、test-support 15、Boot 4 starter 4），合计372 tests、0 failure/error/skipped，固定 digest 全部 PASS，报告在 `target/redis-compatibility/`。同日在 `a4c677c…` 执行 `scripts/verify-failure-matrix.sh all`，core/components/Boot 分别3/5/3份真实报告，共26 tests（9/14/3）、0 failure/error/skipped，全部 PASS，报告在 `target/failure-matrix/`。同日在 `9eb4a62…` 以真实 Chrome 补跑 Boot3/4 `EasyRedisMonitorBrowserSmokeTests`，各1 test、0 failure/error/skipped，BUILD SUCCESS；SPA渲染、401/403鉴权、写方法拒绝及零浏览器异常均由脚本硬断言。

正式性能矩阵三次均未通过 `sync-1/64` 的5%开销门禁：第一次吞吐0.259% / p50 5.598%，第二次吞吐48.872% / p50 44.599%，第三次吞吐5.387% / p50 2.293%；任一指标达到5%即失败。六个 JMH 结果条目已产生，但整体性能门禁为 FAIL。三次原始报告均保留，须在干净 CI runner 重跑，不调整阈值、不以 soak 结果替代，也不以反复重跑挑选通过样本。真实签名、Central staging、外部治理和预生产仍未完成，RC 继续 NO-GO。
