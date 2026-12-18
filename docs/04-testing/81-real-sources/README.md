# Windows 来源管理阶段二

> [#115 下线说明](../115-windows-retire-qq/README.md)已取代下文的 QQ 接入与接收流程。本文保留当时的验证结果，当前 Windows 只支持连接 Canvas 和微信。

2026-12-16 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · CNnx686 · K12/P1，GitHub 未设 Milestone

[产品范围](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7767352303) · [五项细则](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7767561659) · [扫码决策](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7767726679) · [固定接口](https://github.com/CAPTCHA-Ma/KaiXu/blob/c69ff84eeaf7c437e06129e9398497bceb00d6b8/contracts/81-local-bridge.md) · [本机配置](https://github.com/CAPTCHA-Ma/KaiXu/blob/fb57f26537c74d11b67578ceb93100e88721e3eb/services/api/src/kaixu_api/local_bridge/README.md)

[客户端实现](https://github.com/CAPTCHA-Ma/KaiXu/commit/4c05f0524e917b1fed49f925f8ab3d6d78ee8447) 基于已含 #87、#88 的 [33b6857](https://github.com/CAPTCHA-Ma/KaiXu/commit/33b6857ecf7bb9b81fb08ed99b01704b6f690d0a)。保留资料与来源两处入口、账号挂载和候选预览。桌面不新增 Room 字段、依赖或迁移。

最终基线为 [#90 合入的 master](https://github.com/CAPTCHA-Ma/KaiXu/commit/b98495802221e3fea68c60c2c10c1ccdb18cea04)。其 `services/api` 与 `26cfc4d` 目录哈希相同。对比首版 `b86663c`，本机连接禁止上传凭据和走后台获取，分别提示 LOCAL_CREDENTIAL、LOCAL_SELECTION_REQUIRED。桥接拒绝异常游标，微信只读导出在操作中变化时拒绝旧结果，缓存文件先核验后落盘。入箱拒绝重复 JSON 字段。客户端已按本机选中范围调用，响应与字段无须调整。主线联调结果、两项 CI 和最终 SHA 见 [PR #91](https://github.com/CAPTCHA-Ma/KaiXu/pull/91)。

## 如何操作

从正常侧栏的「来源管理」进入。在线账号使用原有 KaiXu 登录会话。正式环境需连接 KaiXu HTTPS 服务。手工切换来源、切群、调整筛选或取消会丢弃过期预览。已提交的候选不会随本机取消而回滚。

| 来源 | 操作与核对点 |
| --- | --- |
| Canvas | 连接来源，填写显示名、账号和新 PAT。点击「连接并保存令牌」后可暂不选课。非空范围才可拉取。修改配置时单独更新令牌。服务端合并课程，客户端每页展示 6 门，跨页勾选或手填 1–20 个不同的正整数 ID 再保存。授权失效时更新令牌，超限时缩小范围。[分页与手填](courses.png) |
| QQ | 已下线，旧来源仅供查看或确认删除。历史候选可查看原文和附件信息。 |
| 微信 | 使用获准的本机 JSON 导出和指定缓存。就绪状态只代表导出可用。接收时可选择是否允许微信自动下载当前附件，默认关闭。[微信接收](wechat.png) |
| 群与文件 | 选择单个群，按昵称、名片、备注、账号或 ID 搜索，跨页选择 1–200 人。保存后按上海时区向前取 1–90 天，默认 7 天。消息、卡片和引用摘要只渲染为纯文本。用户在桥接中配置接收目录，桌面不传路径。桥接核验后排他创建目标文件，桌面核对 VERIFIED、文件名、字节数和 SHA-256 格式。[本地预览](files.png) |
| 同步 | 逐条勾选，标题默认“群消息”。用户核对标题、发送者和附件后再次确认。按当前来源入箱，每批最多 200 条、2 MiB。相同选择失败重试沿用 UUID，成功后新提交使用新 UUID。接口只返回候选 ID，界面“已知重复”按加载过的候选和本次打开期间已返回的 ID 计算，未加载的旧候选可能不在计数内。[候选预览](candidate.png) |

客户端不接收 Canvas 上游 URL。令牌只进单独的写请求，不进入来源草稿、剪贴板、普通 PATCH 或已保存状态。桥接仅 POST 到字面量 127.0.0.1，禁止代理与重定向。取消使用对应 requestId。桥接不带 KaiXu Bearer。入箱请求不含原文、下载链接、路径、文件内容、哈希、本机令牌或接收状态。

## 验收范围

Windows、JBR 21.0.9、Python 3.13.5。所有账号、消息、文件、凭据和截图均为合成测试数据。

- JVM 与桌面测试使用临时 Room、受控 HTTP 服务和正常侧栏。校验密码遮罩及不可复制、空列表、未授权与恢复、搜索与分页、成员及时窗、错误群/号/过期结果、取消、同名与校验失败、白名单载荷、幂等重试与去重。测试夹具检查两路请求头、请求字段、未回显凭据及无原文上传。
- [固定实现 b86663c](https://github.com/CAPTCHA-Ma/KaiXu/commit/b86663c0443c4bac04c55bb0c4edc82a56a4bf0b) 和 [#90 的 fb57f26](https://github.com/CAPTCHA-Ma/KaiXu/commit/fb57f26537c74d11b67578ceb93100e88721e3eb) 均从正常侧栏完成联调。使用真实 KaiXu API、独立 SQLite、本机桥接、合成上游与合成微信导出。后端三个专项分别通过 20 项和 26 项。服务端导出需包含契约样例，首次漏导样例导致两项测试无法启动，补齐后复跑通过。
- 最终实现 `4c05f05` 配合 `fb57f26` 复跑阶段二侧栏通过。旧网关账号曾被桥接标识规则误拒，已区分带成员范围的本机连接与旧网关，补充回归。共享 JVM 253 项通过。启用 [#87 的隔离联调](../81-desktop/README.md) 并以 `fd1ef39bb33782534b8691c40aedf70c9d95eda0` 导出首批 API 后，`:desktopApp:test --rerun --tests '*Source*Test' --tests '*AppNavigationTest.localSpace*'` 通过 15 项，跳过的阶段二侧栏由脚本单独执行。六张截图来自 Windows 回环夹具。
- Canvas 用随机值创建空范围、更新凭据、发现并选取课程，实际调用获取与状态轮询，观察测验和公告 403 降级及候选回读。QQ 与微信均回读成员、保存范围、按成员预览并经桥接接收一份缓存文件。两份内容与合成输入逐字节相同，目录无额外文件。各提交两次，每个来源只返回一个候选，发送者、群、标题与附件大小正确，上次成功时间已更新。
- **真实平台均阻塞**。未获批同济 Canvas 测试站点与账号、真实 NapCat 版本与群授权，或真实微信授权导出与文件样例。未实测扫码、远端 QQ 文件下载、微信 UIA、真实平台的暂停恢复、生产存储和 K06 确认入库。桌面不检测进程、不读取聊天库、不发消息。未使用产品 ZIP。
- 同步 #88 时，旧桌面全量进程与新编译共用构建目录，旧类丢失，测试结果文件被锁定。已停止失效的旧进程。下列命令须逐个运行，最终测试数量、CI 与提交见[本批 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F81-real-sources-desktop)。

## Windows 复验

以下命令对应阶段二历史版本。K12 第三轮已改用动态端口、0015 迁移和详情接收附件，当前分支请按[#115 复验步骤](../115-windows-retire-qq/README.md)运行 `verify.py`。要复现本节结果，请同时检出 [PR #91](https://github.com/CAPTCHA-Ma/KaiXu/pull/91) 对应的客户端与脚本。

在仓库根目录用 PowerShell 运行。先配置 JBR_HOME、JAVA_HOME 并缓存客户端 Gradle 依赖。只对全新隔离的测试环境执行，关闭既有桥接后再运行。测试脚本先绑定 127.0.0.1 的 17881 和 58182 端口，绑定失败即停止。没有真实上游回退。脚本只为测试子进程生成随机本机令牌，结束后关闭两项服务。无需提供个人凭据。

```powershell
$verify = (Resolve-Path 'docs/04-testing/81-real-sources/verify.py').Path
$tmp = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))).FullName
$backend = 'b98495802221e3fea68c60c2c10c1ccdb18cea04'
git archive --format=zip --output="$tmp/api.zip" $backend services/api contracts/examples/81-local-bridge.json
python -m zipfile -e "$tmp/api.zip" "$tmp/fixed"
Push-Location "$tmp/fixed/services/api"
uv sync --locked
.\.venv\Scripts\python.exe -m pytest -q tests/test_intake_adapters.py tests/test_local_batch.py tests/test_local_bridge.py
.\.venv\Scripts\python.exe $verify
Pop-Location
```

下列常规回归不连接固定服务。两个需显式启用的联调测试按设计跳过。阶段二联调由上方脚本单独运行，第一批隔离 API 的开关与启动方法见 [#87 记录](../81-desktop/README.md)。

```powershell
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $tmp 'evidence'
Push-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 "-PdesktopOnly=true" "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun :shared:jvmTest --rerun
Pop-Location
```
