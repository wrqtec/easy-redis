---
title: 监控与告警
description: Prometheus 规则、Grafana 看板、指标标签与观测运行手册入口
---

# 监控与告警

easy-redis 默认基于 Micrometer 暴露客户端指标，提供开箱即用的 Prometheus 告警规则、Grafana 看板和逐条告警运行手册。本地还内置一个默认关闭的只读监控 API 与单进程趋势 SPA（装配方式见 [配置参考：监控装配](../configuration/index.md#9-监控装配m4)）。

## 观测资产清单

| 资产 | 仓库路径 | 用途 |
| --- | --- | --- |
| 指标目录（Meter Catalog） | [metrics-catalog.md 指标目录](metrics-catalog.md) | 全部 Meter 名称、含义、标签白名单与变更规则 |
| Prometheus 告警规则 | [`docs/observability/prometheus-alerts.yml`](../observability/prometheus-alerts.yml) | 11 条客户端/连接/限流/背压告警规则 |
| 告警规则测试 | [`docs/observability/prometheus-alerts.tests.yml`](../observability/prometheus-alerts.tests.yml) | `promtool test rules` 单元测试 |
| Grafana 看板 | [`deploy/grafana/easy-redis-dashboard.json`](../../deploy/grafana/easy-redis-dashboard.json) | 客户端、线程池、连接、命令延迟与缓存面板 |
| 导入说明 | [`deploy/README.md`](../../deploy/README.md) | Grafana / Prometheus 导入方法与标签口径说明 |
| 观测运行手册（Runbook） | [`docs/observability/runbook.md`](../observability/runbook.md) | 每条告警的含义、排查步骤与处置建议 |

## 指标标签与基数约束

指标目录（Meter Catalog v5）的标签白名单固定为 `instance`、`command`、`outcome`、`resource`（直方图额外包含 `le`）。**不包含 per-key、用户 ID、IP 或 Redis 节点 IP 标签**，以避免业务高基数打爆监控系统；热 key 或单 key 诊断应使用客户端慢日志采样和受控诊断开关，而不是新增标签维度。

## 生产接入要点

1. 确认应用 Pod 暴露 `/actuator/prometheus`，且 Prometheus 抓取端在 Kubernetes `NetworkPolicy` 下可以访问应用 `8080` 以及 API Server（如启用 Kubernetes SD，须允许 API Server ClusterIP 与 DNAT 后地址端口的 egress）。
2. 导入 [prometheus-alerts.yml](../observability/prometheus-alerts.yml) 并执行 `promtool check rules`；确认 Grafana 看板中的 Runbook 链接指向实际可访问的绝对地址（仓库内规则默认写的是相对路径 `docs/observability/runbook.md#...`）。
3. 非关键实例（`critical=false`）故障只会把聚合健康降为 `DEGRADED` 而不摘除 Readiness；关键实例 `DOWN` 时 Readiness 返回 `503`。配置细节见 [配置参考](../configuration/index.md)。
