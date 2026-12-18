# Windows 账号业务写入与同步验证

关联 [#71](https://github.com/CAPTCHA-Ma/KaiXu/issues/71) 和 [工作区同步验证](workspace-room-sync-verification.md)。

## 复现

在仓库根目录使用已安装本项目依赖的 API 虚拟环境、JDK 和 Android SDK。联调脚本自动分配本机端口并创建临时 SQLite 数据库。测试注册随机账号，打开两个独立设备会话和 Room 文件，结束时清理临时库。无需修改正式服务地址或登录个人账号。

```powershell
& services/api/.venv/Scripts/python.exe scripts/verify_workspace_sync.py
Set-Location apps/client
.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
```

Gradle 依赖已缓存时，两条测试命令都可以追加 `--offline`。此开关只限制 Gradle 获取依赖，联调依然会访问本机 API。

## 验证记录

2026-12-15 在 Windows 上使用本仓库 FastAPI 和临时 SQLite。联调调用桌面客户端的 DesktopSession、AppGraph 与 Room 数据源。界面由桌面测试单独覆盖。未执行 Docker、生产部署、两台物理机或 Android 与 Windows 跨端互操作测试。

共享层 250 项、桌面 144 项、Android 10 项共 404 项全部通过，无跳过。Android Debug 构建成功。下表两组联调均通过，脚本通过 Ruff 静态与格式检查。Kotlin 增量缓存关闭异常时，Gradle 自动回退至完整编译并成功。

| 入口 | 核对内容 |
| --- | --- |
| verifyWindowsWrites | 断网期间创建项目、个人和项目任务、固定事件、私人时段及文本资料，重开数据库后补传，第二设备每页拉取一条并核对估时和引用 |
| verifyWindowsWrites | 第二设备改截止日期、完成和重开任务、编辑事件和时段、修改资料，再删除个人任务、事件及资料，取消时段，第一设备连续同步两次 |
| verifyWindowsWrites | 两端基于同版本编辑，后提交的一端保留草稿并提示待处理，已接受版本保持不变 |
| verifyWorkspaceSync | 登录与刷新、响应丢失、依赖重放、账号隔离、共享成员、撤权后停止上传、退出后保留离线修改 |
| AccountSyncTest、WorkspaceDetailsScreenTest | 事务回滚、旧回执与后续修改、私人时段所有权、撤权、账号任务估时输入和入队 |

## 2026-12-18 工作区补充验收

按 Issue 验收标准的原顺序编号。桌面测试截图输出到 `apps/client/desktopApp/build/reports/workspaces/`，用合成数据。联调仍用上面的脚本，覆盖同一台 Windows 电脑上相互独立的客户端数据目录。

| 事项与条目 | 操作与期望结果 | 复现入口 |
| --- | --- | --- |
| [#76](https://github.com/CAPTCHA-Ma/KaiXu/issues/76) 1–2、10 | 离线写入、重启、丢失回执和重放，双端回读不重复，旧库保留原行 | verifyWindowsWrites、AccountSyncTest、test_private_session_state_upgrade_preserves_old_rows |
| #76 3–5、9 | 所有者和成员给同一任务分别排期，成员调整个人估时并锁定，双方仅看到自己的安排、备注和估时 | WindowsWritesSmoke.verifyMemberPlanning、verifyPersonalEstimate |
| #76 6–8 | 撤销冲突确认、截止变化、完成后保留或取消、撤权与脱链，失败时回滚 | WorkspaceOverviewScreenTest、AccountSyncTest、verifyCompletion、verifySessionResolution；session-merge-selection.png、session-merge-deadline.png |
| [#77](https://github.com/CAPTCHA-Ma/KaiXu/issues/77) 1–5、10–11 | 工作区或日历打开周计划，4 个任务共 615 分钟，避开重复课和例会。锁定后重算、撤销或退出，确认前不写入 | WeeklyPlanTest、bothWeeklyEntriesExitWithoutWrites；week-plan.png、week-compact.png |
| #77 6–8 | 均衡重算，按天或按任务核对移动与移除。每日结束改为 11 点，检查缺口、阶段顺序与锁定原因，撤销还原 | WeeklyPlanTest；week-short.png、week-diff.png |
| #77 9 | 确认过期草案或注入失败，检查回滚、防重复及跨端移动、移除 | failureAfterMovementAndInsertRollsBackBoth、repeatableCapacityAndStaleReview、verifyWeeklyDraft、test_devices_and_draft |
| [#78](https://github.com/CAPTCHA-Ma/KaiXu/issues/78) 1–3、11 | 创建课程和关联项目，异端修改与清空、版本再次变化、归档恢复、迁移 | verifyProfiles、AccountSyncTest、accountProfilesShowBothEditors；account-course.png、account-project.png |
| #78 4–8 | 多课程 CSV 中切换学期，取消重复行后手动改选，拒绝冲突、删除后复导和中途失败均不留下意外写入 | CourseTimetableCsvTest、WorkspaceDetailsScreenTest；semester.png |
| #78 9–10 | 从结果页查看课程或打开日历，验证第一节已选课和课程筛选。混合文件含已有课、无编号同名跨学期新课、重复与冲突，跳过一行，重启并在另一实例反序复导 | semesterPreviewCancelSelectAndRetry、importedCourseLinksToFirstSelectedLessonAndCorrectCalendar、verifyWindowsWrites 的 mixed timetable 检查 |

Windows 端一次事务保存业务数据和同步队列。离线提交仍逐条接收服务端回执，跨设备同步没有整批原子保证。服务端在线草案接口单独验证事务和重试。

## 数据边界

- 账号库在同一事务中保存业务行和待提交命令。个人任务和私人时段进入本人范围，项目任务、项目事件、链接和文本资料进入所属工作区。时段备注不会出现在共享任务载荷里。
- 任务预计用时可共享，个人剩余时间从本人快照读取。本机提醒、原文摘录、来源地址、专注历史及本机文件不上传。账号事件只支持单次事件，附件只展示资料信息。
- 同步冲突保留本地修改并显示待处理。私人时段与工作区档案可核对双方差异。缺少服务器版本的旧本地记录不会被自动补传或覆盖。
