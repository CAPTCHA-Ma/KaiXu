# Windows 工作区来源动态界面验证

2026-12-18 · [Refs #120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · [Refs #121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [AI 使用报告](../../08-ai-and-contributions/120-feed-ui.md)

## 本地验证

Windows，JBRSDK 21.0.9，Kotlin 2.2.20，JUnit 4.13.2。分支 `feat/120-121-source-feed-ui` 的 `fe93ec2` 通过首轮 11 项测试。追加选课收窄和测验用例后，最终复跑 `WorkspaceFeedUiTest` 8 项、`ChatUiTest` 5 项，13 项全部通过，耗时 73.4 秒。旧绑定回读曾在 8 秒内未见保存结果，已改为最多等待 20 秒，同时核对绑定状态和列表返回。

本地整模块 Gradle 编译遇到并发输出目录冲突及内存压力，已中止重叠任务。单进程使用 Gradle 生成的依赖和 Compose 编译插件参数，复用与 `9e1b9fc` 对比无源码差异的未改桌面类，通过 Kotlin JVM 编译改动文件并用 `org.junit.runner.JUnitCore` 运行。首次运行暴露了聚合提示内联返回生成无效字节码的问题，修正后重跑通过。综合分支另行验证完整 Gradle 构建。

在 `apps/client` 复验可执行以下 PowerShell 命令。

```powershell
$env:KAIXU_SCREENSHOT_DIR = Join-Path (Get-Location) 'desktopApp/build/reports/workspace-feeds'
.\gradlew.bat -PdesktopOnly=true --max-workers=1 :desktopApp:test --tests '*WorkspaceFeedUiTest' --tests '*ChatUiTest'
```

## 合成证据

| 验收范围 | 操作及结果 | 截图 |
| --- | --- | --- |
| AC-5、AC-9 | 合成回环中绑定两个微信群和两门已选课程，独立暂停一条。成员为空时不可保存，全群需显式选择且不送 AI。旧微信绑定回读，旧 QQ 历史只读，不触发发现。 | [多个绑定](feed-bindings.png) · [全群选择](feed-all-members.png) |
| AC-5、AC-6 | 从应用侧栏进入工作区，核对列表卡片和详情未读数。按来源、未读和附件筛选，已读与忽略只改变当前工作区。首页聚合提示可直达工作区来源动态。 | [动态列表](feed-overview.png) · [应用内提醒](feed-notice.png) |
| AC-6、AC-7 | 手动刷新、回溯天数校验、两种来源的频率、恢复授权回调。覆盖加载、无绑定、无匹配、桥接离线、退避、授权过期和失败提示。 | [状态提示](feed-status.png) |
| AC-8 | 复用工作区表单，核对 Canvas 作业截止时间按上海时区转换。取消没有写入。提交后检查临时 Room 数据库中的任务和固定事件。 | [任务复核](feed-review.png) |
| AC-8、AC-9 | 两种附件的回调均标识条目、文件及版本。共享资料上传需二次确认。切号、失权或条目版本变化后旧操作失效，其他可访问工作区保留。 | [附件复核](feed-attachment.png) |

补充用例 `authorizedCacheSurvivesFailureButCourseWithdrawalRejectsOldFileActions` 验证普通连接失败时保留已授权缓存，选课收窄后收起附件复核和聚合提示，再调用旧下载、确认上传和跳转操作均无效。仍有权访问的微信群和其他工作区保持可用。

`quizUsesOnlyReportedDeadlineAndUpdatesFollowSourceVersion` 在同一条目 ID 下切换 B → A 版本。缺少详情截止时间时不推断日期，收到有截止时间的更新后重新复核。撤销写权限会收起表单，未确认的草稿不产生任务。

所有账号、群、课程和附件均为合成数据。测试使用 `FeedTestEngine` 投影已授权状态，实际验证范围截止于界面回调、临时数据库与本机测试服务。轮询与 10 秒聚合由引擎负责。真实用户授权、传输内容、生产服务端和安装包未在本次界面验证中使用。
