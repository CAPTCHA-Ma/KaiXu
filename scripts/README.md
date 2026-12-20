# 辅助脚本

放置开发启动、演示数据、契约校验、API 导出、备份与恢复脚本。Python 使用 `.py`，跨平台运行说明使用 `.md`，服务器脚本使用 `.sh`。客户端构建应调用其 Gradle Wrapper，避免另写一套构建流程。

## 目录与脚本索引

| 路径 | 用途 |
| --- | --- |
| [`mock-wechat-demo/`](mock-wechat-demo/README.md) | 模拟微信多账号群聊演示应用、脱敏种子附件与无头单元测试（配套 [功能验证与答辩操作指南](../docs/04-testing/120-demo-walkthrough.md)） |
| `check_stage_b_contract.py` | 校验阶段 B 协作契约与脱敏样例 |
| `verify_uc05_k02_sync.py` | UC05 / K02 任务同步核验脚本 |
