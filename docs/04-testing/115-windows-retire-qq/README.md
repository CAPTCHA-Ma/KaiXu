# Windows QQ 来源下线与历史回读

2026-12-18 · CNnx686 · K12 · [#81 决策](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7831057232) · [变更 #115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) · [Windows PR #117](https://github.com/CAPTCHA-Ma/KaiXu/pull/117)

从 [master c4a1e22](https://github.com/CAPTCHA-Ma/KaiXu/commit/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76) 建立 `feat/115-windows-retire-qq`，按 K12 批次跟踪。因账号安全和隐私风险，下线桌面 QQ 连接。保留解码、历史来源确认删除、候选只读查看和原有绑定文件格式。Room v12 未变，无新增依赖、迁移或自动清理。此前授权验证随 [PR #113](https://github.com/CAPTCHA-Ma/KaiXu/pull/113) 留档。

## 验证结果

[Windows 实现 fca1289](https://github.com/CAPTCHA-Ma/KaiXu/commit/fca1289c67fbb4404880289a3d5fb809aa4913f3) 配对[固定后端 7064f0e](https://github.com/CAPTCHA-Ma/KaiXu/commit/7064f0e5424ef0b7004daf22f4e1b2f1c3cdd208)。对照[历史响应样例](https://github.com/CAPTCHA-Ma/KaiXu/blob/7064f0e5424ef0b7004daf22f4e1b2f1c3cdd208/contracts/examples/115-retired-source.json)，通过 [DesktopApp 正常侧栏](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceSidebarTest.kt)操作，未发现字段或状态码差异。

| 入口 | 实测行为 |
| --- | --- |
| [来源管理 → 连接来源](connect.png) | 类型选择区域恰有两个按钮，Canvas 和微信。切换不触发本机请求。显式开启的隔离联调模式仍可使用模拟 Canvas。 |
| [历史来源与候选详情](fixed-detail.png) | 列表与详情标为已下线。即使服务端返回 `CONNECTED`、`hasCredential=true` 和完整文件定位信息，也只能查看、刷新候选或确认删除来源。没有配置、获取、暂停、接收或下载入口。 |
| [取消和确认删除](fixed-delete.png) | 取消时不提交。确认后只有一次 `DELETE /api/v1/sources/{id}`，返回 204。再查来源状态返回 404，按原来源筛选候选为空。 |
| [全部候选 → 查看详情](fixed-detached.png) | 删除后未过滤列表保留同一候选，原 ID 的详情仍为 `QQ`、`sourceId=null`，正文和附件元数据不变。独立 SQLite 核对来源已删、候选仍在。 |
| 旧绑定与首页 | [本地回读测试](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/ChatInboxTest.kt)覆盖与微信混用、历史日志字节不变和工作区不可用时的隔离。[界面测试](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/ChatUiTest.kt)覆盖旧绑定无请求、可解绑及首页原文和附件只读。新绑定仅支持微信。 |
| [Canvas 内嵌附件](fixed-canvas.png) | 从合成作业 HTML 中识别附件并受控另存。上游元数据请求带授权，文件字节请求不带授权，预览无签名参数。核对文件内容及同名防覆盖。 |
| 微信[筛选](group-search.png)、[核对正文](confirm-content.png)、[详情接收](fixed-wechat.png) | 按群名、ID 和名片筛选。确认前无入箱请求。重复导入同一条消息只生成一个候选，正文换行与消息定位字段回读一致。模拟硬链接失败后重试成功，同名不覆盖，目录仅留一份内容相符的 9 字节文件。 |

[临时 HTTP 服务](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceFixture.kt)记录所有本机请求，历史来源全程为零。即使绕过界面直接尝试传输，附有完整定位信息或已删除来源的 QQ 候选也在任何网络调用前被拦截。[隔离联调](../81-real-sources/verify.py)检查桥接实际收到的路径全部以 `/v1/WECHAT/` 开头。

## Windows 复验

Windows 11、JDK 21、JetBrains Runtime 21.0.9、Python 3.13.5。设置 `JAVA_HOME` 和 `JBR_HOME`，从仓库根目录执行。首次离线编译缺少已有依赖 `jna-platform:5.17.0`，去掉 `--offline` 下载后恢复。第一次联调的客户端步骤通过，脚本末尾误把会话工厂当作会话，已改为在事务中查库并完整复跑通过。

```powershell
$repo = (Get-Location).Path
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path $env:TEMP 'kaixu-115-windows-orca'
Set-Location "$repo/apps/client"
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:desktopRuntimeInfo :desktopApp:classes
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:test --tests "*SourceSidebarTest" --tests "*SourceRepositoryTest" --tests "*SourceDiscoveryTest" --tests "*ChatInboxTest" --tests "*ChatUiTest" --tests "*CandidateFiles*Test" --tests "*ConfirmedMessageTest"
```

专项 8 类共 64 项，63 通过，`fixedBackendAndBridge` 由下方脚本另跑通过。脚本先在临时 SQLite 执行项目已有 `0014` 标记和 `0015` 升级，再向临时账号写入合成历史记录，动态分配两个回环端口。Canvas 上游由进程内替身响应，微信读取合成导出和缓存。后端归档与虚拟环境均在仓库外。

```powershell
Set-Location $repo
$sha = '7064f0e5424ef0b7004daf22f4e1b2f1c3cdd208'
$dir = Join-Path $env:TEMP "k115-api-$($sha.Substring(0,8))-desktop"
New-Item -ItemType Directory -Path $dir | Out-Null
git archive --format=zip --output="$dir/isolated.zip" $sha services/api contracts
Expand-Archive -LiteralPath "$dir/isolated.zip" -DestinationPath $dir
Set-Location "$dir/services/api"
$env:UV_PROJECT_ENVIRONMENT = Join-Path $env:TEMP 'k115-venv-desktop'
uv sync --frozen --offline --no-install-project --python C:/Python313/python.exe
$python = Join-Path $env:UV_PROJECT_ENVIRONMENT 'Scripts/python.exe'
$env:PYTHONPATH = (Resolve-Path src).Path
& $python -X utf8 -m pytest -q tests/test_retired_source.py
& $python -X utf8 "$repo/docs/04-testing/81-real-sources/verify.py"
```

固定后端历史专项 3 项通过。另以 [#116 的 ad7c419](https://github.com/CAPTCHA-Ma/KaiXu/commit/ad7c419446e0957400f14db61594a3ffa2d1ce8f) 重新归档，在其 `services/api` 执行同一条 `pytest` 命令，扩展后的 8 项历史专项通过。全量回归在关闭可选联调开关后运行。

```powershell
Set-Location "$repo/apps/client"
Remove-Item Env:KAIXU_DISCOVERY_EVIDENCE
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain --continue -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test
Set-Location $repo
git diff --check origin/master...HEAD
rg -ni 'qq_login|napcat|onebot|KAIXU_QQ_|qq_event_endpoint|/v1/QQ|QqAuthorization|scanDeadline|SCAN_REQUIRED|refreshScan|INVALID_LOGIN_PAGE|LocalQqLoginBrowser|120\.seconds' apps/client/desktopApp docs/04-testing/81-real-sources/verify.py docs/04-testing/81-desktop/serve.py
```

共享 JVM 全量 266 项通过。桌面全量 250 项中 246 项通过，4 项按开关跳过，零失败。两项资料版本联调未启用。另两项来源联调在隔离环境单独补跑通过。

- 将上方归档提交换为 `ad7c419446e0957400f14db61594a3ffa2d1ce8f`，重新执行 `verify.py`。历史记录、删除后回读、无 QQ 桥接请求、Canvas 和微信均通过。
- 使用该归档及 [serve.py](../81-desktop/serve.py) 的独立临时库。仅向本次测试进程设置 `KAIXU_TEST_SOURCE_ENABLED=true`、`KAIXU_API_URL=http://127.0.0.1:58181/api/v1` 和临时目录 `KAIXU_SOURCE_EVIDENCE`，独占测试回环端口。在 `apps/client` 运行以下命令，模拟 Canvas 版本回读、暂停、恢复、重试及退出隔离通过。

```powershell
.\gradlew.bat --offline --console=plain --max-workers=1 --build-cache -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests "*SourceLiveTest"
```

差异空白检查通过，旧授权和桥接实现检索无匹配。后端 #116 合入后同步 [master 68cf296](https://github.com/CAPTCHA-Ma/KaiXu/commit/68cf296b040fd687de3d8eb9bdd5f1174a91d7c2)，客户端代码未变。最新提交的两项 Client tests 结果见 [Windows PR #117](https://github.com/CAPTCHA-Ma/KaiXu/pull/117)。

只使用合成账号、令牌、消息和临时文件。截图来自测试界面。未连接真实账号、现用桥接、第三方客户端或外部模型。未验证生产库、真实上游、微信客户端自动操作、原生文件选择器或安装包。独立验收及正式批准以 PR 为准。

[AI 使用报告](../../08-ai-and-contributions/115-windows-retire-qq.md) · [台账](../../08-ai-and-contributions/README.md)
