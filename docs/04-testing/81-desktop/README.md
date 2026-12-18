# #81 Windows 来源管理联调

> [#115 下线说明](../115-windows-retire-qq/README.md)已取代下文的 QQ 接入与接收流程。本文保留当时的验证结果，当前 Windows 只支持连接 Canvas 和微信。

2026-12-16 · K12/P1 · [产品规则](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7762354249) · [已合入的来源契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/91b0aa112e831ce89b2b3a095aaa5fefb6d1d7cf/services/api/src/kaixu_api/modules/intake/README.md) · [后端 PR #84](https://github.com/CAPTCHA-Ma/KaiXu/pull/84)

[#84](https://github.com/CAPTCHA-Ma/KaiXu/pull/84) 已合入 `master`。本次从合并提交 [91b0aa1](https://github.com/CAPTCHA-Ma/KaiXu/commit/91b0aa112e831ce89b2b3a095aaa5fefb6d1d7cf) 导出服务端，`services/api` 与后端提交 `b584ef4` 的 Git 目录哈希相同。同步主线时只有 AI 台账冲突，已保留 #84、#87 两行。客户端与前次提交 `0085023` 一致，没有 Room 变动或迁移。K06 继续负责确认、变更审阅和入库，尚未验收该链路。

相较首轮 `a4ebdec`，主线新增 Canvas 和 QQ 专用适配器地址，收紧发生时刻与日期校验，将取消时的并发版本冲突也映射为 409 JOB_CHANGED。客户端沿用当前任务 ID 与状态刷新逻辑。隔离服务同时清空通用、Canvas 和 QQ 地址。

## 真实来源边界

核对 [Issue 讨论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) 与[后端逐源记录](https://github.com/CAPTCHA-Ma/KaiXu/blob/b584ef43721dad94cfe4402a564cc9fb13c522b7/docs/04-testing/81-intake-adapters.md)。三个来源均无获批环境，未向真实平台发送请求，没有真实样例、暂停、恢复、取消或重试验收结论。

| 来源 | Windows 配置 | 解除阻塞所需 |
| --- | --- | --- |
| Canvas | 外部账号与 `scope.courseIds` | **阻塞**。缺获准的学校测试站点、OAuth 应用与用户授权、可读课程和作业、测验、公告样例。需要核对只读范围和实际返回字段。 |
| 微信 | 外部账号与 `scope.groupIds`，待网关确认范围语义 | **阻塞**。未确认能读取目标个人微信群通知的授权接口，缺获准群组、参与者同意与受控测试网关。不能将登录权限当作群消息权限。 |
| QQ | 外部账号与 `scope.groupIds` | **阻塞**。缺获准机器人、测试群、消息事件订阅及验签并校验群权限的 HTTPS 网关。群公告历史获取能力未核验。 |

客户端不接收来源凭据或上游地址。改配置只发送显示名与范围。第三方授权和网关由获准渠道处理，现有 API 地址限制及服务端生产 HTTPS 限制保留。服务端保存连接成功只说明配置已登记，需以实际获取结果判断渠道是否可用。认证失败需重新授权，来源不可用可稍后重试，未配置需管理员开通，功能受限时禁止继续获取。

## Windows 复验结果

Windows，JBR 21.0.9，Python 3.13.5，使用 [PR #87](https://github.com/CAPTCHA-Ma/KaiXu/pull/87) 的桌面入口与固定服务端。应用通过正常登录建立两次独立会话，同一合成账号挂载在两个不同的临时 Room 目录。仅测试账号操作启用模拟服务。

| 操作与检查 | 结果 |
| --- | --- |
| 下方 Windows Gradle 命令 | 8/8 通过。包含 6 项请求和状态测试、1 项本机空间导航测试与 1 项独立 API 联调。 |
| 目录 A 新建模拟来源、获取、重抓、切换情景 | [原文及附件](preview.png)。按返回的键、ID 和版本断言同版去重、变更保留历史。 |
| slow 取消、暂停、恢复 | [已暂停](paused.png)。获取按钮禁用，恢复后未自动获取。等待 5.5 秒后确认旧任务没有覆盖时间或候选。 |
| unauthorized、unavailable、改回 updated 后重试 | [连接失败](unavailable.png)。失权提示重新授权，连接异常提示稍后重试。失败保留上次成功时间，重试成功后时间前移。 |
| 目录 B 从正常导航查看新旧候选，然后退出 | [版本对照](versions.png)。两个目录数据一致。退出后旧仓储失效，界面返回登录引导。 |
| 主线服务端 `.\.venv\Scripts\python.exe -m pytest -q tests/test_intake.py tests/test_intake_adapters.py tests/test_online.py` | 26 项通过，含测试来源禁用、渠道受限、并发取消及模拟适配器回归。 |
| [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/pull/87/checks) | 按当前提交核对推送和 PR 两项 CI。CI 未启用隔离 API，双目录联调单独在 Windows 运行。 |

四张截图由同步主线后的 Windows 专项生成，只含模拟数据。来源键来自随机合成账号，不含真实平台记录或身份凭据。最终提交的复跑命令、结果和固定检查链接见 [PR #87](https://github.com/CAPTCHA-Ma/KaiXu/pull/87)。

## 可复验步骤

使用 Windows、JBR 21、Python 3.13 与 uv。仅在隔离环境执行。将后端固定提交导出到**全新**临时目录，客户端留在本工作区。服务脚本仅绑定回环地址，创建临时 SQLite，关闭访问日志，清空真实适配器地址。两个终端分别执行。

```powershell
# 在前端仓库根目录运行
$serve = (Resolve-Path 'docs/04-testing/81-desktop/serve.py').Path
$tmp = New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))
git archive --format=zip --output="$tmp/api.zip" 91b0aa112e831ce89b2b3a095aaa5fefb6d1d7cf services/api
python -m zipfile -e "$tmp/api.zip" "$tmp/fixed"
Set-Location "$tmp/fixed/services/api"
uv sync --locked
$env:KAIXU_TEST_SOURCE_ENABLED = 'true'
.\.venv\Scripts\python.exe $serve
```

```powershell
# JBR_HOME 指向本机的 JBR 21
$env:KAIXU_API_URL = 'http://127.0.0.1:58181/api/v1'
$env:KAIXU_TEST_SOURCE_ENABLED = 'true'
$env:KAIXU_SOURCE_EVIDENCE = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))).FullName
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests '*Source*Test' --tests '*AppNavigationTest.localSpace*'
```

本次 Gradle 使用已缓存依赖，首次装机时去掉 `--offline`。追加 `:shared:jvmTest --rerun` 可同时重跑共享测试。退出时关闭测试进程并清除本终端的三个临时环境变量。日常回归不启用联调。手工复核时从侧栏进入「来源管理」，本机空间可转到设置登录。在线后选择「连接来源 → 模拟 Canvas」，使用固定账号 `kaixu-test:demo`。仅显式开关与回环地址同时满足时才开放测试操作。切换场景需先保存配置，再手动获取。

## 固定后端实际 HTTP 核对

本机临时脚本使用随机合成账号，通过真实 HTTP 请求断言以下结果。没有记录用户 ID、任务 ID、令牌、密钥或原始响应。未发现与固定 README 冲突的请求或响应。

| 场景 | 实测结果 |
| --- | --- |
| 创建与获取 | POST /sources 返回 201，sourceId 与 id 一致。POST :retrieve 返回 202、RUNNING 及 jobId。GET /status 确认完成。 |
| ok × 2、updated | 同版重抓沿用候选 ID，版本 2 生成新 ID，sourceRecordKey 相同。旧版 SUPERSEDED。按来源和 limit=1 翻页可回到旧版。 |
| 预览 | 列表无原文，详情含原文、发生时刻 +08:00、附件 123 字节。isTest 为真。candidateId/id、candidateVersion/version 一致。仅日期与时间未知另由单测覆盖，不借用入箱时间和截止时间。 |
| slow | 取消返回匹配的 cancelledJobId。使用旧 jobId 取消新任务收到 409 JOB_CHANGED，新任务仍在。暂停期间获取返回 409 SOURCE_PAUSED。恢复后等待 5.5 秒仍空闲，上次成功时间和候选未变。 |
| unauthorized、unavailable | status 为 ERROR，错误分别为 SOURCE_AUTH_FAILED、SOURCE_UNAVAILABLE，均可重试且保留成功时间。改回 updated 重试后时间更新。 |

模拟来源不使用凭据，因此无法据此证明真实凭据留存。客户端取消仅传当前 jobId，未调用撤权。运行环境未启用 Redis，未实测每分钟限流。
