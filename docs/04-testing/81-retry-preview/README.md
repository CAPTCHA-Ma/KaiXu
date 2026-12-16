# Windows 来源再次获取与候选预览

2026-12-16 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) · CNnx686 · K12/P1，GitHub 未设 Milestone

[实盘反馈与验收条件](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7771914318) · [基线](https://github.com/CAPTCHA-Ma/KaiXu/commit/39c68e6c0424b963e9c6073f7459c9353440ba14) · [Windows 实现与测试](https://github.com/CAPTCHA-Ma/KaiXu/commit/6363cb3006462df5b81fff3e80c4c70c9e40083a) · [后端受理逻辑](https://github.com/CAPTCHA-Ma/KaiXu/blob/39c68e6c0424b963e9c6073f7459c9353440ba14/services/api/src/kaixu_api/modules/intake/router.py#L295-L339)

## 英文说明与折行参数的复测

在 [1cf87ea](https://github.com/CAPTCHA-Ma/KaiXu/commit/1cf87eabbcfba0754622f49798ff0f064846ad12) 上增加单测和正常侧栏断言，两项均失败。`PDF verifier=<br>TEST_F` 和 `PDF <b>veri</b>fier= TEST_D` 都会显示合成值。旧逻辑先去空白，英文前缀与参数名粘连，单词边界消失。随后按子节点渲染，末尾扫描又漏掉了等号后隔行或带空格的参数值。

[本次实现与测试](https://github.com/CAPTCHA-Ma/KaiXu/commit/6363cb3006462df5b81fff3e80c4c70c9e40083a)按完整解码后的可见标题决定输出。HTTP(S) 地址及双斜杠地址只取 URI 解析出的主机。只让可辨认的自然标题保留子节点样式，包括开头的讲次编号和句末问号。含赋值、相对路径、查询、片段、用户信息或不确定字符的标题统一显示「链接」。因此含特殊分隔符的普通标题也可能简化为「链接」。不读取链接目标，不增加点击动作。普通正文的解析和获取链路没有改动。

- 在下方 Windows 环境中先用 `--tests '*SourcePreviewTest.onlyUnambiguous*' --tests '*SourceSidebarTest.gatewayTimeout*'` 复现。修正后使用 `:desktopApp:test --rerun --tests '*SourcePreviewTest' --tests '*SourceRetrievalHttpTest*' --tests '*SourceSidebarTest.gatewayTimeout*'`，10 项通过。使用临时 Gradle 初始化脚本隔离偏好设置并导出测试类路径。
- 已存课程的合成 504 只发出 1 次获取。实点「查看原文」前详情 GET 为 0，依次点开折行链接、普通代码与英文前缀样本后累计 3 次。断言整段界面文本及无点击操作，第三次截图如下。
- 在工作区之外复制原复验程序，核对脚本和输入哈希一致。作者侧执行 `python labels.py`、`python probe.py SplitLabels`、`python probe.py PreviewUi`、`python probe.py Gateway`。两组界面各 4 次点击、4 次详情 GET，资源监听均为 0。原来失败的第 3 次点击只见「折行参数」和三行「链接」。标题保留粗体，泛型、比较式、制表符与换行逐字一致。10 个回环错误场景各 1 次 POST，通用 504 读到 IDLE 后待确认，读到 RUNNING 后跟踪到结束。明确的业务错误、401、409、429 仍有对应提示。上述复跑由作者执行，待原复验者独立确认。

- 本次按下方命令复跑来源专项，Windows 30 项通过，跳过独立桥接 `fixedBackendAndBridge` 1 项，含上述定向测试。共享 JVM 257 项通过。固定 API 记录 7 次获取均为 202，5 次配置 PATCH、取消、暂停、恢复均为 200，未复现此前的保存超时。回环中立即及空闲 25 秒再取累计受理 1、2、3 次，丢回执的两种状态和损坏的 202 回执各受理 1 次。测试结束后隔离服务已关闭。

![英文说明、分段参数与相对地址均隐藏，普通讲次标题和粗体保留](prefixed.png)

## PR #94 首轮独立复验后的修正

独立复验在 [5a947eb](https://github.com/CAPTCHA-Ma/KaiXu/commit/5a947ebcb2d80c1653de2762a65e67f3084e8d08) 发现折行链接仍显示部分查询值、普通代码丢字，另有通用 HTTP 504 被误报为已失败的情况。复用合成输入新增测试，原实现在 5 项定向测试中有 3 项失败。[本轮修正和回归](https://github.com/CAPTCHA-Ma/KaiXu/commit/78710d56e3dd8515e39607d5d41113497b29cac1) 不改传输协议、后端或重试次数。

| 场景 | Windows 回归 |
| --- | --- |
| 锚文本内有换行 | 在渲染子节点前读取整段已解码标题。分别插入 `<br>`、源码折行、空白实体和强调标签，4 个地址只显示 `school.invalid`。非法地址显示「链接」。正常标题保留编号、问号和粗体。原文不提供跳转动作，解析器不加载网络资源。 |
| 泛型与比较式 | 已知标签的结构用于识别 HTML。单独出现在表达式里的尖括号不再触发解析。核对完整三行原文、嵌套泛型、缩进、空行及比较符。混合歧义文本仍依赖启发式识别，接口没有格式字段。 |
| 504，无明确业务错误码 | `HTTP_ERROR` 后读到 IDLE 时保留「获取结果待确认」，提示核对状态与候选。网关 HTML 回包后读到 RUNNING 时继续跟踪至 IDLE。两例各 1 次 POST，状态 GET 分别 1、2 次。 |
| 504，含已知业务错误码 | `SOURCE_UNAVAILABLE` 保留来源暂时无法连接的提示，POST 和状态 GET 各 1 次。401、409、429 提示继续覆盖。以上 504 来自回环端点，未实测生产代理。 |

首轮正常入口使用临时账号，从 DesktopApp 侧栏进入已存课程 1、8。获取一次，收到合成 504 后读取状态和候选。点击「查看原文」前详情 GET 为 0，两次点击后恰为 2。测试比对 Compose 实际语义并断言原文不可点击，截图均为合成内容。

![折行链接只显示主机，网关超时待核对](wrapped.png)

![普通代码保留尖括号、换行和缩进](literal.png)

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

[回环测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/78710d56e3dd8515e39607d5d41113497b29cac1/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceRetrievalHttpTest.kt) 使用动态本机端口，连接读超时 500 毫秒。每轮状态由合成 HTTP 端点返回。

| 场景 | 受理数 | 状态 GET | 结果 |
| --- | ---: | ---: | --- |
| 首轮、立即再取、空闲 25 秒再取（累计） | 1 / 2 / 3 | 1 / 2 / 3 | POST 均 202，交接断开 0，候选 GET 2 / 3 / 4。保存的课程 8 不变。 |
| 已受理后断开，任务仍在运行 | 1 | 2 | 先读到 RUNNING，继续跟到 IDLE。 |
| 已受理后断开，任务刚结束 | 1 | 1 | 未自动重发，提示核对。 |
| 已受理，202 JSON 损坏 | 1 | 1 | 未自动重发，提示核对。 |
| 来源认证失败、暂停、限流 | 0 | 各 1 | 401、409、429 各只提交一次，保留授权、暂停和频率提示。 |

[时钟与切换测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/78710d56e3dd8515e39607d5d41113497b29cac1/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceRepositoryTest.kt) 使用 Kotlin TestTimeSource。提交等待 4 秒，再推进 25 秒，失败停在 29 秒。重试归零，取消停在 2 秒，切源清空。运行中的来源重新进入时标注本次查看已用时。接口不提供起始时刻和百分比。

## 侧栏与截图

[侧栏测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/78710d56e3dd8515e39607d5d41113497b29cac1/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceSidebarTest.kt) 通过 DesktopApp 登录隔离账号，进入来源管理，确认已保存课程 1、8，重复获取后点击「第八周实验安排」的「查看原文」。检查 Compose 语义文本和样式，页面含说明文档与脱敏域名，不含原始标签、verifier 或样例密值。

![获取进行中与本机耗时](retrieving.png)

![合成候选原文](original.png)

仅桌面模块引入 jsoup 1.21.2，使用字符串解析器和 Compose AnnotatedString。忽略脚本、样式表、活动内容和图片，链接不提供点击动作，URL 只显示主机或「链接」。缩进上限四级，遍历最多 64 层。不提供源码切换。普通文本保留换行。测试包括畸形标签、实体、远程图片、脚本、分段 URL 标签、凭据、查询、片段、嵌套列表和预格式文本。

## Windows 复验

- 首轮独立复验后先在修正前用 `:desktopApp:test --rerun --tests '*SourcePreviewTest' --tests '*SourceRetrievalHttpTest.gatewayTimeout*'` 复现三项差异。修正后运行 `:desktopApp:test --rerun --tests '*SourcePreviewTest' --tests '*SourceRetrievalHttpTest*' --tests '*SourceSidebarTest.gatewayTimeout*'`，9 项通过。后续补测代码注释、同名类型与自然标题，一并纳入下方来源专项。
- 复验后第一次固定 API 联调共 30 项，28 通过、1 跳过、1 超时。测试来源从 `unavailable` 切换回 `updated` 时，`SourceLiveTest.kt:165` 等待保存结果超时。日志中前 6 次获取均返回 202，未见本次配置 PATCH，随后状态和候选 GET 均为 200。没有捕获客户端底层异常，原因未确认，未对配置写入增加重发。
- 相同代码、1 秒 keep-alive 和相同命令新建临时库复跑，Windows 共享 JVM 257 项通过，桌面专项 29 项通过、1 项跳过、0 失败。独立桥接 `fixedBackendAndBridge` 未启用，未连接既有服务。58181 隔离 API 实际接收 7 次 `:retrieve`，均返回 202。取消、暂停和恢复各返回 200。动态端口另测空闲 25 秒后再次获取。
- 完整桌面与共享 JVM 的双 CI、固定提交及最新结果见 [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94)。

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
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests '*Source*Test' --tests '*AppNavigationTest.localSpace*' :shared:jvmTest --rerun
```

全量回归在未启用上述 API 和联调开关的新终端中执行。

```powershell
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $env:TEMP ([guid]::NewGuid())
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :shared:jvmTest --rerun :desktopApp:test --rerun
```

固定 API 的测试来源使用临时 SQLite，验证连续获取同版候选 ID 不变、版本变化、取消、暂停恢复、认证失败及重试。未使用 Redis 限流实库。生产网络、代理、真实 Canvas 计时、后端并发和微信导入均未实测。#81 保持开放，等待独立复核。
