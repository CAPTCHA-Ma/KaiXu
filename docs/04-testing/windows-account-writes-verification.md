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

## 2026-12-19 自然周和个人作息

| 验收场景 | 操作与预期 | 复现入口 |
| --- | --- | --- |
| 找到整周规划 | 从工作区首页、日历的「多任务周计划」进入，或从课程、项目的任务栏点「整周排期」。后者只预选该工作区任务，仍可勾选其他任务。 | WorkspaceDetailsScreenTest 的 bothWeeklyEntriesExitWithoutWrites、workspaceTaskListStartsWithOnlyItsOwnTasksSelected |
| 日程与课表 | 点日期查看当天的完整日程。上方彩条按全期单日最高草案工时等比显示，不计已有课次与会议。切到「周课表 · 拖动调整」，同一时刻跨天对齐。为保证短段也能看清标题和起止时间，局部刻度会展开，拖动按对应刻度逆算，每 5 分钟吸附。把紧接例会的 15:00–15:10 拖到次日并核对保存，回读仍为 10 分钟。 | WeeklyPlanTest 的 shortBlocksKeepNamesAndTimesInBothViews、gridUsesTheSameScaleForRenderingAndDraggingShortSlots |
| 按天排期 | 本周、下周按上海日期的周一至周日切换。选「可用时间」，点日期原位编辑，或在时间条空白处拖选，拖动端点调整。在「排期规则」选择天数、节奏、时长上限及休息间隔。设置周末和周三休息，周四设 09:00–12:00、14:00–17:00、19:00–21:00。可用时段合计含尚未扣除的课程与会议。 | WeeklyPlanTest 的 editWeekdaysSaveRoutineAndApplyWithBreaks、naturalWeekAndDateExceptionsAcrossYearBoundary |
| 预览和保存 | 重叠输入不能计算。分天均衡，重新计算后核对差异，采用方案前后均不写日历。纯新增时按任务和日期核对 14 个时段，移动或删除时逐项对照。确认后 4 个任务共 615 分钟，全部在可用窗口内。越过午休、移到休息日、锁定草案跨出日期范围时禁止静默保存。 | WeeklyPlanTest 的 distinctWindowsEnforceGapsRestDaysAndLockedDrafts 及以上交互用例 |
| 模板和隔离 | 选择 7 天并点「设为每周作息」，立即单独保存这七天的可用时段。下次打开按星期自动复用，删除模板不会删除日历记录。Room v13 自动升级至 v14，原行保留。两个实例间仅同步确认后的工作时段，作息不入同步队列。 | WeeklyRoutineTest、SpaceMigrationTest、openingNextWeekReusesRoutineAndExplicitDeleteLeavesCalendarAlone、verifyWindowsWrites 的 weekly split windows |

从 `apps/client` 运行 `.\gradlew.bat -PdesktopOnly=true :shared:jvmTest :desktopApp:test`。周计划截图默认在 `desktopApp/build/reports/workspaces/`，包括 `weekly-hours.png`、`weekly-hours-compact.png`、`weekly-hours-plan.png`、`weekly-hours-agenda-compact.png`、`weekly-hours-drag.png`、`weekly-short-slot.png`、`weekly-hours-review-compact.png` 和 `weekly-hours-saved.png`。CI 通过 `KAIXU_SCREENSHOT_DIR` 收集周计划图。

## 周计划范围与时间编辑

### 日历周排程实时预览

在日程中打开「多任务周计划」时自动生成草案。「本周」从当前时刻排至周日，今天从下一个 5 分钟刻度起寻找空档，遵守可用时间和截止时间。「下周」覆盖下周一至周日。若先翻到其他周，再打开排程，沿用正在查看的周。日期下拉仍可选择 1–14 天。勾选任务、调整时段或节奏后，左侧自动更新，最后一次有效输入生效。自动预选只考虑范围内未逾期任务，最多 50 项。点任务标题展开完整名称和工时明细，左侧日历突出显示相应安排。任务统一显示在同一列表，所选范围内到期的任务优先。右侧勾选框控制是否参与排程，勾选时顺序不变。范围外未过期任务可手动选入，手动取消跨范围保留。已过期任务只在底部显示，不参与预选、全选和计数。精确截止按时刻判断，日期型截止保留到当天结束。全选按显示顺序最多取 50 项。已有个人作息会自动套用，编辑每日起止会在这次排程内改用统一时间，不写回模板。

在周日历上拖动未锁定草案，以 5 分钟为单位移动，松手前查看新日期和起止时间。冲突时仅边框和短提示使用红色。时段重叠与休息间隔不足分别提示，松开后保持原位。单击色块可以调整日期、开始、结束或分钟数。改分钟数后自动更新结束时间，直接修改起止时间会反算时长。普通编辑框不提供锁定或移除，历史锁定时段仍可明确解锁。当前范围内的手动调整优先保留，调整条件后碰到冲突需先解决。只有「核对并应用」后的最终确认会写入日历。工作区详情的独立周计划仍可编辑分日作息，继续沿用独立的核对流程。

