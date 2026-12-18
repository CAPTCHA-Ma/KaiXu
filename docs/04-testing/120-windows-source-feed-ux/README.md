# Windows 来源动态实盘问题复验

2026-12-18 · 工作区来源动态迭代批次 · [#120 实盘评论](https://github.com/CAPTCHA-Ma/KaiXu/issues/120#issuecomment-7840459368) · [#121 变更确认](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [前端 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afix%2F120-121-windows-source-feed-ux)

首轮实盘基线为 `f9b57f6`。修复从 `45a4bec` 开始，验证前同步到 `4868762`。范围为 Windows 桌面客户端、测试和文档，沿用 [ADR-120](../../adr/ADR-120-workspace-source-feeds.md)。两个 Issue 仍开放。

## 用户入口和合成证据

| 入口 | 复验步骤与核对点 | 合成截图 |
| --- | --- | --- |
| 来源动态 → 绑定管理 → 添加来源 → Canvas | 选择来源后先看课程名。两页记录刻意打乱时间，排除子记录、测试来源、其他来源、其他账号和未选课程。无名称的课才按编号显示。点击刷新，核对 503 保留、成功改名、部分结果合并、再次 503 保留。 | [选课](feed-ux-courses.png) |
| 离线重进绑定页 | 重新打开账号私有缓存，断网下展示已知名称，禁止离线提交。以另一个账号尝试读取同一份缓存时不显示来源。 | [离线回读](feed-ux-offline.png) |
| 工作区 → 来源动态 → 下载到本机 | 同卡片放两个附件。点击第一个，暂停回环响应，核对仅该附件提示下载中。完成后显示保存框返回的文件名，禁止覆盖。同名冲突、保存框异常和取消均不发起文件请求。 | [下载中](feed-ux-progress.png) · [已保存](feed-ux-saved.png) |
| 下载异常 | 回环返回 503 和 SOURCE_AUTH_FAILED，卡片提示前往来源管理更新令牌。另验 404、413、429、未知 503。只展示固定文案，响应中的模拟地址、签名、错误详情与本机路径不可见。 | [授权失效](feed-ux-auth.png) |
| 来源动态 → 转为任务／转为固定事件 | 从合成微信消息生成卡片，发送人进入元信息行。两种真实表单都预填首行，未确认前本地库无新增。 | [群消息](feed-ux-message.png) · [任务](feed-ux-task.png) · [固定事件](feed-ux-event.png) |
| 来源动态 → 更新与回溯 | 明示授权只读快照和手动刷新。自动更新开启后按所选频率检测，发现变化起约 2–3 秒更新。轮询等待和网络耗时另计。 | [快照说明](feed-ux-settings.png) |

## 隔离、兼容与边界

- 选课器使用当前挂载账号的来源清单、来源 ID、外部账号与当前选课交集，只认完整的 `course:{id}`。优先本轮成功观察命中的根记录，其次按 `receivedAt` 比较存量根。相同根记录重读时保留刷新取得的新名称。上限 500 页，每页 100 条。Windows 的 `canvas-courses.dat` 在账号目录中使用 DPAPI 和原子替换，只缓存选课所需信息。用户登出后无法打开该账号的选课页。
- 下载使用原流式长度、媒体类型、20 MiB 上限、临时文件和排他发布。选择的本机文件名和出错文案不写入 FeedJournal。测试模拟不响应取消的回包，核对条目 A → B → A、工作区撤权后恢复和切号都不会恢复旧状态。
- 微信只清除最开头完整匹配的原始发送人行，覆盖 LF、CRLF、普通冒号、行中前缀、首个附件名、空消息及 UTF-16 边界。旧日志读入时把旧标题恢复为发送人，保留消息键、标记和接收摘要。同一 messageId 再次到达不重复显示。
- 保存框由替身返回临时文件、取消或抛错，断言在 Swing EDT 执行。未实际弹出 Windows 原生框，窗口层级、主窗焦点及不同文件系统需在授权环境人工复核。选课页面的分页和错误由合成仓储模拟，下载通过实际客户端和临时 HTTP 回环。截图不含真实账号或用户数据。未连接学校、现用微信桥接、运行中的微信或外部模型。
- 人工待验包括实盘课程名与令牌恢复、C2／C3、D1 多工作区已读隔离及 D2 共享隐私隔离。测试和产品非作者复核后再由有权限的审核者决定合并。

## 复跑与结果

Windows，JDK 21，JetBrains Runtime 21.0.9，Python 3.13。从仓库根目录开始，将 `JBR_HOME` 指向本机 JBR 21。第一轮专项在去掉群消息卡片重复首行前通过，42 项无失败、错误或跳过。包含 WorkspaceFeedTest 15、WorkspaceFeedUiTest 11、WorkspaceFeedReplayTest 1、CandidateFilesTest 12、CandidateFilesUiTest 3。

```powershell
$repo = (Get-Location).Path
$env:KAIXU_SCREENSHOT_DIR = Join-Path $repo 'apps/client/desktopApp/build/reports/ux'
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=1 "-Pkotlin.compiler.execution.strategy=in-process" "-Dorg.gradle.jvmargs=-Xmx1850m -XX:ActiveProcessorCount=3 -Dfile.encoding=UTF-8" --build-cache "-PjbrHome=$env:JBR_HOME" -PdesktopOnly=true :desktopApp:test --rerun --tests '*WorkspaceFeedUiTest' --tests '*WorkspaceFeedTest' --tests '*WorkspaceFeedReplayTest' --tests '*CandidateFilesTest' --tests '*CandidateFilesUiTest'
Set-Location $repo
```

[原隔离脚本](../120-windows/verify.py)按迁移 0016 构造临时 SQLite 库。初次使用 `4868762` 的服务归档，0017 重建已有的 `workspace.details` 列，脚本在启动客户端前停止。改用首轮实盘对应的 `f9b57f6` 服务和契约归档，保持当前分支的桌面代码与原脚本不变。未操作现用库，不据此判定 0017 或新版服务迁移是否通过。

```powershell
$dir = Join-Path $env:TEMP ("kaixu-ux-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $dir | Out-Null
git archive --format=zip --output="$dir/source.zip" f9b57f6bcad80dd67f8463c0cfd7e457f268bb13 services/api contracts
Expand-Archive -LiteralPath "$dir/source.zip" -DestinationPath "$dir/initial"
Set-Location "$dir/initial/services/api"
$env:UV_PROJECT_ENVIRONMENT = Join-Path $dir '.venv'
uv sync --offline --frozen --no-install-project --python 3.13
$env:PYTHONPATH = (Resolve-Path src).Path
& "$env:UV_PROJECT_ENVIRONMENT/Scripts/python.exe" -X utf8 "$repo/docs/04-testing/120-windows/verify.py"
Set-Location $repo
```

最终回放返回 `Isolated desktop / API / bridge replay passed.`，Gradle 用时 7 分钟。核对 8 份 JUnit XML 共 64 项，失败、错误、跳过均为 0。包含 WorkspaceFeedTest 15、WorkspaceFeedUiTest 11、WorkspaceFeedLiveTest 1、WorkspaceFeedReplayTest 1、ChatInboxTest 10、ChatUiTest 5、SourceDiscoveryTest 7、SourceRepositoryTest 14。两轮套件有重叠。上方截图均来自这一轮。

临时服务的候选列表返回「合成课程」，另一账号无来源。文件代理保存 4 字节合成内容并返回所选文件名。合成快照同大小、同时间戳替换能改变指纹。测试使用替身上游，未向外部服务发送这些数据。

`git diff --check origin/master...HEAD` 和 `git diff --exit-code origin/master...HEAD -- services contracts` 通过。最终 push、pull_request 两项客户端检查和独立复核记录见本页顶部的 PR。

[AI 使用报告](../../08-ai-and-contributions/120-windows-source-feed-ux.md) · [台账](../../08-ai-and-contributions/README.md)
