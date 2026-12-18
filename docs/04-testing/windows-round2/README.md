# Windows 第二轮实盘反馈复验

> [#115 下线说明](../115-windows-retire-qq/README.md)已取代下文的 QQ 接入与接收流程。本文保留当时的验证结果，当前 Windows 只支持连接 Canvas 和微信。

2026-12-16 · CNnx686 · [K12 来源](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7793235214) · [K11 资料](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7793236226) · [K10 固定事件](https://github.com/CAPTCHA-Ma/KaiXu/issues/79#issuecomment-7793237423) · 三项均未设 GitHub Milestone

## 复验范围

从 [master b33321b](https://github.com/CAPTCHA-Ma/KaiXu/commit/b33321b9479cb844b2c73882727f52b868304384) 建分支。来源与资料的合成用例按[固定契约 26ed2bc](https://github.com/CAPTCHA-Ma/KaiXu/commit/26ed2bc84965afe66bd482daee098fb21df5924b) 构造合成响应。来源专项使用临时数据目录、随机账号和动态回环端口。资料双实例测试使用下文标注的临时 API。读写均在测试进程可控范围内，未连接已有桥接、真实账号或生产服务。固定契约提交只用于核对字段和状态码。

| 版本 | 复验边界 |
| --- | --- |
| [桌面来源与写入 a818ede](https://github.com/CAPTCHA-Ma/KaiXu/commit/a818edee217f87d036eed44f80f9ed01fcb8344b) | Windows JDK 21 编译，JBR 21.0.9 写入 3 项通过。来源与写入专项合计 36 通过、2 跳过、0 失败，含前述 3 项。未开启双目录测试服务和独立桥接。另有[分支推送检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49966798042)。 |
| [综合代码 aa63936](https://github.com/CAPTCHA-Ma/KaiXu/commit/aa639369619606c93ed7d0bca8c1cb595ce9112d) | 在来源实现上通过 `cherry-pick -x` 纳入 `d68cdd68b5edcadb0b9caa7625d2b771309d362f` 的资料与日程代码及测试。 |
| [同步主线 f7f21d2](https://github.com/CAPTCHA-Ma/KaiXu/commit/f7f21d27e09c5b56968ffe1565700e216a716c6f) | 更新至 [master a970b48](https://github.com/CAPTCHA-Ma/KaiXu/commit/a970b4899f5b2c601da89a36d586bc3670a301cc)，仅新增 Android 与文档，核对桌面和共享模块与 aa63936 无差异。 |
| [后端 PR #97](https://github.com/CAPTCHA-Ma/KaiXu/pull/97) | 对照[实现 5e52d00](https://github.com/CAPTCHA-Ma/KaiXu/commit/5e52d002eaf04bb8c8f5ece740c6762cc0f5213a)核对删除、历史候选、群搜索及版本响应。来源测试使用桌面侧替身，没有向该后端的真实部署发送请求。校对时 PR 最新提交为 [9f08b78](https://github.com/CAPTCHA-Ma/KaiXu/commit/9f08b78d465707c46f5bac7f342b7235ed556e4a)。 |

## 写请求

[连接决策](../../adr/ADR-081B-windows-writes.md) · [写请求回环](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/DesktopWriteHttpTest.kt) · [获取状态对账](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceRetrievalHttpTest.kt)

Windows JBR 21.0.9 独立套接字探针在读取请求后模拟直接关闭、TCP 重置、状态行中断、状态行中断并重置、已收响应头后正文中断。前两种异常链分别含 EOFException 和 SocketException，两者均报告 `HTTP/1.1 header parser received no bytes`。部分状态行报告 `STATUS_LINE`，部分正文报告实际已读字节数。该探针验证客户端可识别的异常边界，无法确认现场故障原因。

| 场景 | 复核要点 |
| --- | --- |
| 短保活 | GET 连续读取复用连接。等待服务端 500 ms 空闲关闭后，分别更新 Canvas 令牌、导入微信候选、首次生成邀请、删除来源。再在读取连接仍可用时删除另一来源，检查写入均使用新连接、HTTP/1.1 和原认证。 |
| 已受理后丢回执 | 按键记录已受理请求，再关闭或重置连接。每种故障分别执行创建邀请、入箱、资料更新和撤销邀请，核对两次请求的键、方法、路径、正文、认证一致。邀请重放只返回元信息。第二次仍断开时停止。 |
| 禁止传输重试 | 无键、空白或非 UUID 键、不支持回执的端点、收到半行状态、收到部分正文、显式 409、307 和取消各检查请求次数。来源删除只认 204。无键获取沿用状态与候选对账，保留明确授权、暂停、限流和网关超时提示。 |

## 来源管理

- 通过正常侧栏打开合成课程。首次在详情取消，第二次拒绝删除，仍可查看候选。进入编辑页确认，检查 DELETE 无正文、无幂等键。收到 204 后刷新目录，另一来源不会自动选中。另用不可取消的挂起回包检查切换账号、取消预览和重复点击。
- 打开「全部候选」，不传来源筛选。原记录的 `sourceId` 为 JSON null，仍能翻页、查看详情和原文。按来源筛选时继续校验来源 ID。客户端没有发送删除候选或任务的请求，数据库外键和正式任务保留由后端单独验证。
- 微信、QQ 使用独立本机请求。检查群名和 ID、空条件、大小写、续页游标、旧版拒绝或忽略 query、重选平台、失效游标和授权失败。微信成员卡片同时覆盖群名片、昵称、备注及空名片。
- 勾选后先核对再导入。回环只允许既有来源、账号、范围、消息标识、发送者、发生时间、标题和附件元信息，不接收原聊天、磁盘路径、下载地址或附件内容。

| 确认删除 | 查看断开来源的历史候选 |
| --- | --- |
| ![合成来源删除确认](confirm-delete.png) | ![历史候选仍可读取原文](history.png) |
| 群 ID 和群内名片搜索 | 仅导入已勾选的一条记录 |
| ![用 G1 搜群并用助教搜名片](group-search.png) | ![导入选中项和数据范围提示](wechat.png) |

## 固定事件和资料

并行工作树先以合成账号、临时 SQLite 和两份 Room 目录连接回环测试实例，文件选择器使用测试替身。基线后端 [b33321b](https://github.com/CAPTCHA-Ma/KaiXu/commit/b33321b9479cb844b2c73882727f52b868304384) 和新版 [77e5aa6](https://github.com/CAPTCHA-Ma/KaiXu/commit/77e5aa6a4e2fc97e568a9ad6174b0b691fa866b7) 各 12 项全部通过。第一轮已测合成链式恢复，第二轮在贡献提交 d68cdd6 中加入新版接口连续恢复的断言。以下为贡献工作树的测试截图。

- [日程侧栏和课次](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/LocalScheduleScreenTest.kt) 5 项及[课程工作区](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/WorkspaceDetailsScreenTest.kt) 1 项。覆盖保留合法范围、跨年与平闰月末、日期未填完、非重复、倒置阻止保存、仅本次改期与后续课次。2028 年 1 月 31 日开始时，早于它的截止日顺延到 2 月 29 日。手动改为 1 月 30 日出现明确错误。
- [资料传输](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/ResourceVersionsTest.kt)与[界面](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/ResourceVersionsUiTest.kt)各 3 项。旧响应缺少字段或显式 null 时不显示恢复来源。新版 v3 由 v1 恢复、v4 由 v3 恢复，按返回的版本号显示。引用保护只展示当前用户有权读取的任务名称，无可读标题时退回通用提示。

| 日期自动顺延 | 手动倒置被阻止 |
| --- | --- |
| ![闰年顺延到二月末](calendar-repeat-adjusted.png) | ![重复结束日期不能早于开始日期](calendar-repeat-invalid.png) |
| 旧后端不显示来源 | 新后端显示直接恢复来源 |
| ![旧版附件历史](history-legacy.png) | ![v4 来自 v3，v3 来自 v1](history-chain.png) |

![保护仍有关联任务的资料](protected.png)

[综合 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F81-80-79-windows-round2) 正文记录整合后的 Windows 复跑结果及最终提交的两项 CI。

## 复跑命令

在未配置现有服务、账号或桥接令牌的 PowerShell 中运行。将 JAVA_HOME 指向 JDK 21，JBR_HOME 指向 JBR 21。离线缓存未准备好时去掉 `--offline`。

```powershell
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $env:TEMP ([guid]::NewGuid())
$env:KAIXU_SCREENSHOT_DIR = Join-Path $env:TEMP ([guid]::NewGuid())
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:classes :desktopApp:test --tests '*DesktopWriteHttpTest'
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests '*Source*Test' --tests '*DesktopWriteHttpTest'
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:classes :desktopApp:test --rerun --tests '*Source*Test' --tests '*DesktopWriteHttpTest' --tests '*LocalScheduleScreenTest*' --tests '*WorkspaceDetailsScreenTest*' --tests '*ResourceVersions*Test*' --tests '*AppNavigationTest.localSpace*'
```

两轮资料复验按[双实例启动步骤](../80-desktop/README.md)从对应 SHA 导出服务并创建临时库。仅在 58280 和 58281 由测试实例独占后设置 `KAIXU_RESOURCE_TEST=1`。重复使用上述 Gradle 参数，测试选择器改为 `*ResourceVersions*Test*`、`*LocalScheduleScreenTest.drawerRepeatRange*`、`*LocalScheduleScreenTest.occurrenceRepeatRange*`、`*LocalScheduleScreenTest.drawerRuleChangeAppliesOnlyToSelectedAndFutureOccurrences`、`*LocalScheduleScreenTest.recurringOccurrenceEditsItsSelectedDateAndPreservesExceptionFields`、`*LocalScheduleScreenTest.drawerCreatesRecurringEventTaskAndSessionThroughUseCases`、`*WorkspaceDetailsScreenTest.courseRepeatRange*`。完成后停止实例。

真实环境的 Canvas、微信、QQ 仍待授权验收。这里没有验证实盘代理、上游耗时、数据库迁移或 QQ 客户端接入。请在合并前另行检查独立测试结果和最新提交的非作者批准。