在 `apps/client` 运行 `.\gradlew.bat -PdesktopOnly=true :desktopApp:test --tests "*InlineSmartSchedulingUiTest*"`。测试使用临时 Room 库，截图写入 `KAIXU_UI_REFACTOR_SHOT_DIR` 或 CI 的 `KAIXU_SCREENSHOT_DIR`。

- `resizableDrawerAndInlineSingleTaskPlannerPreserveCalendar` 验证侧栏拖宽与双击复位、单任务预估单位切换、拆分与候选日期、重叠提示和放弃草案后不写入。查看 `13-schedule-resized-wide-drawer.png` 和 `16-schedule-single-task-overlap-tint.png`。
- `inlineWeeklyPlannerOverlaysCalendarPreservesContextAndAppliesPlan` 覆盖日期下拉、无效时间、清空和全选、冲突回退、鼠标跨日拖动、正常与冲突浮签的尺寸上限、弹窗中修改分钟数并回读、拒绝跨日超长输入、保留手动调整和退出不写入。重新进入后将首段改为 14:15–15:00 并确认，只写入两项任务的 150 分钟。查看 `02a-date-menu.png`、`03-week-drag.png`、`03a-week-conflict.png`、`04b-inline-time-edit.png`、`05-schedule-inline-review.png`。
- `inlineWeeklyPlannerOpensWithDraftFromNowThroughSunday` 在周六 16:07 打开即预排两段，首段从 16:10 开始。周日重新进入仅排当天。查看 `01a-week-open.png`。
- `inlineWeeklyPlannerRespectsEveningAvailabilityInCalendarShowcase` 验证周六晚间使用原始演示数据，默认时段结束后不会越界排期，延长可用时间自动更新，翻周后重新预选，预览不落库。
- `inlineWeeklyPlannerTracksCalendarSelectionAndLastValidWindow` 覆盖日历翻周，四项任务减为两项，快速修改到 19:30，自动滚动到晚间，校验 14 天上限，范围缩短后手动补选与六段落库。查看 `07-week-multiple.png`、`08-week-evening.png` 和 `08a-week-single-list.png`。
- `inlineWeeklyPlannerUsesOneListAndKeepsSavedSessionControlsMinimal` 覆盖当前范围任务优先展示、勾选状态、工时分解、已保存时段无多余标签和历史锁定记录解锁后退出不写入。查看 `09-week-saved.png`、`10-week-task-list.png`、`11-week-task-detail.png`、`12-week-long-title.png` 和 `13-expired.png`。
- `inlineWeeklyPlannerBulkSelectionFollowsVisibleOrder` 使用 1 项范围内任务、50 项以后截止的任务和 1 项已过期任务，清空后选前 50 项，验证按列表顺序勾选 50/51 项，退出不写入。

对照同一组 4 项任务，每项 135 分钟，全天可用时段 09:00–18:00，每段最多 45 分钟，间隔 10 分钟。以下为该样例的结果，实际日期和时段随日程与截止时间变化。

| 节奏 | 实测草案 | 截图 |
| --- | --- | --- |
| 尽早完成 | 前 3 天每天 3 小时，上午和下午各 2 段 | `07-week-early.png` |
| 分天均衡 | 6 天每天 90 分钟，上午和下午各 1 段 | `07-week-multiple.png` |
| 整段专注 | 4 天每天集中安排一项任务，保留 3 个完整时段 | `07-week-focus.png` |

运行 `.\gradlew.bat -PdesktopOnly=true :shared:jvmTest --tests "*WeeklyPlacementTest"` 复验三种节奏。尽早完成和整段专注按待排工时设置单日目标，默认每半天 90 分钟、每天 90–180 分钟，至少容纳一个完整时段。已保存和锁定的时段计入负荷。午间优先留空，截止前时间紧张时允许更紧凑的安排，仍遵守可用时段、休息间隔和截止时间。

在 `WeeklyPlanTest` 复验以下路径，截图沿用上方目录。

- `rangeDefaultsManualOverridesAndExactTimeReview` 验证切换周次、自选任务、日期校验、直接改时间、冲突提示、预计工时缺口和最终落库。查看 `scope-this.png`、`scope-dates.png`、`scope-conflict.png`、`scope-clock.png`。
- `scopeUsesLocalDeadlineAndPreservesManualOptOut` 覆盖精确截止时刻、日期型截止和手动取消。
- `evenPaceCountsExistingWorkButRespectsEarlierCutoff` 核对有其他安排时优先选较空的一天，同时保证早截止任务不会被推迟。

## 数据边界

- 账号库在同一事务中保存业务行和待提交命令。个人任务和私人时段进入本人范围，项目任务、项目事件、链接和文本资料进入所属工作区。时段备注不会出现在共享任务载荷里。
- 任务预计用时可共享，个人剩余时间从本人快照读取。本机提醒、原文摘录、来源地址、专注历史及本机文件不上传。账号事件只支持单次事件，附件只展示资料信息。
- 同步冲突保留本地修改并显示待处理。私人时段与工作区档案可核对双方差异。缺少服务器版本的旧本地记录不会被自动补传或覆盖。
