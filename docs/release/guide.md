---
title: 发布指南
description: 版本分支、候选与正式发布流程、签名 staging 与复现构建规则
---

# 发布指南

本文是 easy-redis 版本分支策略与发布流水线的操作规则。发布就绪状态与已签核的生产验收登记分别见 [发布就绪状态](readiness.md) 和 [生产验收清单](production-checklist.md)。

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

必须确认同一 `CANDIDATE_COMMIT` 的 Nightly、性能、升级回滚、安全、真实签名/staging、生产 GO-01～GO-16 完成并按 docs/release/production-checklist.md 第 1 节生效的治理模式（多人 A/B 双人复核，或单人维护者终责 + 显式风险接受清单）完成复核签收与 changeId 登记。任一源码变化都返回新 RC。没有变化时：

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

workflow 必须提供 `upgrade_old_commit` 和 `upgrade_new_commit` 两个完整 Git commit，new 必须等于不可变 release tag 的 commit；Boot 2 Standalone 三阶段和 Boot 3 Standalone/Sentinel/Cluster 五阶段全部通过后才进入签名 staging。当前状态见 [RC 硬门禁评审](readiness.md)，版本说明见 [Release Notes 草案](release-notes.md)；两者均不是发布授权。

完整门禁、空 API Javadoc 边界和凭据要求见 [工程构建与质量门禁](../development/build.md)。发布前还必须完成目标版本的 Docker 四模式、跨 Boot/JDK、Revapi、Trivy、可复现和外部消费端验证；skip 或不可用的检查不得写成通过。

维护窗口、EOL 与安全响应以 [维护与安全响应政策](../development/maintenance.md) 为准。每个 PR 必须通过完整 reactor 的 `dependency-review`，登记依赖差异不等于兼容证明。发布分支保护规则已将依赖与质量检查纳入强制状态检查；私密漏洞报告入口已在 GitHub 开通（见仓库根目录 `SECURITY.md`）。

---

## 从干净检出复现构建与检查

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

Windows 注意：javadoc 编码已在根 `pom.xml` 中固定为 UTF-8，中文环境无需额外追加 `-Dencoding=UTF-8`。
