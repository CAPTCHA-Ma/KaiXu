# 工作区概览与分屏日历的重复课次验证

## 2026-12-11 本地工作区收口

[Issue #10 的产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/10#issuecomment-7642283809)将本轮归入内部目标「M1-本地工作区收口」。负责人为 CNnx686，GitHub 尚无正式 Milestone。链接和文本资料满足本轮入口要求，附件与版本由后续资料任务承接。

[PR #25](https://github.com/CAPTCHA-Ma/KaiXu/pull/25) 从原 head `d637c9954894765a706002e5b9d47bc29e018ecc` 合入 `master` 的 `695b9314f93c56a0a743a16722656ad65d194e09`。两个入口用序列 ID 和原定日期定位课次。工作区直接打开所选课次，分屏日历先打开侧栏，再从「完整详情」查看或编辑。只读状态以课次和原序列的权限与归档状态为准。

### Windows 上的验证

应用代码为 [`ebab475c`](https://github.com/CAPTCHA-Ma/KaiXu/commit/ebab475cf49ec074d51f6023ac2d2912b4467155)。采用相同应用代码的 [`861cd0d0`](https://github.com/CAPTCHA-Ma/KaiXu/commit/861cd0d07d22c7e663a9433eabd438fc0118a66f) 还为工作区管理测试先断言新建的 Room 库为空，再开始界面操作。下面的 Windows 全量结果对应此测试版本。应用代码的 [push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48922932611) 和 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48922937966) 已通过 Client tests。测试提交的 [push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48926683481) 和 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48926690687) 也已通过。交接提交对应的两项运行见 [PR 检查页](https://github.com/CAPTCHA-Ma/KaiXu/pull/25/checks)。

本机为 Windows 11 x64，内部版本 26300。Gradle Wrapper 8.13 使用 JBR SDK 21.0.9+1-b1038.91。依赖来自本机 Gradle 缓存。以下最终复跑命令在 `apps/client` 运行，`JAVA_HOME` 和 `JBR_HOME` 均指向该 JBR。桌面测试用独立临时目录，并为每个 Room 用例建立专用数据库。

```powershell
$evidence = Join-Path $env:TEMP ("KaiXu-pr25-tests-" + [guid]::NewGuid())
$env:LOCALAPPDATA = Join-Path $evidence 'test-appdata'
$env:KAIXU_SCREENSHOT_DIR = Join-Path $evidence 'screenshots'
New-Item -ItemType Directory -Force $env:LOCALAPPDATA,$env:KAIXU_SCREENSHOT_DIR | Out-Null
$env:JAVA_TOOL_OPTIONS = '-XX:ActiveProcessorCount=2'
$forks = Join-Path $evidence 'desktop-test-forks.gradle'
@'
allprojects {
    tasks.withType(Test).configureEach {
        if (project.path == ':desktopApp') {
            maxParallelForks = 1
            forkEvery = 1
        }
    }
}
'@ | Set-Content -LiteralPath $forks -Encoding ascii
.\gradlew.bat --offline --no-daemon --max-workers=1 --console=plain `
  '-Dorg.gradle.jvmargs=-Xmx1024m -Dfile.encoding=UTF-8' `
  '-Pkotlin.compiler.execution.strategy=in-process' `
  -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" --init-script $forks `
  :shared:cleanJvmTest :shared:jvmTest :desktopApp:test
```

Windows 测试报告中，共享 JVM 有 39 个测试类、190 个用例，桌面有 11 个测试类、66 个用例，全部通过。两组均为 0 失败、0 错误、0 跳过。`git diff --check` 及完整 PR 差异空白检查均通过。[Windows 测试摘要](workspace-recurring-windows.txt)

| Windows 回归 | 实际观察 |
| --- | --- |
| 工作区近七日及单次操作 | 在真实 Room 中建立两个工作区和两条始于上周的每周课程。概览打开本周的日期，单次改名并移到项目，取消另一课次后原工作区显示「暂无相关日程」。 |
| 关闭并重开 | 销毁桌面界面和 ViewModel，关闭 Room 文件，用同一文件创建全新的数据库连接和 AppGraph。项目中保留修改后的课次，原工作区仍为空。两条序列的下一周均保留原标题和归属。 |
| 分屏日历 | 从下一周课次的侧栏进入完整详情，编辑器显示所选日期。仅取消该次后返回同一周，选「今天」仍能看到本周课次。例外课次的标题可独立修改，说明和提醒保留。 |
| 只读与详情返回 | 归档或共享课次可查看详情，编辑入口受限。原有回归验证工作区、任务状态及截止筛选保留，工作时段详情返回后的非零滚动位置误差不超过 1 像素。链接／文本资料继续按原记录打开。 |
| 空态及故障恢复 | 新工作区显示空态。仅在该用例的临时数据库中将事件表暂时改名，界面显示「读取概览失败，请重试」。恢复表名并写入测试事件后，点击「重试概览」读回真实记录，错误提示消失。 |

首次在 `ebab475c` 上运行完整桌面套件时，66 项中有 3 项在等待界面就绪时超过既有 5 秒时限，分别为移动／取消后重开、归档课次详情、课程与项目管理。按测试类隔离 JVM 后，工作区管理测试仍遇到相同的就绪时限。最终测试在进入界面前读取并断言新 Room 库为空，保留界面时限和所有交互断言。每个桌面测试类使用独立 JVM。

首次集成在确认取消后出现导航与 Compose 渲染互等。线程转储将问题定位到写入回调触发返回导航。修复后单独复跑了跨周取消、移动后重开以及 Room 读取失败重试三项，全部通过。

| 操作前的工作区 | 重开后目标工作区 | 分屏日历的所选课次 |
| --- | --- | --- |
| ![示例课程中的当周研讨](screenshots/workspace-recurring/week.png) | ![示例项目中的本次联合研讨](screenshots/workspace-recurring/moved-after-reopen.png) | ![分屏日历所选例外课次与详情入口](screenshots/workspace-recurring/calendar-drawer.png) |

以上截图取自 Windows Compose 界面测试。测试机当地为 12 月 11 日晚，上海已是 12 月 12 日，截图日期按应用使用的上海时区显示。另用 `:desktopApp:seedCalendarShowcase` 向全新的隔离库写入仓库示例数据，执行 `:desktopApp:run` 启动了原生 KaiXu 窗口。窗口操作工具要求 Node ≥22.22.0，本机提供 22.17.1，原生窗口逐步点击及完整进程重启的目视核验范围列在下文。Room 关闭重开与 UI 回归的结果见上表。

独立测试可在新的 PowerShell 会话中准备示例。首次使用下列命令。重启沿用同一 `LOCALAPPDATA`，只运行 `:desktopApp:run`。

```powershell
$env:LOCALAPPDATA = Join-Path $env:TEMP ("KaiXu-25-" + [guid]::NewGuid())
$db = Join-Path $env:LOCALAPPDATA 'KaiXu/local/kaixu.db'
.\gradlew.bat -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" `
  "-PpreviewDatabase=$db" :desktopApp:seedCalendarShowcase :desktopApp:run
```

### 协调人交接与原生窗口复验

1. 用新建的隔离 Room 库准备两个工作区 A、B，以及两条从上周开始的每周事件。在 A 的概览核对从上海今天零点起、到七天后零点前的课次，再从分屏日历选同一课次，核对两个入口的日期、说明与提醒。
2. 对第一条选择「仅本次」并改名移至 B，对第二条仅取消本次。退出进程、以同一隔离库重启，检查 A、B、当周日历和下一周的原课程。
3. 在归档工作区、已归档的原序列和本人工作区内的共享课次上复核可读、不可写。选两个任务筛选条件，滚动后打开任务或工作时段详情并返回，复核工作区、筛选和列表位置。用分屏的上周／下周和「今天」检查日期跳转。
4. 用空工作区和验证用临时库复核空态、读取失败提示与「重试概览」。

项目负责人已授权协调人核对最终 SHA、测试结论和证据后合并。#11 阶段 A 的启动时间为本 PR 合入后。

## 2026-11 历史验证

关联 #10。工作区概览曾直接显示重复序列的首条记录，无法展示当前周的课次。此修复复用日程模块的重复规则展开，显示近七个自然日的课次；一次性事件仍沿用原有列表范围。已取消的课次不显示，改动工作区的课次归入其最终工作区。点击课次使用原序列及所选日期进入现有编辑器。

新增自动化用例设计覆盖工作区与本人隔离、原始日期和近期课次不同、取消例外、课次跨工作区和时间窗口移动、跨午夜及编辑器保留课次日期和提醒。针对单次持续时间超过展开器限制的事件，按序列和自然日分段展开，并补充跨分段、近期课次和其他序列不受影响的测试；超长连续重复事件仍可能产生大量合法结果，存在性能风险。重复事件的账号同步仍由 #11 跟踪。

2026-11-16：提交 `0fea7c8` 的 GitHub Actions [push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/43875760977) 与 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/43875771244) 均通过共享 JVM 和桌面自动化测试，运行环境为 Linux 和 JBR 21。后续更新以最新提交的 CI 为准。

同日使用该提交在 Windows、JBR 21.0.9 上运行桌面程序，使用隔离的本地测试数据库建立工作区 A、B 和两条每周一重复的测试事件。工作区 A 的概览正确显示 11 月 16 日课次，点击后编辑器显示本次日期；仅修改第一条的本次标题及归属后，课次从 A 移到 B；仅取消第二条的本次后，A 的概览和当日日程不再显示该课次。正常退出并重启后，两个工作区、修改后的标题和 B 的归属以及取消结果均保留；11 月 23 日的两条原始课次仍在。实测覆盖上述普通每周事件场景，资料模块责任边界确认与非作者审核仍待完成。

此前本地离线构建缺少 Kotlin Multiplatform 2.2.20 插件依赖，联网构建因电脑内存不足而停止。首次 GitHub Actions 的共享测试 124 项中 5 项失败：4 项旧测试替身已调整，另 1 项原有日程测试曾报数据库锁，后续两轮未复现，原因未确定。第二轮共享测试通过；桌面测试 25 项中 1 项因新测试误用文本匹配断言失败，后已修正，保存后核对提醒的验证仍保留。
