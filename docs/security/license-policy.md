# 第三方依赖许可证政策

## 1. 适用范围与边界

发布许可证门禁读取 `-Pquality,release-artifacts` 生成的聚合 CycloneDX 1.6 SBOM，覆盖 `metadata.component` 根组件和全部 `components`。每个组件至少有一个完整许可证选项符合显式政策才通过；报告保留全部原始选项、选中项、坐标、版本以及 SBOM/政策文件 SHA-256。

该门禁是项目再分发政策的自动检查，不是法律意见，也不替代 NOTICE、版权归属、许可证原文归集、商业使用审查或项目所有者签收。通过许可证门禁不会清除漏洞、签名或 staging 阻断。

## 2. 允许列表

`config/license-allowlist.json` 当前允许：

| 分类 | SPDX 标识 | 处置 |
| --- | --- | --- |
| 宽松许可证 | `Apache-2.0`、`MIT`、`MIT-0`、`BSD-2-Clause`、`BSD-3-Clause`、`CC0-1.0` | 允许；保留版权、许可及各自要求的声明 |
| 弱 copyleft | `EPL-1.0`、`EPL-2.0` | 允许作为当前 Java 库依赖；修改或再分发对应源码时履行 EPL 义务 |
| 带例外的 GPL | `GPL-2.0-with-classpath-exception` | 仅该完整组合允许；不能据此接受其他 GPL 组件 |
| 显式例外组合 | `GPL-2.0-only WITH Classpath-exception-2.0`、`GPL-2.0-or-later WITH Classpath-exception-2.0` | 只有政策中的例外与许可证精确组合可接受 |

GPL/LGPL 本身、AGPL、SSPL、BUSL、未知商业许可证和 `NOASSERTION` 均不在允许列表。新增许可证必须显式评审政策，不得通过字符串包含、忽略未知项或修改扫描范围绕过。

## 3. 表达式与多选项

- SPDX `AND` 要求两侧均允许，`OR` 只要求至少一个完整分支允许，括号决定优先级。
- `WITH` 仅接受政策登记的许可证/例外组合；例如不能把 Classpath 例外任意附加到 Apache-2.0。
- CycloneDX `licenses` 数组表示可选项；存在一个合规选项即可，但报告仍保留其他选项。logback 的 `EPL-1.0` 与未规范化为 SPDX ID 的 LGPL 名称是 alternatives，选择 EPL 不等于把 LGPL 名称静默视为已解析。
- 只有 `license.name` 而没有可求值 SPDX ID/expression 的单一选项失败；非法表达式、缺失 `licenses`、空组件列表、缺失/无效政策和缺失 SBOM 均失败。
- 失败时仍尽量生成 `status=FAIL` 的逐项报告；无法读取输入或政策时直接非零退出，不沿用旧 PASS 报告。

## 4. 执行与证据

```bash
./mvnw -Pquality,release-artifacts -DskipTests -Dinvoker.skip=true verify
./scripts/verify-sbom.sh target/easy-redis-sbom.json
./scripts/verify-licenses.sh
./scripts/verify-licenses.sh --self-test
```

默认报告为 `target/licenses/license-compliance.json`。PR、Nightly 和 Release 都在 Trivy 前执行同一入口，并上传报告。`scripts/verify-release-scripts.sh` 检查三套工作流接线，并执行表达式和 fail-closed fixtures。

2026-12-22 对既有 `target/er510/easy-redis-sbom.json` 实测：113/113 项通过（根组件 + 112 个依赖），原始报告为 `target/er510/licenses/license-compliance.json`。该结果针对报告内记录的 SBOM SHA-256，不自动扩展到后续依赖变更。

2026-12-23 ER-526 最终聚合 SBOM 实测：**168/168 项通过**，包含两个新 Boot 4 模块及其运行时闭包；原始报告归档为 `target/er526-final/licenses/license-compliance.json`，日志为 `target/er526-final/licenses.log`。官方 CycloneDX 1.6 schema 与发布不变量复验通过，日志为 `target/er526-final/sbom-verify.log`。首次 schema 下载连接重置且重试未在窗口内完成，随后原命令重试成功；失败日志被后续成功日志覆盖，不能据此声称首次通过。
