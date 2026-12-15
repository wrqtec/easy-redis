# 已知高危依赖与发布阻断

本清单记录 2026-12-10 使用 Trivy 0.58.1（镜像 digest `sha256:ab70a02200597efa04748f210f793936eb647cbcdb0ea69cc30b226d6f5a22c7`）对 `target/easy-redis-sbom.json` 的实际扫描结果。复现入口：

```bash
./mvnw -Pquality,release-artifacts clean verify
./scripts/verify-trivy.sh target/easy-redis-sbom.json target/trivy
```

**当前状态：15 项 HIGH/CRITICAL 尚未修复，也未获风险接受；ER-510 和发布门禁保持失败。** 本文不是风险接受书，不用 scanner ignore 隐藏这些结果。接受风险必须由发布负责人明确记录范围、理由、责任人和到期复审日期；在此之前不得把本清单解释为允许发布。

下列升级是 2026-12-10 扫描时的历史处置记录，不是当前维护线、支持期限或兼容承诺；新扫描和维护政策不会追溯性重置这些未决项。后续处置同时遵守[1.x 维护与安全响应政策](../maintenance.md)。

## 已完成的无上兼容升级

Jackson 2.21.7、Micrometer 1.15.12、AssertJ 3.27.7、Netty 4.1.137.Final、Boot 2 的 Framework 5.3.39、Security 5.7.14、Logback 1.2.13、SnakeYAML 2.2，以及构建工具 fast-json-patch 3.1.1 已应用并通过相关 Boot 2/Boot 3、示例与质量回归。升级后 SBOM 有 112 个 components，官方 CycloneDX 1.6 schema 校验通过。

## 剩余结果

| 受影响组件 | HIGH/CRITICAL 标识 | Trivy 给出的修复版本或状态 |
|---|---|---|
| `org.springframework.boot:spring-boot:2.7.18` | CVE-2025-22235 | 3.3.11 / 3.4.5 |
| 同上 | CVE-2026-40973 | 3.5.14 / 4.0.6 |
| `org.springframework.security:spring-security-crypto:5.7.14` | CVE-2025-22228 | 5.7.16 / 5.8.18 / 6.x |
| `org.springframework.security:spring-security-web:5.7.14` | CVE-2026-22732 | 6.5.9 / 7.0.4 |
| `org.springframework:spring-core:5.3.39` | CVE-2025-41249 | 6.2.11 |
| `org.springframework:spring-expression:5.3.39` | CVE-2026-41849 | 未提供 fixed version |
| 同上 | CVE-2026-41850 | 6.2.19 / 7.0.8 |
| `org.springframework:spring-web:5.3.39` | CVE-2016-1000027 | 6.0.0 |
| `org.springframework:spring-webmvc:5.3.39` | CVE-2024-38816 | 6.1.13 |
| 同上 | CVE-2024-38819 | 6.1.14 |
| 同上 | CVE-2026-41842 | 6.2.19 / 7.0.8 |
| 同上 | CVE-2026-41845 | 6.2.19 / 7.0.8 |
| 同上 | CVE-2026-47884 | 7.0.9 |
| `org.springframework:spring-webmvc:6.2.19` | CVE-2026-47884 | 7.0.9 |
| 同上 | CVE-2026-47890 | 7.0.9 |

Maven Central 元数据中 Framework 5.3 和 Security 5.7 的最新 OSS 版本分别是 5.3.39 和 5.7.14；不能靠继续升级这两条 OSS 分支消除上述结果。Spring 5.3/5.7 到 6.x/7.x、Boot 2.7 到 3.x/4.x、Boot 3.5/Framework 6.2 到 Boot 4/Framework 7 都不是无上兼容补丁，必须另行做兼容性设计与真实矩阵验收。

## 可选处置（尚未选择）

1. 升级或调整受支持的 Boot/Framework 基线，并重新执行 API、Boot 2/Boot 3、JDK、真实 Redis 与发布矩阵。
2. 对确实不可达或不适用的项目逐项做源码与调用链分析；只有证据充分时才能提出误报或范围排除，不能仅凭“库未直接使用”关闭。
3. 由发布负责人对剩余真实风险做书面接受，记录逐项理由、补偿控制、责任人和复审期限。没有该记录时，`verify-trivy.sh` 必须继续失败。
