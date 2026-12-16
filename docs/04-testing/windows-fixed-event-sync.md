# Windows 固定事件联调记录

2026-12-16 · [Issue #79](https://github.com/CAPTCHA-Ma/KaiXu/issues/79) · [PR #86](https://github.com/CAPTCHA-Ma/KaiXu/pull/86) · [产品确认](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7762352020)

## 对照版本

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

## 运行记录

| 实际版本 | 检查 | 结果 |
| --- | --- | --- |
| `61af623894e9832de75f4b303ceb80a307337e49` | [推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49747838891)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49748007794) | 两项通过。推送检查的 JUnit XML 共 252 项共享 JVM 测试和 150 项桌面测试，无失败、错误或跳过。下图来自该次 Compose 测试的制品 |
| 同上 | Windows 运行 `verifyFixedEventSync`、`verifyWorkspaceSync`、`verifyWindowsWrites` | 三项通过，用时 16 分 9 秒。依次覆盖事件双端、工作区授权和 #72 账号写入。事件任务通过离线重开和每页一条、双向增删改、改期与取消后的视图、提醒时刻与合法拆分共四组断言 |
| API 固定提交 | Python 3.13.5，`python -m pytest -q tests/test_fixed_event_recurrence.py` | 9 项通过 |
| 样例固定提交 | 读取 `exchanges.json`，比对第 4、7 条响应和第 8、9、13 条快照 | 拒绝修改前后 revision 同为 4。新版见工作区及三条事件，旧版只见工作区。独立系列拆分后新旧版本分别为 1、2。这项为静态核对 |
| Windows 验证版 | `python scripts/check_stage_b_contract.py` | 8 个 UC14 操作、4 个冻结读取、38 个交互和 8 条计划项通过。此项是已有契约回归 |
| Windows 验证版 | 本机重复运行上述三项回环任务 | 9 分 6 秒构建成功，三项再次通过。事件任务在前四组断言基础上增加两端并发取消与拆分，服务端拒绝过时拆分，A 撤回临时系列，再同步后 A、B 均保留取消 |
| Windows 验证版 | [推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49750201066)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49750209798) | 两项通过。推送检查的 JUnit XML 共 252 项共享 JVM 测试与 151 项桌面测试，无失败、错误或跳过，含跨午夜调课的表单和提醒回归。CI 在 Ubuntu 24.04 上运行 |

### 复验命令

在仓库根目录启动 PowerShell，使用 JBR SDK 21.0.9、Gradle Wrapper 8.13、Python 3.13 与 uv。确保已取回上述 API 提交，并将 `JAVA_HOME` 指向 JBR SDK。以下命令把服务端解到临时目录，避免替换工作区代码。

```powershell
$env:JBR_HOME = $env:JAVA_HOME
$dir = Join-Path $env:TEMP ("kaixu-79-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $dir | Out-Null
git archive --format=zip -o "$dir/api.zip" 26307a1585cfbc23c6547063c36d770048e23934 services/api
python -m zipfile -e "$dir/api.zip" $dir
Push-Location "$dir/services/api"
uv sync --frozen --python 3.13
& .\.venv\Scripts\python.exe -m pytest -q tests/test_fixed_event_recurrence.py
Pop-Location
& "$dir/services/api/.venv/Scripts/python.exe" scripts/verify_workspace_sync.py :desktopApp:verifyFixedEventSync
python scripts/check_stage_b_contract.py
Push-Location apps/client
.\gradlew.bat -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test
Pop-Location
```

联调脚本自动追加主线的两项验证。已缓存依赖时可给 uv 和 Gradle 加 `--offline`。原生窗口复核时按上表依次操作，切换日与周、打开侧栏和记录详情，然后切换账号检查旧卡片消失。

## 验证边界

- Room 保留 v9。账号同步使用服务端显式 `isOverride=true`、`isCancelled=true` 的活动例外，落库时复用已有取消占位。普通查询隐藏占位，展开查询仍读取它。服务端数据库迁移归 [#85](https://github.com/CAPTCHA-Ma/KaiXu/pull/85)。
- Windows 联调使用同一 JVM 下两个独立 Room 目录、两个设备标识和两次登录，共用一次性测试账号。FastAPI 在临时回环端口提供实际 HTTP 读写，服务端使用临时 SQLite。未连接生产环境、PostgreSQL 或两台物理设备。
- 提醒属于当前挂载空间，随应用运行。关闭期间错过的提醒不补发。Compose 测试使用合成内容，通过语义点击“查看日程”并核对调课详情。未执行两个原生窗口的人工鼠标验收，也未验证系统通知或后台推送。

![测试时钟下的调课提醒卡](screenshots/fixed-events/fixed-event-reminder.png)
