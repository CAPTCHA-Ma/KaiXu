# 共同契约

[工作区来源动态增量 #120 / #121](120-workspace-source-feeds.md) 包含 Canvas 文件、限流、微信指纹与全群选择。冲突处以增量为准。

[#79 固定事件同步](examples/fixed-event-sync/README.md)列出重复规则、取消占位、版本冲突与旧客户端兼容约定，并附 13 组实测请求和响应。

#11 阶段 B 的[协作和 Android 在线读取契约](workspace-stage-b.md)附 [OpenAPI 增量](openapi-stage-b.yaml)、[合成时序样例](examples/stage-b/)与[八项自动化计划](../docs/04-testing/workspace-sync-stage-b-plan.md)。[ADR-011](../docs/adr/ADR-011-workspace-stage-b-collaboration.md) 已批准。UC14 八项操作已接入服务端，[#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) 的关联写权限已由 #46 实现。见[多账号与桌面回环](../docs/04-testing/workspace-collaboration-api.md)。

#11 阶段 A 的 20 个端点、七组验收和兼容扩展见[脱敏 HTTP 样例索引](examples/workspace-sync/README.md)。[服务端验收记录](../docs/04-testing/workspace-sync-server-stage-a.md)给出本机验证结果、启动命令和待验收项目。

`rules-fixtures/task-title.json` 保存当前新增任务示例的输入输出样本。Kotlin规则测试当前已独立覆盖同一边界，后续接入Python服务时，两侧应读取同一份JSON样本，避免规则漂移。

未来 `openapi.json` 从已实现FastAPI生成，再经评审提交；`examples/` 存放脱敏成功、失败、权限和冲突响应。首轮设计契约见 [OpenAPI 3.1](openapi-first-integration.yaml) 与[服务端接口联调设计](../docs/03-design/system-design/08-server-api-contract.md)。实际实现导出的 OpenAPI 与设计稿分别维护，并在联调时核对。


客户端接入时的职责与确认项见 [联调约定清单](client-api-collaboration.md)。传输模型放客户端 `data/dto/`，转换放 `data/mapper/`，请求执行放 `data/datasource/remote/`；此处保存双方共同依据，不保存客户端页面状态。
