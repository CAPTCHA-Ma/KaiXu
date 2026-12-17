# Windows 候选预览与确认导入

2026-12-17 · CNnx686 · K12 · [#81 第三轮验收](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7796925569) · [变更 #99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)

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

Windows 11，JDK 21，JBR 21.0.9。桌面测试使用临时数据目录、动态回环端口、合成账号与消息。未接触既有桥接、真实账号、群聊、缓存文件或生产服务。未验证授权实盘、真实网络、真实平台文件及后续 K06 收件箱操作。自动化结果和合成截图仅反映客户端行为。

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
