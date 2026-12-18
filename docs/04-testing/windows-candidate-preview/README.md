# Windows 候选预览与确认导入

> [#115 下线说明](../115-windows-retire-qq/README.md)已取代下文的 QQ 接入与接收流程。本文保留当时的验证结果，当前 Windows 只支持连接 Canvas 和微信。

2026-12-17 · CNnx686 · K12 · [#81 第三轮验收](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7796925569) · [变更 #99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)

**最终回归通过。** [PR #107](https://github.com/CAPTCHA-Ma/KaiXu/pull/107) 合入主线修复后，Windows 共享模块 265 项通过，桌面 225 项通过、4 项按环境开关跳过。隔离 API 与桥接联调单独通过。下文保留首次失败记录，文末列出修复和复跑证据。

从 [master 638c7eb](https://github.com/CAPTCHA-Ma/KaiXu/commit/638c7ebce262219ca775e69e210c1f5761857825) 建立 `feat/81-99-candidate-preview`。按 #99 指定的 K12 / #81 批次交付，未另设 GitHub Milestone。核对[固定契约 7e98a68](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/81-local-bridge.md)及[合成样例](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/examples/81-candidate-files.json)。

## 微信与 QQ

1. 从「来源管理」进入「群成员与文件」，在本机预览已保存范围内的消息。勾选后取首个非空行或首个附件名作为可编辑标题。标题上限为 120 个 UTF-16 单元，生成摘要时不切断代理对。缺少可用标题时须手动填写。
2. 每条勾选记录均可修改正文或取消「同时发送正文」。请逐条核对标题，标题也会发送。编辑只影响本次提交，不修改本机消息。清除选择或切换群、账号会丢弃对应草稿。
3. 点击「导入所选到候选箱」核对标题和实际正文。换行统一为 U+2028，按分行显示。先检查 4,000 个 Unicode 码点上限、控制字符和本机绝对路径，再处理全空白回退。去除网页链接查询与片段，含标记或疑似凭据的文本需自行删改。正文空白或关闭时省略 `content`，候选原文使用标题。
4. 「继续核对」保留草稿。只有「确认导入」调用 `:ingest`，按原顺序发送勾选项的 `messageId`、标题、可选正文、发送者、时间及附件元信息，整批带字面量 `confirmed: true`。原样重试沿用幂等键，修改选择、标题或正文后重新确认并使用新键。已提交的结果无法通过取消本机操作撤回。
5. 返回候选，点「查看详情」。微信和 QQ 的 `originalText` 作为纯文本显示，保留换行、字面量标签及实体，不创建链接或加载外部资源。Canvas 继续使用原安全富文本解析。

## 候选附件

[附件专项记录与六张截图](../81-candidate-files/README.md)来自独立工作树。综合分支在[正文提交 7233427](https://github.com/CAPTCHA-Ma/KaiXu/commit/72334275d8c742584d7eaec1c32372aef6e61288) 上以 `cherry-pick -x` 引入 `039ffcc7f48b4ead4cebccaf0b49a62930775570`，对应[集成提交 376e544](https://github.com/CAPTCHA-Ma/KaiXu/commit/376e5441e7cb104864afbe86c42b0e33a9a87050)。详情保留分来源正文显示和逐附件按钮。写入字段为 `messageId`，读取定位字段为 `sourceMessageId`。旧候选缺少定位时仍能看原文，不用散列猜测消息 ID。

Canvas 调用 KaiXu 登录会话的受控下载端点。用户选择保存路径，文件先写入同目录临时文件，核对长度且不超过 20 MiB 后以硬链接排他发布。目标已存在或磁盘不支持硬链接时提示用户更换位置，清理临时文件，不回退为覆盖。微信和 QQ 重新核对授权范围后从本机桥接接收，使用桥接的接收目录。桥接返回 `SOURCE_BLOCKED` 时提示同时检查授权与目录硬链接能力，同名文件不能据此视为校验通过。

## 合成环境与范围

Windows 11，JDK 21，JBR 21.0.9。桌面测试使用临时数据目录、动态回环端口、合成账号与消息。未接触既有桥接、真实账号、群聊、缓存文件或生产服务。未验证授权实盘、真实网络、真实平台文件及后续 K06 收件箱操作。下表使用回环替身，文末单列真实 API 和桥接搭配合成上游的测试。

| 检查 | 复核点 |
| --- | --- |
| [正文与请求](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/ConfirmedMessageTest.kt) | 首行或附件名、120 单元与 4,000 码点边界、控制符和路径、空白回退、链接、取消、修改和重试、账号挂载失效、纯文本详情 |
| [来源范围](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceDiscoveryTest.kt) | 成员和时间、200 条及 2 MiB 上限、白名单、切换账号与迟到响应 |
| [正常侧栏](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceSidebarTest.kt) 与 [HTTP 替身](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceFixture.kt) | QQ 与微信逐条确认、取消零请求、未选内容不出站、详情回读，Canvas 富文本回归 |

合成界面截图按操作顺序排列。

[逐条勾选、编辑正文](files.png) · [核对最终正文](confirm-content.png) · [详情保留换行和字面量](chat-detail.png)

## Windows 复验

在 `apps/client` 目录执行。关闭可选实盘测试开关，清除测试进程继承的 `KAIXU_*` 环境变量后，单独指定合成截图输出目录。主机使用本机 Gradle 缓存与 JBR 21.0.9。

```powershell
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path (Get-Location) 'desktopApp/build/reports/round3/combined'
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:test --tests "*ConfirmedMessageTest" --tests "*Source*Test" --tests "*DesktopWriteHttpTest" --tests "*CandidateFiles*Test"
```

- 在临时目录用 `git archive 638c7eb apps/client` 导出的独立基线执行 `SourceDiscoveryTest`、`SourcePreviewTest`、`SourceRepositoryTest`、`SourceSidebarTest`，29 项通过，1 项专用联调跳过。最初在工作区内编译时源码同时发生变化，未计入基线。
- 首次编译改动后，HTTP 测试仍使用旧的标题参数。改用明确关闭正文的草稿，保留请求体不得含原始消息的断言。基线上述四个测试类加 `DesktopWriteHttpTest`、`ConfirmedMessageTest`，首轮 37 项通过，1 项跳过。
- 复查[后端 ccda9c9 的校验规则](https://github.com/CAPTCHA-Ma/KaiXu/blob/ccda9c9709b826329022204d2a53594293cc3c02/services/api/src/kaixu_api/modules/intake/privacy.py)，追加百分号和 HTML 实体编码检查。仅解码用于检查，正常文本保持字面值。扩展测试首次执行中断，未使用上次遗留结果计数。
- 合入附件后首次执行上方命令共 58 项，55 项通过、2 项跳过。新增硬链接用例使用错误的合成认证头，未到达文件发布步骤。已让测试服务使用本轮生成的凭据构造请求，并核对失败后不存在最终文件或暂存文件。随后同步 [master a12e4d2](https://github.com/CAPTCHA-Ma/KaiXu/commit/a12e4d2d44797ea4498d10f682579121a2b62f7b)，保留 #96 在侧栏等候候选刷新完成的修复。

- 在 [4a64603](https://github.com/CAPTCHA-Ma/KaiXu/commit/4a646033d4f15673d94ab4325aebecebe5eb58c0) 上重新运行专项，58 项中 56 项通过、2 项按环境开关跳过，0 失败。通过项含正文 6 项、附件 14 项、桌面写请求 3 项和来源 33 项。`SourceLiveTest` 未启用，`SourceSidebarTest.fixedBackendAndBridge` 在下方隔离环境单独执行。
- 在 `4a64603` 上去掉上述 `--tests` 限定，执行完整 `:desktopApp:test`。229 项中 223 项通过，4 项按开关跳过（上述两项及资源版本的两个独立联调用例），2 项超时。失败为 `WorkspaceOverviewScreenTest.kt` 第 1031、1046 行的成员日历排期与只读任务私人排期用例。[#109 首次 PR 测试](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50021306006)和[分支测试](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50021293447)也出现相同超时。此时综合分支与主线的共享模块和该测试文件无差异。

## 固定后端联调

从仓库根目录执行。[后端 PR #103](https://github.com/CAPTCHA-Ma/KaiXu/pull/103) 的 [5bde2a5](https://github.com/CAPTCHA-Ma/KaiXu/commit/5bde2a5f2cfa9edbcddb80469a0b026583baf4dc) 与合入后的 [master a2dfd23](https://github.com/CAPTCHA-Ma/KaiXu/commit/a2dfd2313672b198aba169a8c76415e4a7984571) 在 `services/api` 只有排程服务与其测试两处差异。来源、桥接、迁移及 `contracts` 完全一致。主线含 #104 的登录与注册调整。

仅在临时目录解包。准备独立的 PowerShell 进程，不继承真实连接配置，配置本机 JBR 21。脚本禁用上游网络请求，采用合成 Canvas、OneBot 和微信导出。API、桥接各自绑定随机回环端口，测试进程仅调整桥接校验的预期 Host 端口，令牌随机生成。保存对话框由临时路径代替，实际写盘。每轮使用新 SQLite 数据库。0001 需要 PostgreSQL 的 `pgcrypto`，本次用模型建表并标至 `0014_attachment_restored_from`，再实际执行不改变结构的 `0015_scrub_source_content`。完整 PostgreSQL 旧库升级另见[后端记录](https://github.com/CAPTCHA-Ma/KaiXu/blob/5bde2a5f2cfa9edbcddb80469a0b026583baf4dc/docs/04-testing/81-confirmed-files.md)。

```powershell
$verify = (Resolve-Path 'docs/04-testing/81-real-sources/verify.py').Path
$env:KAIXU_ENV = 'test'
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path (Get-Location) 'apps/client/desktopApp/build/reports/round3/fixed'
$tempDir = (New-Item -ItemType Directory -Path (Join-Path $env:TEMP ([guid]::NewGuid()))).FullName
git archive --format=zip --output="$tempDir/api.zip" a2dfd2313672b198aba169a8c76415e4a7984571 services/api contracts/examples/81-local-bridge.json contracts/examples/81-candidate-files.json
python -m zipfile -e "$tempDir/api.zip" "$tempDir/fixed"
Push-Location "$tempDir/fixed/services/api"
uv sync --locked --python 3.13
.\.venv\Scripts\python.exe -m pytest -q tests/test_local_batch.py tests/test_canvas_files.py tests/test_local_bridge.py
.\.venv\Scripts\python.exe $verify
Pop-Location
```

在 `5bde2a5` 归档中执行 `test_local_batch.py`、`test_canvas_files.py` 和 `test_local_bridge.py`，共 32 项通过。QQ 测试只使用合成 OneBot 单页群历史，未排除上游短页造成的漏读，也未验证真实设备。

[桌面 0c58f69](https://github.com/CAPTCHA-Ma/KaiXu/commit/0c58f69c75d08f6b1e40d8e7975fdfc9f027533f) 配对 `5bde2a5` 运行 [verify.py](../81-real-sources/verify.py)，`SourceSidebarTest.fixedBackendAndBridge` 通过。通过桌面侧栏进入来源管理，执行以下检查。

- 微信与 QQ 各选一条带文件的合成消息，二次确认后重复导入，核对已知重复计数从 0 变为 1。回读唯一的候选，核对 U+2028、发送者、群、`sourceMessageId` 与附件大小。
- 从 Canvas 详情下载含签名查询的示例链接所指文件，校验保存内容。再次点击时保留已有文件。上游模拟器核对元数据请求携带授权，文件字节请求不携带授权。
- 从 QQ 详情接收时首次模拟接收目录不支持硬链接，核对失败提示后重试成功。微信与 QQ 均核对同名阻止和 9 字节的实际文件内容。输出目录只有两个预期文件，无残留临时文件。Canvas 另存的硬链接错误由独立测试注入。未操作原生文件选择器或真实不支持硬链接的磁盘。

合入主线后的[桌面 4a64603](https://github.com/CAPTCHA-Ma/KaiXu/commit/4a646033d4f15673d94ab4325aebecebe5eb58c0) 配对 `a2dfd23` 重新准备独立数据库和临时文件，实际执行 `0015_scrub_source_content`，上述侧栏测试 1 项通过。脚本再次确认两份接收文件内容匹配，模拟硬链接失败后未留下多余文件。

| 桌面与后端 | 脱敏界面证据 |
| --- | --- |
| `0c58f69` 与 `5bde2a5` | [QQ 接收回执](pr103-fixed-qq.png) · [微信接收回执](pr103-fixed-wechat.png) |
| `4a64603` 与 `a2dfd23` | [Canvas 保存](fixed-canvas.png) · [QQ 候选](fixed-qq.png) · [微信候选](fixed-wechat.png) |

## 综合 PR

[PR #107](https://github.com/CAPTCHA-Ma/KaiXu/pull/107) 合入 `a2dfd23` 时，在 `DesktopSession.kt` 同时保留下载接口和注册参数，AI 台账保留两条独立记录。[首次推送](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50005707980)和 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50006032398)均在共享模块 265 项中失败 1 项。报告标明 `AccountSyncTest.kt:794` 在重新打开本地库后检查编辑权限失败。[主线同次构建](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50003048231)命中同一测试。这三次 CI 均未进入桌面测试。

### 主线修复与全量复跑

在 [#109](https://github.com/CAPTCHA-Ma/KaiXu/pull/109) 合入前，用 `git merge-tree --write-tree` 组合 `c3c43b6` 与 `2cb4760`，归档其中的 `apps/client` 和 `contracts`，在独立目录启动测试。确认 #109 已合入 [master e21f4b6](https://github.com/CAPTCHA-Ma/KaiXu/commit/e21f4b673934d912d264149e4811d780a8c379c2) 后正常合入综合分支。[合入提交 d1f4fcf](https://github.com/CAPTCHA-Ma/KaiXu/commit/d1f4fcf108253be542c5e454d39e2b4e95398b2c) 的完整 Git 树与归档来源相同，均为 `cb7dbdacf39ec8827634e625b6482d18181bff18`。主线相较 `a2dfd23` 仅更新四个测试文件，API、契约和客户端运行代码无变化。

在归档的 `apps/client` 目录关闭可选联调开关，使用临时截图目录执行。

```powershell
.\gradlew.bat --offline --max-workers=1 --build-cache --continue --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test
```

Windows XML 报告显示共享模块 265/265 通过，桌面 229 项中 225 项通过、4 项按开关跳过、0 失败。原先失败的共享权限断言和两个成员排期界面用例均通过。跳过的资源版本两项及 `SourceLiveTest` 未另跑，`fixedBackendAndBridge` 已在上文两轮隔离联调执行。对应提交的 [push 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50027262454)与 [pull_request 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50027277933)均通过。
