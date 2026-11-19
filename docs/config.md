# 配置说明

> 当前为 M0：配置绑定、自动装配和配置元数据尚未实现。本页仅提供规划入口，不能把设计示例当作可用配置。

- 规划前缀：`easy.redis`。
- 规划部署模式：`standalone`、`sentinel`、`cluster`、`master-replica`。
- 规划能力：optional default、命名实例、Primary 路由、不可变 core 配置、脱敏摘要和失败分析。
- 权威语义见 [design.md](design.md#5-配置模型与多实例设计)，实施顺序见 [tasks.md](tasks.md)。

M1 完成 ER-100～102 后，本页必须由真实 `@ConfigurationProperties`、配置元数据和 Boot 2/3 消费端测试生成或校验，不能手工维护一份与代码漂移的属性表。
