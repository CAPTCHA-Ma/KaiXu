# #81 Windows 来源管理联调

2026-12-16 · K12/P1 · [产品规则](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7762354249) · [固定后端](https://github.com/CAPTCHA-Ma/KaiXu/tree/a4ebdec2e6d50e3f7129f4e7396acb428608d908/services/api/src/kaixu_api/modules/intake) · [后端 PR #84](https://github.com/CAPTCHA-Ma/KaiXu/pull/84)

前端从 `f704f95` 分支，同步了 [#72](https://github.com/CAPTCHA-Ma/KaiXu/pull/72) 合入后的 `3cfe3da`。运行依赖 #84 提供的状态、按任务取消、来源过滤与模拟器。当前不改 Room、数据库迁移或候选确认逻辑。K06 继续负责确认、变更审阅和入库。

## 真实来源边界

核对 [Issue 讨论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) 与[后端逐源记录](https://github.com/CAPTCHA-Ma/KaiXu/blob/b584ef43721dad94cfe4402a564cc9fb13c522b7/docs/04-testing/81-intake-adapters.md)。三个来源均无获批环境，未向真实平台发送请求，没有真实样例、暂停、恢复、取消或重试验收结论。

| 来源 | Windows 配置 | 解除阻塞所需 |
| --- | --- | --- |
| Canvas | 外部账号与 `scope.courseIds` | **阻塞**。缺获准的学校测试站点、OAuth 应用与用户授权、可读课程和作业、测验、公告样例。需要核对只读范围和实际返回字段。 |
| 微信 | 外部账号与 `scope.groupIds`，待网关确认范围语义 | **阻塞**。未确认能读取目标个人微信群通知的授权接口，缺获准群组、参与者同意与受控测试网关。不能将登录权限当作群消息权限。 |
| QQ | 外部账号与 `scope.groupIds` | **阻塞**。缺获准机器人、测试群、消息事件订阅及验签并校验群权限的 HTTPS 网关。群公告历史获取能力未核验。 |

客户端不接收来源凭据或上游地址。改配置只发送显示名与范围。第三方授权和网关由获准渠道处理，现有 API 地址限制及服务端生产 HTTPS 限制保留。服务端保存连接成功只说明配置已登记，需以实际获取结果判断渠道是否可用。认证失败需重新授权，来源不可用可稍后重试，未配置需管理员开通，功能受限时禁止继续获取。

## 可复验步骤

使用 Windows、JBR 21、Python 3.13 与 uv。仅在隔离环境执行。将后端固定提交导出到**全新**临时目录，客户端留在本工作区。服务脚本仅绑定回环地址，创建临时 SQLite，关闭访问日志，清空真实适配器地址。两个终端分别执行。

```powershell
# 在前端仓库根目录运行
$serve = (Resolve-Path 'docs/04-testing/81-desktop/serve.py').Path
$tmp = New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))
git archive --format=zip --output="$tmp/api.zip" a4ebdec2e6d50e3f7129f4e7396acb428608d908 services/api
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
.\gradlew.bat "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --tests '*SourceLiveTest'
```

使用合成账号与两个独立 Windows 数据目录。退出时关闭测试进程并清除本终端的三个临时环境变量。日常回归不启用联调。手工复核时从侧栏进入「来源管理」，本机空间可转到设置登录。在线后选择「连接来源 → 模拟 Canvas」，使用固定账号 `kaixu-test:demo`。仅显式开关与回环地址同时满足时才开放测试操作。切换场景需先保存配置，再手动获取。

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
