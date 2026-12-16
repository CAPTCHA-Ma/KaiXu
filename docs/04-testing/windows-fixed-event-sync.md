# Windows 固定事件联调记录

2026-12-16 · [Issue #79](https://github.com/CAPTCHA-Ma/KaiXu/issues/79) · [PR #86](https://github.com/CAPTCHA-Ma/KaiXu/pull/86) · [产品确认](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7762352020)

## #85、#87 和 #83 合入后的 Windows 复验

2026-12-16 在 `feat/79-fixed-event-sync-reminders` 合入主线，保留 PR #86 和 `Refs #79`。本轮沿用 [ADR-079](../adr/ADR-079-fixed-event-sync.md) 的课次身份、例外和兼容读取规则。

| 对象 | 本轮版本 |
| --- | --- |
| 最终联调 | Windows `8d062d94439a54d7171e89b5d40192854aafa09b`，实际 API 从已含 [#83](https://github.com/CAPTCHA-Ma/KaiXu/pull/83) 的主线 `73dd6f822e8f50e7f43823558fdc9c39c172be04` 独立导出。两者的 `services/api` 树均为 `80dd64d58a6a40b9a0bbcb4f8da4028daacd2181` |
| 上一轮整合 | 已验客户端 `7e5eace71fd2577fdaf08632751f8125beeeaa9a` 合入主线 `fde83729d52f3545c88af7e5b9b9168e002b210b` 后得到 `c60eb2e7b36e4685b64e327177549a1008e6681c`。该轮 API 与 [#85](https://github.com/CAPTCHA-Ma/KaiXu/pull/85) 的 `4219175b317356c0ed6aa3f6b0b8b8d91158356d` 一致 |
| 来源管理 | [#87](https://github.com/CAPTCHA-Ma/KaiXu/pull/87) 已由 `4c680c67597c843d7e25d37aab56097bace7e3e7` 合入主线 |
| 环境 | Windows NT 10.0.26300 x64，JBR 21.0.9+1-b1038.91，Gradle 8.13，Python 3.13.5，临时 SQLite，FastAPI 回环 HTTP |

以 `3cfe3dab` 为共同起点，比较合入前后 `apps/client` 的 `git diff --no-renames --unified=0` 路径和增删行。#86 的 32 个文件、主线的 12 个文件分别逐行相同。第一次合入的唯一文本冲突在 AI 台账，保留双方记录。第二次合入 #83 自动保留台账末尾的资料版本记录。`c60eb2e` 和 `8d062d9` 的客户端树相同。#83 调整了资料相关的同步回执，因此换用新主线后端复跑。对照最终主线，`services`、`contracts`、`scripts` 和 `.github` 均无差异。

复查三个双方均改过的入口。桌面导航同时保留来源管理路由和跨页提醒卡，提醒按系列 ID 与原定日期打开调课详情。容器保留来源仓储的会话校验和两条同步路径的事件刷新。账号会话保留来源接口，日程分页继续请求 `includeRecurring=true`。

### 最终主线复验

从 `73dd6f82` 导出的 API 使用单独的 Python 虚拟环境和临时数据库。Windows 在 `8d062d9` 复验，未改后端或重跑 PostgreSQL。

| 检查 | 实际结果 |
| --- | --- |
| 同账号双目录 | `verifyFixedEventSync` 下列五组断言全部通过，`verifyWorkspaceSync`、`verifyWindowsWrites` 通过。三项合计 36 秒 |
| 共享和桌面 | 强制重跑 252 项共享 JVM 测试，另跑 25 项桌面专项，耗时 2 分 16 秒。JUnit XML 无失败、错误或跳过。与下列全量回归有重复，不重复计数 |
| 提醒和来源管理 | 两轮均验证提醒刷新、跳转、侧栏和来源页入口。两轮 Windows 提醒卡 PNG 的 SHA-256 均为 `ae6e8c9f409046a65a0d51191ad61b4e06e3ded8a6f216a80002d8abbe79f30e` |
| 后端和契约 | `tests/test_fixed_event_recurrence.py` 9 项通过，阶段 B 脚本通过 8 个 UC14 操作、4 个冻结读取、38 个交互和 8 条计划项 |

### 合入 #83 前的整合结果

| 检查 | 结果 |
| --- | --- |
| 同账号双目录回环 | 3 分 5 秒构建成功。`verifyFixedEventSync` 五组断言均通过，脚本追加的 `verifyWorkspaceSync` 和 `verifyWindowsWrites` 也通过 |
| 事件任务的五组断言 | ① 离线重开、旧快照升级、每页一条 ② 独立和工作区双向增删改、关闭和到点提醒 ③ 改期与取消后拒绝覆盖，并核对日周历、筛选、概览及详情 ④ 新旧提醒时刻、去重、合法拆分 ⑤ B 先取消，A 撤回被拒绝的离线拆分，再同步后仍保持取消 |
| Windows 桌面专项 | 25 项通过，无跳过。包含事件与日程 10 项、应用导航 9 项、来源仓储 6 项。实测从本地来源页进入登录设置，刷新提醒后仍只有一张卡，点击后打开调课详情，再刷新不重现 |
| Windows 全量与整合版 CI | 本机强制重跑共享 JVM 测试并运行完整桌面套件，用时 11 分 57 秒。[推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49766527886)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49766547618)均通过。本机及推送制品中均为共享 252 项通过，桌面 158 项通过，未配置来源测试环境的 `SourceLiveTest` 跳过 1 项。前列 25 项专项已包含在全量统计内 |
| 后端与契约 | 从上述主线导出的 API 上运行 `tests/test_fixed_event_recurrence.py`，9 项通过。阶段 B 脚本通过 8 个 UC14 操作、4 个冻结读取、38 个交互和 8 条计划项 |

下图来自 `c60eb2e` 上的 Windows `FixedEventReminderUiTest`。测试时钟为 1 月 12 日 14:20，卡片显示的是改期后的开始时间 14:30。

![Windows 复验中的调课提醒卡](screenshots/fixed-events/windows-c60eb2e.png)

## 首轮对照版本

| 对象 | 固定提交 | 作用 |
| --- | --- | --- |
| Windows 基线 | `3cfe3dabffce5e969aa03d186403a4f494e64cdd` | #72 合入后吸收主线，沿用现有账号队列、依赖、回执和分页 |
| Windows 验证版 | `ccf078341fd514da9864fc04d31dc9b1df1ed1ec` | 含桌面联调入口、Room 回归、Compose 提醒测试 |
| API | `26307a1585cfbc23c6547063c36d770048e23934` | [课次回归](https://github.com/CAPTCHA-Ma/KaiXu/blob/26307a1585cfbc23c6547063c36d770048e23934/services/api/tests/test_fixed_event_recurrence.py)与本机回环服务 |
| K03、K09 共用的 HTTP 样例 | `1ed4361efe09b55b8ebb0bf0a8eec60b82608d0c` | [13 条请求和响应](https://github.com/CAPTCHA-Ma/KaiXu/blob/1ed4361efe09b55b8ebb0bf0a8eec60b82608d0c/contracts/examples/fixed-event-sync/exchanges.json)，与上述 API 提交的 `services/api` 无差异 |

## 复验数据

[桌面夹具 weekly.json](../../apps/client/desktopApp/src/test/resources/fixed-events/weekly.json) 使用上海时间，`expected` 每行依次为原定日期、实际开始时间及应提醒时间。2027 年 1 月 4 日起每周一、三 09:00 上课，至 1 月 20 日，提前 15 分钟。1 月 11 日课次改到 12 日 14:30，提前 10 分钟，13 日单次取消。

| 操作 | 预期及自动化核对位置 |
| --- | --- |
| A 离线创建独立及工作区事件、系列与例外，重新打开数据库后同步 | B 每页取一条。旧客户端个人快照只见单次事件。即使本地已有同一修订号，升级后首次挂载仍拉取完整系列 |
| B 调整两个单次事件并关闭或设为到点提醒，A 读回后删除 | B 刷新后两个事件均消失，关闭为 `null`，到点为 `0` |
| 1 月 6 日起尝试覆盖后续 | 已有例外时拒绝整项修改，提示改选“仅本次”。反复刷新后，两端日历、周历、工作区筛选及概览都只在 12 日显示这周的调课，详情仍以 11 日为课次键，13 日查无详情 |
| 1 月 18 日起修改后续 | 受影响区间无例外，原系列截到 17 日，新系列 10:00 开始，09:55 提醒，原 13 日取消保留 |
| 跨端抢先取消 | B 的取消先到达服务端。A 的离线拆分被拒绝，收到完整快照后撤回临时系列，保留拒绝记录和取消课次 |
| 可控时钟 | 11 日及 13 日 08:45 无提醒，12 日 14:20 仅一次。另测同时到期、0 和 10080 分钟、关闭、回拨、重启、删除、跨午夜及刷新去重 |

## 首轮运行记录

| 实际版本 | 检查 | 结果 |
| --- | --- | --- |
| `61af623894e9832de75f4b303ceb80a307337e49` | [推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49747838891)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49748007794) | 两项通过。推送检查的 JUnit XML 共 252 项共享 JVM 测试和 150 项桌面测试，无失败、错误或跳过。下图来自该次 Compose 测试的制品 |
| 同上 | Windows 运行 `verifyFixedEventSync`、`verifyWorkspaceSync`、`verifyWindowsWrites` | 三项通过，用时 16 分 9 秒。依次覆盖事件双端、工作区授权和 #72 账号写入。事件任务通过离线重开和每页一条、双向增删改、改期与取消后的视图、提醒时刻与合法拆分共四组断言 |
| API 固定提交 | Python 3.13.5，`python -m pytest -q tests/test_fixed_event_recurrence.py` | 9 项通过 |
| 样例固定提交 | 读取 `exchanges.json`，比对第 4、7 条响应和第 8、9、13 条快照 | 拒绝修改前后 revision 同为 4。新版见工作区及三条事件，旧版只见工作区。独立系列拆分后新旧版本分别为 1、2。这项为静态核对 |
| Windows 验证版 | `python scripts/check_stage_b_contract.py` | 8 个 UC14 操作、4 个冻结读取、38 个交互和 8 条计划项通过。此项是已有契约回归 |
| Windows 验证版 | 本机重复运行上述三项回环任务 | 9 分 6 秒构建成功，三项再次通过。事件任务在前四组断言基础上增加两端并发取消与拆分，服务端拒绝过时拆分，A 撤回临时系列，再同步后 A、B 均保留取消 |
| Windows 验证版 | [推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49750201066)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49750209798) | 两项通过。推送检查的 JUnit XML 共 252 项共享 JVM 测试与 151 项桌面测试，无失败、错误或跳过，含跨午夜调课的表单和提醒回归。CI 在 Ubuntu 24.04 上运行 |

## 新基线复验命令

在包含 `8d062d9` 的工作分支根目录启动 PowerShell，确保已取回主线 `73dd6f82`，将 `JAVA_HOME` 指向 JBR SDK。以下命令把服务端解到临时目录，避免替换工作区代码。

```powershell
$env:JBR_HOME = $env:JAVA_HOME
$dir = Join-Path $env:TEMP ("kaixu-79-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $dir | Out-Null
git archive --format=zip -o "$dir/api.zip" 73dd6f822e8f50e7f43823558fdc9c39c172be04 services/api
python -m zipfile -e "$dir/api.zip" $dir
Push-Location "$dir/services/api"
uv sync --frozen --python 3.13
& .\.venv\Scripts\python.exe -m pytest -q tests/test_fixed_event_recurrence.py
Pop-Location
& "$dir/services/api/.venv/Scripts/python.exe" scripts/verify_workspace_sync.py :desktopApp:verifyFixedEventSync
python scripts/check_stage_b_contract.py
Push-Location apps/client
.\gradlew.bat --max-workers=1 -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:desktopRuntimeInfo :shared:jvmTest --rerun :desktopApp:test --tests '*FixedEvent*' --tests '*LocalScheduleScreenTest.movedOccurrence*' --tests '*LocalScheduleScreenTest.drawerRuleChange*' --tests '*AppNavigationTest' --tests '*SourceRepositoryTest'
.\gradlew.bat --max-workers=1 -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest --rerun :desktopApp:test
Pop-Location
```

联调脚本自动追加 `verifyWorkspaceSync` 和 `verifyWindowsWrites`。本轮使用已缓存依赖，给 uv 和 Gradle 加了 `--offline`。第一条 Gradle 命令为最终主线的专项复验，第二条为相同客户端树的全量检查。使用 `--rerun` 可避免共享测试被标记为 `UP-TO-DATE`。原生窗口复核时按上表依次操作，切换日与周、打开侧栏和记录详情，然后切换账号检查旧卡片消失。

## 验证边界

- Room 保留 v9。账号同步使用服务端显式 `isOverride=true`、`isCancelled=true` 的活动例外，落库时复用已有取消占位。普通查询隐藏占位，展开查询仍读取它。服务端数据库迁移归 [#85](https://github.com/CAPTCHA-Ma/KaiXu/pull/85)。
- Windows 联调使用同一 JVM 下两个独立 Room 目录、两个设备标识和两次登录，共用一次性测试账号。FastAPI 在临时回环端口提供实际 HTTP 读写，服务端使用临时 SQLite。未连接生产环境、PostgreSQL 或两台物理设备。
- 提醒属于当前挂载空间，随应用运行。关闭期间错过的提醒不补发。Compose 测试使用合成内容，通过语义点击“查看日程”并核对调课详情。未执行两个原生窗口的人工鼠标验收，也未验证系统通知或后台推送。

![测试时钟下的调课提醒卡](screenshots/fixed-events/fixed-event-reminder.png)
