# 工程构建与质量门禁

## 1. 环境

| 项目 | M0 基线 |
|---|---|
| Maven | Wrapper 3.9.12；不把本机 Maven 版本作为唯一可复现入口 |
| 主构建 | JDK 17 |
| Core / Boot 2.7 | `maven.compiler.release=8`，制品 class major 52 |
| Boot 3 | JDK 17 profile，`release=17`，制品 class major 61 |
| 额外 JDK | CI JDK 21、25 |
| Boot 2 | 2.7.18，依赖收敛遵循其 BOM |
| Boot 3 | 3.5.16，运行兼容线遵循其 BOM |
| Lettuce 编译基线 | 6.1.10.RELEASE，仅使用公共 API |

`JAVA_HOME` 必须显式指向实际 JDK；PATH 中存在其他 JDK 不代表构建使用了它。缺少 JDK、Docker、发布凭据或 CI 配置时，对应任务保持未完成，不能用 `skip` 冒充通过。

## 2. 默认质量 Profile

`quality` 默认激活，包含：

1. Maven Enforcer：Maven/JDK 版本、第三方依赖收敛。
2. Spring Java Format validate 与 Checkstyle。
3. Maven Dependency analyze：未使用/未声明依赖。
4. Mycila License check：源文件 Apache-2.0 头。
5. 架构测试：core、组件、Redis 实现、序列化、Boot 2/3 的依赖方向。
6. 制品测试：BOM 不管理第三方；发布模块有 Javadoc/JAR；Java 8/17 字节码。
7. Invoker 隔离消费：真实安装到临时本地仓库，再验证 BOM 正例、第三方缺版本负例和 Boot 2 外部消费端。

```bash
JAVA_HOME=/path/to/jdk-17 ./mvnw clean verify
JAVA_HOME=/path/to/jdk-17 ./mvnw -Pquality spring-javaformat:apply
JAVA_HOME=/path/to/jdk-17 ./mvnw -Pquality license:format
```

`src/it` 是 Invoker 消费端测试，不进入发布反应堆。隔离构建使用独立本地仓库，避免“同反应堆能看到，所以消费者也一定能看到”的假阳性。

## 3. Profile 边界

| Profile | 用途 | 默认 |
|---|---|---|
| `quality` | 格式、风格、许可、依赖分析 | 是 |
| `java17-modules` | Boot 3、Boot 3 示例 | JDK 17+ 自动 |
| `release-artifacts` | sources、javadoc、CycloneDX SBOM | 否 |
| `release-signed` | 真实 Owner/JDK 校验与 GPG 签名 | 否 |
| `docker-verify` | Docker/Testcontainers 集成测试 | 否 |

M0 仅有 `package-info.java` 的模块使用 `src/main/javadoc/empty-api.marker` 生成只含许可信息的空 Javadoc 制品；JDK Javadoc 对“零 public/protected 类”会直接报错。新增首个实现源文件时必须删除 marker，构建契约会拒绝用 marker 隐藏真实源码，随后恢复严格 Javadoc 生成。

`-DskipTests` 只用于调试编译或发布插件，不是完整验收。`-P!quality` 同样不能作为提交或发布门禁的替代。

## 4. API 兼容基线

项目尚无公开稳定版本，不能凭空比较“上一版本”。Revapi 在首个稳定 tag 之后使用前一稳定版本作为 `oldVersion`；比较时不允许缺省选择到未经确认的远程版本。具体命令与 CI 门禁在发布工作流落实。任何基线忽略项必须包含原因、到期版本与公开决策记录，不能用大范围 ignore 隐藏破坏。

## 5. 发布

发布前必须替换开发坐标并核实 `io.github.<owner>` namespace、GitHub URL/SCM、许可证版权、真实 tag 与签名。GPG 私钥、Passphrase、Central Token 缺失必须失败。M0 只建立 fail-closed 流程，不会执行真实发布，也不会生成或上传签名。

普通发布制品与 SBOM 的本地验证入口：

```bash
./mvnw -Pquality,release-artifacts clean verify
./scripts/verify-sbom.sh target/easy-redis-sbom.json
```

不修改当前工作树的双副本可复现验证：

```bash
./scripts/verify-reproducible.sh
```

真实发布由 `.github/workflows/release.yml` 从既有不可变 `v<version>` tag 启动；`scripts/prepare-release.sh` 只在该临时 checkout 中替换 groupId/version。`--artifacts` 和 `--signed` 环境检查分别验证坐标与签名/Central 凭据，缺少任何一项即失败。中央仓库仅 staging，`autoPublish=false`，不会由 M0 流程自动公开。

完整发布验收还需 sources/javadoc/SBOM、SBOM/Trivy 扫描、可复现构建、消费端安装验证和逐步 staging；全部由 CI 明确报告，不把本地无凭据环境标记为已发布。
