# 工作区来源动态 · Windows 验收

本次工作对应 [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) 与 [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) 的工作区来源动态批次。开发基线为 master 9e1b9fc。接口见 [固定契约 bba0b9a](https://github.com/CAPTCHA-Ma/KaiXu/blob/bba0b9affffb099b81bd226f7298bdc4362f7538/contracts/120-workspace-source-feeds.md) 和 [后端 PR #122](https://github.com/CAPTCHA-Ma/KaiXu/pull/122)。

## 操作和边界

1. 在本人在线账号的来源管理中保存已连接的微信账号或选择 Canvas 课程。在工作区详情进入「来源动态 → 绑定管理」添加来源。同工作区同来源同群或课程只能有一项，修改时选择原绑定。不同工作区可复用同一群或课程，各自筛选、已读或忽略。
2. 微信指定 1–200 名成员，或明确选择可能产生较多消息的全群。新增本机绑定不会修改服务端已授权的单群。默认从绑定时刻读取，手动回溯 1–90 天会静默补入指定工作区。微信只读快照默认 5 分钟探测一次，可选 1、5、15 分钟或关闭。发现版本变化起 2.5 秒防抖，轮询等待不算即时发现。未提供版本的旧桥接按周期读消息。后台无活动窗口时周期乘三。
3. Canvas 默认每 15 分钟更新，可选 5、15、30、60 分钟或关闭。首次加载本人的已有候选，首次可信观察静默。后续按成功任务的完整命中集合和稳定版本比较。失败保留上一轮结果，限流和临时失败按 15 秒起指数退避，最长一小时，并遵守服务端更长的有效等待提示。令牌失效暂停该来源，更新授权或手动确认后重试。其他来源不受影响。
4. 未读只属于本机当前账号和绑定。一个工作区 10 秒内新增或变更合并成一条应用内提示。转为任务或固定事件需在原表单确认。微信接收目录由桥接管理，先下载可保留核验摘要。存为资料时选择已接收的同名原件，核对大小和 SHA-256 后上传。Canvas 文件由当前账号经受控代理获取。上传仍受原资料权限、类型和 20 MiB 限制。
5. 可选 AI 仅接受设置中保存的 HTTPS 端点、模型与密钥。指定成员绑定须显式开启并在原授权群和成员范围内。只从同一批微信结果提取经检查的正文、上海时间及文件名。全群、回溯、基础动态、QQ 和 Canvas 不进入模型。环境变量不会自动启用模型。原首页确认继续执行授权复核和人工入箱。
6. Windows 以 DPAPI 和原子替换保护账号目录的 ai-settings.dat 和 feeds 下的每绑定日志。旧 QQ 仅在本机读取历史。每账号最多 200 个绑定，每绑定保留最近 500 条可展示内容及最多 5 万个版本标记，消息单次最多 400 页，候选最多 500 页或 5 万条。拒绝循环游标、缺失观察、超预算和非法范围。达到版本标记上限时停止推进，避免遗忘旧标记而重复提醒。退出停止采集，清除会话视图，保留分账号日志供本人重登。

## 验收矩阵

| 条件 | 用例与观察 |
| --- | --- |
| AC-5 | WorkspaceFeedTest 用两个工作区分别绑定两群、两课程及不同子集，检查读标记、忽略、重挂、重复绑定、空名单和 200/201 人边界。 |
| AC-6 | 受控时间覆盖绑定时刻、旧快照、重新防抖、无版本回退、关闭、后台、手动、回溯、离线退避和聚合。verify.py 以相同字节数和相同时间戳替换合成导出，重放 invalid400 六例。 |
| AC-7 | 以 A→B→失败→A→A 验证回退、重复、异步状态和无观察时的历史模式。模拟定时与手动并发、缺页、重复游标、收窄选课、凭据变化及单源授权失败。 |
| AC-8 | UI 核对复核流程和点击跳转。隔离测试将未确认的入箱、上传与下载回调设为失败，检查同名不同内容上传被拒。合成客户端单独执行已核验文件及两账号越权用例。 |
| AC-9 | 读写旧版单绑和 QQ，复用 ChatInboxTest 检查只读历史、无请求、旧候选与人工确认。模拟不响应取消的旧回包、移出和重新获得权限、通知撤销、退出和不同账号目录。 |

## 复跑

首轮 Gradle 专项 46 项有 1 项失败，旧版纯 QQ 配置被迁移重写。现仅有活跃平台旧绑定时才迁移写盘，纯 QQ 打开保持原字节。初次回放把失败轮缺失的版本误作预期值，已改为核对上次成功的版本和完整观察。增量验证曾误用旧版 Source 构造函数对应的测试字节码，换成本工作区重新编译的类后 JUnitCore 54 项通过。

### 固定版验证

| 版本 | 执行与结果 |
| --- | --- |
| [Windows 9179eea](https://github.com/CAPTCHA-Ma/KaiXu/commit/9179eea6cb52428b0fcb267e44fb57d6b7d554c4) 与 [后端 d007ff9](https://github.com/CAPTCHA-Ma/KaiXu/commit/d007ff96823c91e8b13be59bfa553291dd5c8dbf) | 下方 verify.py 调用 Gradle，构建完整桌面模块。55 项通过，零失败、零跳过。含 WorkspaceFeedTest 11、WorkspaceFeedUiTest 6、Live 与 Replay 各 1、ChatInboxTest 10、ChatUiTest 5、SourceDiscoveryTest 7、SourceRepositoryTest 14。用时 9 分 49 秒。首版 [push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50263188099) 与 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50263271552) 均通过。 |
| [Windows 891ecdd](https://github.com/CAPTCHA-Ma/KaiXu/commit/891ecdd630183e8872cb07402c25c8ea06f613f8) 与后端 d007ff9 | 保留界面分支原作者和截图，追加 9039532 中的选课收窄与测验版本回退用例，WorkspaceFeedUiTest 增至 8 项。组合复跑 57 项通过，零失败、零跳过，用时 7 分 53 秒。[push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50266233225) 与 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/50266240926) 均通过。 |
| [固定契约 bba0b9af](https://github.com/CAPTCHA-Ma/KaiXu/blob/bba0b9affffb099b81bd226f7298bdc4362f7538/contracts/examples/120-workspace-source-feeds.json) | 逐轮校验 fileObservationSequence。首次 A 已读，B 更新，失败保留 B，回退复用 A 的候选 ID 并提示一次，随后重复 A 不重置标记。仅对变更读取详情，共三次。另验缺字段、null、成功空集合、仅课程根和旧版状态。 |
| SQLite 隔离迁移 | 临时库从当前模型建表，alembic stamp 0016_canvas_observation 后 downgrade 0015_scrub_source_content，核对两列已移除。实际执行 alembic upgrade head 和 alembic current，得到 0016_canvas_observation (head)，核对 canvas_observation 与 retry_after_at 均存在。未操作现用库。 |
| 真实协议、合成上下游 | 202 RUNNING 只登记 jobId，200 IDLE 后核对观察 ID，首轮作业和独立文件各一项，第二次取回同版本零变化。文件代理返回合成四字节，另一个账号无法读该来源。微信 status 同尺寸同时间戳替换后版本改变，六种无效模式均为 400，显式全群可本机读取且接收回执为 VERIFIED。越群 confirmedIngestDenied 返回 403 SOURCE_SCOPE_MISMATCH，候选列表仍为空。未见与固定契约不符的回包。 |

### 合入 #122 后的组合验证

在 [Windows 69a7c7e](https://github.com/CAPTCHA-Ma/KaiXu/commit/69a7c7e72abfeeb4c7ffecdc454e2eb79628b666) 合入 [master 91d659d](https://github.com/CAPTCHA-Ma/KaiXu/commit/91d659ddc6551a9a2d800d73cd728226b9dd6b5d)，保留两份台账记录。以下命令均退出 0，服务与契约相对 d007ff9 没有差异，Windows 相对主线仅变更 desktopApp 和文档。

```powershell
git diff --exit-code d007ff96823c91e8b13be59bfa553291dd5c8dbf 91d659ddc6551a9a2d800d73cd728226b9dd6b5d -- services/api contracts
git diff --exit-code 91d659d...HEAD -- services contracts
git diff --check 91d659d...HEAD
```

用以下命令从 91d659d 重新归档服务和契约，创建全新的虚拟环境与临时 SQLite 库。再次核对 0015 → 0016 的两列和版本，回环服务与微信桥接均分配新端口。Gradle 强制重跑测试，输出 `BUILD SUCCESSFUL in 1m 11s`，脚本返回 `Isolated desktop / API / bridge replay passed.`。核对八份 JUnit XML 共 57 项，零失败、零错误、零跳过。Live 与 Replay 均实际运行，上表的 HTTP 断言与 A → B → 失败 → A → A 回放全部通过。

最终提交的两项 Actions 检查和非作者复核见 [Windows PR #123](https://github.com/CAPTCHA-Ma/KaiXu/pull/123)。

[界面验证与七张截图](../120-feed-ui/README.md) 使用合成数据。真实学校和微信环境、外部模型、原生文件选择器与安装包未实测。人工复核和合并由非作者完成。

### 复现命令

Windows 11、JDK 21、JetBrains Runtime 21.0.9、Python 3.13。仅使用隔离账户。下方脚本从 apps/client 运行以下 Gradle 任务。完整回环需要脚本设置一次性端口、凭据与契约样例环境变量，单跑 Gradle 会跳过依赖临时服务的用例。

```powershell
.\gradlew.bat --offline --console=plain --max-workers=1 "-Pkotlin.compiler.execution.strategy=in-process" "-Dorg.gradle.jvmargs=-Xmx1850m -XX:ActiveProcessorCount=3 -Dfile.encoding=UTF-8" --build-cache "-PjbrHome=$env:JBR_HOME" -PdesktopOnly=true :desktopApp:test --rerun --tests "*WorkspaceFeed*" --tests "*ChatInboxTest" --tests "*ChatUiTest" --tests "*SourceDiscoveryTest" --tests "*SourceRepositoryTest"
```

从仓库根目录归档已合入的后端，运行 [verify.py](verify.py)。先将 JBR_HOME 指向本机 JetBrains Runtime 目录。校验使用 OS 分配的新端口、SQLite 临时库、一次性凭据与 HTTPX 内存替身，无真实上游。微信越群负例按契约只替换消息时间到当前授权时窗。

```powershell
$repo = (Get-Location).Path
$sha = '91d659ddc6551a9a2d800d73cd728226b9dd6b5d'
$dir = Join-Path $env:TEMP ("k120-" + [guid]::NewGuid())
New-Item -ItemType Directory -Path $dir | Out-Null
git archive --format=zip --output="$dir/source.zip" $sha services/api contracts
Expand-Archive -LiteralPath "$dir/source.zip" -DestinationPath $dir
Set-Location "$dir/services/api"
$env:UV_PROJECT_ENVIRONMENT = Join-Path $dir '.venv'
uv sync --offline --frozen --no-install-project --python C:/Python313/python.exe
$env:PYTHONPATH = (Resolve-Path src).Path
& "$env:UV_PROJECT_ENVIRONMENT/Scripts/python.exe" -X utf8 "$repo/docs/04-testing/120-windows/verify.py"
```

[AI 使用报告](../../08-ai-and-contributions/120-windows.md) · [台账](../../08-ai-and-contributions/README.md)
