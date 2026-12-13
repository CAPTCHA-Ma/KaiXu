# 工作区 Room 与 v0.1 同步验证

[工作区跟踪 #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [课程关联权限 #45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [W11 验收矩阵](../03-design/workspace-account-integration.md) · [AI 使用报告与代码来源](../08-ai-and-contributions/11-workspace-room.md)

## 入口与不变量

桌面目录及编辑走 WorkspaceViewModel → WorkspaceUseCases → DefaultWorkspaceRepository → 当前空间的 WorkspaceDataSource。概览走 WorkspaceOverviewViewModel → WorkspaceOverviewUseCase → DefaultWorkspaceOverviewRepository。在同一 Room 事务取出可读工作区、任务、课程及本人时段，再按上海自然日展开课次并筛选。详情、关联项目和资料均沿用原始 ID。独立本地库不创建同步调度器。账号、独立本地的文件路径和失效机制沿用 [#43](workspace-space-context-verification.md)。

账号库在同一个写事务更新业务行与 sync_outbox。对同一实体或关联课程有依赖时记录前序 operationId。发送前持久化 UNKNOWN，丢失响应先查回执，只有 OPERATION_NOT_FOUND 才按原信封重发。普通重试保留 ID、依赖和正文。明确修正使用新 ID，旧命令留作 SUPERSEDED，尚未执行的后继按原顺序重新关联。回执只确认相应 localRevision。完整拉取成功后才提交 scope revision。

## 验收覆盖

| 事项 | 验证入口 | 检查内容 |
| --- | --- | --- |
| UC02.1–4 | WorkspaceEntryTest、WorkspaceDatabaseTest、WorkspaceScreenTest | 课程和项目创建、编辑、选择/解除/保留、按所有者及类型重名校验、已归档只读和恢复，重开后原 ID 和时间保留 |
| UC03.1–3 | WorkspaceEntryTest、WorkspaceOverviewUseCaseTest、WorkspaceOverviewScreenTest | 工作区与全局详情共用 ID，状态/截止交集、统计、七日边界、移动/取消课次、本人时段和独立本地资料 |
| W11-01、02、11 | DesktopSpaceTest、WorkspaceScreenTest | 独立及甲乙库分离，退出等待事务，旧源拒绝访问，迟到结果、导航及草稿隔离 |
| W11-03、04 | AccountSyncTest、WorkspaceScreenTest | 真实文件关闭重开，触发器中止入队后业务与队列回滚，表单保留可重试 |
| W11-05、06、07 | AccountSyncTest、WorkspaceSyncSmoke | 前序依赖，丢失响应，重复提交，重启后回执补查，旧回执不覆盖后续修改，混合失败、冲突和显式修正 |
| W11-08、09、14 及 #45 | AccountSyncTest、SpaceMigrationTest、WorkspaceScreenTest | 私人课程不存 ID，成员只能保留，所有者显式解除或选择活动课程，交接前后复核，既有长名称只改说明，跨所有者同名 |
| W11-10、17 | AccountSyncTest、WorkspaceSyncSmoke | 仅范围清单明确撤权或拉取/回执 403 MEMBERSHIP_REVOKED 且范围匹配才清理。详情 404、普通 FORBIDDEN、批内拒绝、401、超时和 5xx 不清库 |
| W11-15 | AccountSyncTest | 固定 revision 分页、游标、失败不推进、SNAPSHOT_CHANGED 后重新对账，不覆盖未确认业务行 |
| W11-13、16、18 桌面部分 | WorkspaceEntryTest、AccountSyncTest、WorkspaceSyncSmoke | 恢复关联、私人时段和估时不进入共享信封，独立账号无权读取他人私人项目和课程 |

## 范围边界

服务端版本按 master 2c4dfe40。#45 的服务端变更由 [PR #46](https://github.com/CAPTCHA-Ma/KaiXu/pull/46) 独立处理。OWNER/MEMBER、PRIVATE、真实交接和撤权中的成员状态由合成投影及故障响应验证，未完成真实 UC14 邀请、入组、交接与撤权验收。W11-12 和其他 W11 条目的 Android 端、生产部署、多设备及真实断网场景均待联调。

v0.1 仅含工作区命令与 TASK_CREATE。当前工作区内新建 TODO 入队，个人时段、估时和来源信息不上传。任务后续本地编辑和删除、独立任务、固定日程、资料没有在本次工作区提交中新增远端协议。资料仍按原有独立本地权限使用。桌面令牌仅在进程内，进程重启后须重新认证才能挂载相应账号，数据库与未确认命令持久保留。
