# 开序项目文档

## 当前版本

| 想了解的内容 | 从这里开始 |
| --- | --- |
| 两端分别能做什么，哪些数据会共享 | [需求基线](01-requirements/README.md) |
| 每轮交付了什么，为什么调整 | [迭代总结](05-iterations/README.md) · [逐次变更](../CHANGELOG.md) |
| 如何启动服务、升级数据库和制作安装包 | [交付指南](07-delivery/README.md) |
| 哪些测试已通过，哪些仍需实机验证 | [M4 验收报告](07-delivery/m4-verification.md) |

## 设计和过程记录

[分析模型](02-analysis/srs-models/README.md)保留了需求分析时的用例和活动图。[系统设计](03-design/README.md)记录了实现前的架构、数据模型和交互方案。部署时使用 [Alembic 迁移](../services/api/migrations/versions/)建库，设计阶段的 SQL 仅供对照。

- [技术决策](adr/)记录了协作权限、日程同步、附件版本和来源接入的取舍。
- [专项验证](04-testing/)按当时的版本保留截图与操作记录。演示来源接入可参考 [Windows 演示手册](04-testing/120-demo-walkthrough.md)。
- [AI 使用与贡献记录](08-ai-and-contributions/)按议题整理开发过程。
