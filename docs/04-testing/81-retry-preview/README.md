# Windows 来源再次获取与候选预览

2026-12-16 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) · CNnx686 · K12/P1，GitHub 未设 Milestone

[实盘反馈与验收条件](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7771914318) · [基线](https://github.com/CAPTCHA-Ma/KaiXu/commit/39c68e6c0424b963e9c6073f7459c9353440ba14) · [Windows 实现与测试](https://github.com/CAPTCHA-Ma/KaiXu/commit/74d7ad2cba620dd7a8c7c62406d018cd4ee7e348) · [后端受理逻辑](https://github.com/CAPTCHA-Ma/KaiXu/blob/39c68e6c0424b963e9c6073f7459c9353440ba14/services/api/src/kaixu_api/modules/intake/router.py#L295-L339)

## 能复现的故障与证据边界

Windows、JBR 21.0.9。所有账号、凭据、候选和文件均为合成数据，测试不连接真实 Canvas。Issue 中的同济五项验收由产品方记录。此次没有读取其令牌、私有正文或真实故障现场的异常栈。

| 检查 | 观察 |
| --- | --- |
| 旧代码，正常 ViewModel → Repository → DesktopSession → DesktopApi | 回环端点允许首轮提交，在复用连接的第二次 POST 到达业务处理前断开。首次受理 1、状态 1、候选 2（含初始查询）。第二次累计受理仍为 1，断开 1、状态 2、候选 3，界面提示「无法完成操作，请检查连接并刷新后重试」。 |
| JBR 独立对照 | 一次性本地 Java 探针以同一 HTTP/1.1 客户端 GET 预热，回环套接字保持 40 秒读超时。等 25 秒后提交无正文 POST，端点读取旧连接上的请求头后立即关连接，不进入业务处理。异常链为 `IOException: HTTP/1.1 header parser received no bytes`、`EOFException: EOF reached while reading`。后续 GET status / candidates 复用第二条连接，均为 200。 |
| 正常关闭与连接交接 | 仅超过 keep-alive 时间不足以证明故障。受控断开能复现同样症状，不能确认生产故障由同一原因引起。旧版 catch 在多类异常后都会补查，单看两次 GET 无法区分断开、前置校验和坏回包。 |
| 启动、收尾与迟到 | 终态先解锁，候选刷新独立。前一轮预览仍挂起时能立即再取，等待受理时连点只提交一次。提交及后续轮询由同一协程持有，避免同步返回时外层赋值覆盖新轮询句柄。人为让轮询忽略取消后迟到，切源、取消和失效挂载都未被覆盖。未证实实盘存在启动标志卡死或轮询竞态。 |
| 前置校验与解码 | 已存课程和测试来源均可正常启动，暂停和范围限制沿用仓储检查。主动构造缺 jobId 与损坏 JSON 会走结果待确认。实盘没有捕获到 require 或 JSON 解码异常。 |

## 恢复边界与回环结果

仅 `POST /sources/{id}:retrieve` 使用一次性 HTTP 客户端，保留原来的地址限制、超时与禁止重定向设置。其余请求沿用共享连接池。拒绝建连或建连超时提示未发出。EOF、读取超时、回执不完整时读状态，RUNNING 则继续跟踪，终态提示核对并刷新候选。不会根据 GET 推断需要补发。服务端没有该操作的幂等回执，先按每分钟 5 次限流，仅未满 5 分钟的活动任务会复用 jobId。终态重发可能另建任务。

[回环测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/74d7ad2cba620dd7a8c7c62406d018cd4ee7e348/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceRetrievalHttpTest.kt) 使用动态本机端口，连接读超时 500 毫秒。每轮状态由合成 HTTP 端点返回。

| 场景 | 受理数 | 状态 GET | 结果 |
| --- | ---: | ---: | --- |
| 首轮、立即再取、空闲 25 秒再取（累计） | 1 / 2 / 3 | 1 / 2 / 3 | POST 均 202，交接断开 0，候选 GET 2 / 3 / 4。保存的课程 8 不变。 |
| 已受理后断开，任务仍在运行 | 1 | 2 | 先读到 RUNNING，继续跟到 IDLE。 |
| 已受理后断开，任务刚结束 | 1 | 1 | 未自动重发，提示核对。 |
| 已受理，202 JSON 损坏 | 1 | 1 | 未自动重发，提示核对。 |
| 来源认证失败、暂停、限流 | 0 | 各 1 | 401、409、429 各只提交一次，保留授权、暂停和频率提示。 |

[时钟与切换测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/74d7ad2cba620dd7a8c7c62406d018cd4ee7e348/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceRepositoryTest.kt) 使用 Kotlin TestTimeSource。提交等待 4 秒，再推进 25 秒，失败停在 29 秒。重试归零，取消停在 2 秒，切源清空。运行中的来源重新进入时标注本次查看已用时。接口不提供起始时刻和百分比。

## 侧栏与截图

[侧栏测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/74d7ad2cba620dd7a8c7c62406d018cd4ee7e348/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceSidebarTest.kt) 通过 DesktopApp 登录隔离账号，进入来源管理，确认已保存课程 1、8，重复获取后点击「第八周实验安排」的「查看原文」。检查 Compose 语义文本和样式，页面含说明文档与脱敏域名，不含原始标签、verifier 或样例密值。

![获取进行中与本机耗时](retrieving.png)

![合成候选原文](original.png)

仅桌面模块引入 jsoup 1.21.2，使用字符串解析器和 Compose AnnotatedString。忽略脚本、样式表、活动内容和图片，链接不提供点击动作，URL 只显示主机或「链接」。缩进上限四级，遍历最多 64 层。不提供源码切换。普通文本保留换行。测试包括畸形标签、实体、远程图片、脚本、分段 URL 标签、凭据、查询、片段、嵌套列表和预格式文本。

## Windows 复验

- 第一轮来源专项启用固定 API，25 项中 24 项通过。阶段二 `fixedBackendAndBridge` 需要 17881 端口，当时已被占用，未连接该服务或读取既有配置。脚本生成的 58181 隔离 API 实际接收 7 次 `:retrieve`，均返回 202。取消、暂停和恢复各返回 200。模拟场景不启用 Redis。
- 增补预格式文本和 HTTP 401、409、429 回归后的复验数量、完整桌面与共享 JVM 数量以及最终 CI 见 [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94)。

从仓库根目录执行，设置 JAVA_HOME 指向 JDK 21、JBR_HOME 指向 JBR 21。首次解析依赖时去掉 `--offline`。仅使用空闲的 58181 端口，服务与客户端在两个 PowerShell 窗口中运行。

```powershell
$serve = (Resolve-Path docs/04-testing/81-desktop/serve.py).Path
$tmp = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))).FullName
git archive --format=zip --output="$tmp/api.zip" 39c68e6c0424b963e9c6073f7459c9353440ba14 services/api contracts/examples/81-local-bridge.json
python -m zipfile -e "$tmp/api.zip" "$tmp/fixed"
Set-Location "$tmp/fixed/services/api"
uv sync --locked --offline
$env:KAIXU_TEST_SOURCE_ENABLED = 'true'
.\.venv\Scripts\python.exe $serve
```

实跑用临时 Python 包装器先绑定 127.0.0.1:58181，将上述脚本的 Uvicorn keep-alive 设为 1 秒，启动成功后才执行下列专项并在退出时关闭服务。手动启动脚本时使用默认 keep-alive。动态端口的断连测试独立于此服务。

```powershell
$env:KAIXU_TEST_SOURCE_ENABLED = 'true'
$env:KAIXU_API_URL = 'http://127.0.0.1:58181/api/v1'
$env:KAIXU_SOURCE_EVIDENCE = Join-Path $env:TEMP ([guid]::NewGuid())
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $env:TEMP ([guid]::NewGuid())
$env:KAIXU_TEST_IDLE_MS = '25000'
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests '*Source*Test' --tests '*AppNavigationTest.localSpace*'
```

全量回归在未启用上述 API 和联调开关的新终端中执行。

```powershell
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $env:TEMP ([guid]::NewGuid())
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :shared:jvmTest --rerun :desktopApp:test --rerun
```

固定 API 的测试来源使用临时 SQLite，验证连续获取同版候选 ID 不变、版本变化、取消、暂停恢复、认证失败及重试。未使用 Redis 限流实库。生产网络、代理、真实 Canvas 计时、后端并发和微信导入均未实测。#81 保持开放，等待独立复核。
