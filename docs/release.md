# 发布说明

当前开发坐标为 `io.github.easyredis:1.0.0-SNAPSHOT`，真实 GitHub Owner、Maven Central namespace、SCM 和版本只在发布临时副本中替换。当前没有执行签名、上传或公开发布。

本地普通发布制品与供应链检查：

```bash
./mvnw -Pquality,release-artifacts clean verify
./scripts/verify-sbom.sh target/easy-redis-sbom.json
./scripts/verify-reproducible.sh
```

签名发布由独立 `release-signed` profile 和 `.github/workflows/release.yml` 处理；缺少真实 Owner、GPG 或 Central 凭据必须失败。Central 仅 validated staging，`autoPublish=false`。

完整门禁、空 API Javadoc 边界和凭据要求见 [build.md](build.md)。发布前还必须完成目标版本的 Docker 四模式、跨 Boot/JDK、Revapi、Trivy、可复现和外部消费端验证；skip 或不可用的检查不得写成通过。
