# Windows 共享资料与附件版本验收

2026-12-16 · [#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80) · [PR #88](https://github.com/CAPTCHA-Ma/KaiXu/pull/88) · [产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7762353193) · [引用保护变更 #82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82) · [ADR-080](../../adr/ADR-080-resource-versions.md)

## 验收组合

| 组成 | 固定版本与范围 |
| --- | --- |
| Windows | 合入 #86 后的 [`d4351d8b0779ee298609089f2eef2d1cf437f0af`](https://github.com/CAPTCHA-Ma/KaiXu/commit/d4351d8b0779ee298609089f2eef2d1cf437f0af)，JDK 21、JBR 21.0.9、Gradle 8.13。最终文档提交和两项 Actions 见 [PR #88](https://github.com/CAPTCHA-Ma/KaiXu/pull/88)。 |
| 服务端 | 已合入 [#83](https://github.com/CAPTCHA-Ma/KaiXu/pull/83) 的主线 [`73dd6f822e8f50e7f43823558fdc9c39c172be04`](https://github.com/CAPTCHA-Ma/KaiXu/commit/73dd6f822e8f50e7f43823558fdc9c39c172be04)。两个 FastAPI 实例共用隔离 PostgreSQL 16.2 与本轮内存签名密钥。空库按 Alembic 迁移到 `0010_fixed_event_recurrence`。 |
| 依赖 | [资料投影、关联和删除契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/73dd6f822e8f50e7f43823558fdc9c39c172be04/contracts/examples/resource-sync.md) 与 [附件协议](https://github.com/CAPTCHA-Ma/KaiXu/blob/73dd6f822e8f50e7f43823558fdc9c39c172be04/services/api/src/kaixu_api/modules/resources/README.md) 已在主线。部署时仍须使用具备这些字段和语义的服务端，缺少创建者的快照无法通过校验。 |

### 与首次验收的差异

首次 [桌面提交 `8a0a6270`](https://github.com/CAPTCHA-Ma/KaiXu/commit/8a0a6270ab175572640ed271db9caa07e09e2c06) 与代码提交 `7238a981` 的客户端相同，配套 [#83 独立提交 `24084d923766be7fdec91f986f95034ac7e801e2`](https://github.com/CAPTCHA-Ma/KaiXu/commit/24084d923766be7fdec91f986f95034ac7e801e2)。首次开发联调用临时 SQLite，Windows 全量首次运行遇到 Gradle 进程退出，之后复跑桌面 150 项通过。协调人另确认该组合通过 PostgreSQL 16.2、双实例与两个 Windows Room 目录验收。

- [合入主线](https://github.com/CAPTCHA-Ma/KaiXu/commit/1bb1fcf57dce8a225fe09e42cd0834dc9c6076b3) 时只有 AI 台账文本冲突。保留主线全部记录，将 #88 接在 #83 后。相对 `8a0a6270`，此步客户端引入 [#87](https://github.com/CAPTCHA-Ma/KaiXu/pull/87) 的 12 个来源管理相关文件，包含导航、会话、仓储与测试。
- 编译发现同包内的两处 `Attachment` 重名。[修复](https://github.com/CAPTCHA-Ma/KaiXu/commit/44e057ece9be554a0c8aa1a9a0b12944d2366f08) 只将资料版本类型及其使用处改为 `AccountAttachmentVersion`，涉及 `ResourceClient.kt` 与 `AccountResourceDetails.kt` 共七行。来源预览保留原类型。资料字段、请求、权限判断和既有测试均未变。
- 相对独立后端，主线的 `modules/resources`、两份资料测试和契约样例一致。主线还包含来源适配及固定事件同步，固定事件引入了 `includeRecurring` 和迁移 0010。本 PR 未改服务端或 Room v9 结构。

复核时按文件比较 `git diff --no-renames -U0` 中的增删行。以 `3cfe3da` 为共同起点，`3cfe3da..8a0a6270` 与 `73dd6f8..1bb1fcf` 的客户端差异逐行相同，`3cfe3da..73dd6f8` 与 `8a0a6270..1bb1fcf` 也逐行相同。再核对 `1bb1fcf..44e057e` 仅有上述类型改名。

### 合入固定事件桌面 #86

[主线 `fd1ef39bb33782534b8691c40aedf70c9d95eda0`](https://github.com/CAPTCHA-Ma/KaiXu/commit/fd1ef39bb33782534b8691c40aedf70c9d95eda0) 新增 #86 的 32 个客户端文件变动。以 `73dd6f8` 为共同起点，分别比较 #86 和 #88 两侧的增删行，再与合入后的另一侧基线对比。两侧逐行相同，主线台账所有行原样保留。合入结果和此前用 `git merge-tree` 预演的树一致。

- 检查八个共改的 Kotlin 文件。会话请求携带 `includeRecurring=true`。`SyncProtocol` 分别解析固定事件例外和资料投影，`SyncStore` 保留事件冲突标记并在同一事务写入资料与范围 revision。`AccountSync` 继续在事务后发布资料，保留事件冲突、引用拒删及明确撤权三种处理。
- 合入前 `44e057e` 与 `28fba2f` 的客户端树均为 `9281c703a1e36673a697817c78bb447bbb587f4f`，合入后 `d4351d8` 的客户端树为 `878a526637c88aeb6614581b35e83382457c4d9d`。实际运行的后端仍从 `73dd6f8` 导出，与 `fd1ef39` 和 `d4351d8` 的 `services/api` 树均为 `80dd64d58a6a40b9a0bbcb4f8da4028daacd2181`。复用同一隔离服务及后端测试结果。

## Windows 复现

在前端仓库根目录的 PowerShell 运行。需要 uv、JDK 21 和 JBR 21。将 `JBR_HOME` 指向本机 JBR 根目录。测试只向 127.0.0.1 的 58280、58281 发请求，请先确认两个端口空闲。每次启动服务会新建临时库，账号、设备及凭据随机生成。无需真实用户数据。

```powershell
$front = (Get-Location).Path
$sha = '73dd6f822e8f50e7f43823558fdc9c39c172be04'
$run = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $run | Out-Null
git fetch origin master
git archive -o "$run/api.zip" $sha services/api contracts
Expand-Archive -LiteralPath "$run/api.zip" -DestinationPath $run
Push-Location "$run/services/api"
uv sync --locked
uv run --locked pytest -q tests/test_resources.py tests/test_attachment_versions.py tests/test_fixed_event_recurrence.py tests/test_workspace_sync_contract.py tests/test_online.py --tb=no
# 默认快速复现用临时 SQLite。按本轮方式复验 PostgreSQL 时，改用下述步骤启动。
uv run --locked python "$front/docs/04-testing/80-desktop/serve.py"
```

本轮 Windows 联调用 PostgreSQL 16.2。新建仅监听 `127.0.0.1` 的独立空库，使用随机口令和 SCRAM 认证，在服务进程环境中设置指向该临时库的 `KAIXU_DATABASE_URL`（`postgresql+asyncpg`）。先运行 `uv run --locked alembic upgrade head` 和 `uv run --locked alembic current`。将上述 `serve.py` 复制到临时目录，在副本中加 `import os`，将 `Settings` 的 `database_url` 参数改为 `os.environ["KAIXU_DATABASE_URL"]`，删去从 `engine = create_async_engine(...)` 到 `await engine.dispose()` 的建表段。最后用同一虚拟环境运行该副本。测试完成后停止服务和临时库，不输出或提交连接信息。

看到 `Ready` 后在前端仓库另一个 PowerShell 运行。服务使用真实业务路由，日志关闭。结束时在第一个窗口按 Ctrl+C 或在临时 services/api 目录创建名为 `stop-80` 的文件。

```powershell
Set-Location apps/client
$env:KAIXU_RESOURCE_TEST = '1'
$env:KAIXU_SCREENSHOT_DIR = "$env:TEMP/kaixu-resource-screens"
./gradlew.bat -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test --tests "*ResourceVersions*" --tests "*WorkspaceDetailsScreenTest.accountWorkspaceQueuesLinkFromInlineEditor"
```

未设置 `KAIXU_RESOURCE_TEST` 时两个回环用例按条件跳过，文件边界、签名路径、旧账号快照和原桌面回归可独立运行。需要手动体验时，设置 `KAIXU_API_URL` 为对应回环服务的 `/api/v1` 基地址，用测试账号从设置登录。进入共享项目，选择「全部资料」和「上传文件」，在资料详情上传新版本、按版本下载或恢复。任务详情的「关联已有资料」只列该任务工作区的资料。

## 合入 #86 后的专项复验

沿用上述两个实例，并按 [#87 的复现步骤](../81-desktop/README.md) 用本轮后端启动回环模拟来源服务，设置 `KAIXU_API_URL`、`KAIXU_TEST_SOURCE_ENABLED` 和 `KAIXU_SOURCE_EVIDENCE`。在 `apps/client` 保留资料测试开关及独立截图目录。下列命令使用本机已缓存的 Gradle 依赖。

```powershell
./gradlew.bat -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" --offline --max-workers=1 --no-daemon `
  "-Dorg.gradle.jvmargs=-Xmx1408m -Dfile.encoding=UTF-8" "-Pkotlin.compiler.execution.strategy=in-process" `
  -PsyncTestPort=58280 :shared:jvmTest --rerun :desktopApp:test `
  --tests "*ResourceVersions*" --tests "*WorkspaceDetailsScreenTest.accountWorkspaceQueuesLinkFromInlineEditor" `
  --tests "*FixedEvent*" --tests "*LocalScheduleScreenTest.movedOccurrence*" --tests "*LocalScheduleScreenTest.drawerRuleChange*" `
  --tests "*AppNavigationTest" --tests "*SourceRepositoryTest" --tests "*SourceLiveTest" `
  :desktopApp:verifyFixedEventSync :desktopApp:verifyWorkspaceSync :desktopApp:verifyWindowsWrites --continue
```

合入后的 Windows 专项结果、终版 SHA 和 Ubuntu 全量 push、pull_request 两次检查的固定链接按提交列在 [PR #88 验证结果](https://github.com/CAPTCHA-Ma/KaiXu/pull/88)。CI 未开启回环联调。

## 合入 #86 前的验收记录

| 检查 | 实际结果 |
| --- | --- |
| Windows 共享 JVM | 45 个套件、251 项通过，无失败、错误或跳过。包含 AccountSyncTest 的 16 项。 |
| Windows 桌面专项 | 5 项通过，无失败、错误或跳过。ResourceVersionsTest 三项、ResourceVersionsUiTest 一项、WorkspaceDetailsScreenTest.accountWorkspaceQueuesLinkFromInlineEditor 一项。最终复跑使用 `--offline --max-workers=1 --no-daemon "-Dorg.gradle.jvmargs=-Xmx1408m -Dfile.encoding=UTF-8" "-Pkotlin.compiler.execution.strategy=in-process"`。 |
| 主线后端 | `test_resources.py` 和 `test_attachment_versions.py` 6 项通过。加入固定事件、工作区同步契约和在线接口后共 45 项通过，使用项目的临时 SQLite 测试夹具。首次只导出 `services/api` 时 24 项契约测试缺文件，补齐同 SHA 的 `contracts` 后整组通过。 |
| Windows 全量 | `28fba2f` 全量另启用 #87 模拟来源服务，服务从同一主线导出。使用上述来源环境和资料开关，不加测试过滤，运行 `:shared:cleanJvmTest :desktopApp:cleanTest :shared:jvmTest :desktopApp:test --continue`。共享 251 项、桌面 20 个套件 158 项通过，无失败、错误或跳过。用时 12 分 24 秒。资料专项包含在全量结果中。 |

| 情形 | 操作与观察 |
| --- | --- |
| 账号和权限 | 两个独立登录、两个目录 `owner/kaixu.db` 与 `member/kaixu.db`，分别访问实例 A、B。所有者建立共享项目和私人项目。成员只见共享范围，可编辑共享文本，创建者保持不变。错配登录身份不会发布投影。写入检查最新工作区的 UPDATE 权限，服务端逐次校验。 |
| 旧库、游标和范围 | 给已有 revision 的 Room v9 写入旧全零创建者后重开。第二页故意换 revision，未写入半份数据。再拉从空游标开始，真实创建者和附件指针生效，同 revision 后续跳过。无法解析的任务不显示 ID 或标题。 |
| 任务关联与删除 | 同一资料关联两项任务，重复关联不重复写入。REST 409 RESOURCE_IN_USE 与同步 HTTP 200 内 REJECTED 均保留原资料、两项引用和版本。同步拒删还原旧墓碑并提示核对。显式解除一项后另一项保留，全部解除后新操作才可删除。 |
| 上传和重试 | v1 来自所有者。成员为 20,971,520 B 的 v2 申请后仅发送 1 B，收到 409 CHECKSUM_MISMATCH。20,971,521 B 在客户端拦截。同键改文件返回 409 OPERATION_ID_REUSED。此时历史仅 v1。改回原文件后同键重试两次只产生一个 v2，attachmentId 与预留一致。 |
| 历史与恢复 | 跨两个实例读取历史。用同一恢复键两次将 v1 恢复为 v3，刷新后仅 v3 为当前，v1/v2/v3 各自下载并逐字节比对，核对大小、SHA-256、上传人、时间和当前指针。保存时拒绝覆盖源文件、已有目标及校验失败的文件。 |
| 断网与失权 | 模拟同步超时后收起共享资料、附件历史及下载入口，私人缓存保留名称、说明，正文和链接收起。普通 403 不清库。实际移除成员后下载被拒且无落盘文件，403 MEMBERSHIP_REVOKED 携对应 scopeKey 时清理范围。失权者不能读历史或重放恢复，所有者仍可下载。 |
| 失败回滚 | 固定后端的 test_attachment_versions.py 在提交前注入异常，核对回滚后旧历史和指针、重试以及撤权期间的传输。桌面不注入服务端事务异常。 |

响应与约定一致。上传中断用不完整请求体复现，服务端对短内容返回 CHECKSUM_MISMATCH。未确认的预留版本不进历史，客户端以确认列表和快照当前指针为准，不按连续编号猜测当前版本。截图仅使用合成资料，系统文件选择器由测试路径替代。未实测物理拔网线、原生文件对话框、Windows 安装包或服务端进程重启，跨实例分支已覆盖。

## 并行工作

[本地关联 #75](https://github.com/CAPTCHA-Ma/KaiXu/issues/75) 的 `3284b86` 在 v9 后增加 v10/v11。账号引用仅在授权快照中与同范围任务求交集。独立空间继续使用已有入口。分别与主线、#88 预演时，#75 均在 `ResourceDataSource.kt` 有冲突，本单未改该文件，未合入或运行 #75。

[来源管理 #87](https://github.com/CAPTCHA-Ma/KaiXu/pull/87)、[固定事件后端 #85](https://github.com/CAPTCHA-Ma/KaiXu/pull/85)、[资料后端 #83](https://github.com/CAPTCHA-Ma/KaiXu/pull/83) 与[固定事件桌面 #86](https://github.com/CAPTCHA-Ma/KaiXu/pull/86) 均已由主线引入。

服务端仍按当前账号、成员关系和操作分别授权。桌面进入页面时先核对身份和范围，停留期间每 15 秒复查，收到同步失联或撤权信号立即收起。已导出的文件由用户自行管理，应用不提供离线打开副本的入口。上传或恢复失败后，在当前页面点「重试本次上传」或「重试本次恢复」会沿用操作键。重新选择文件会发起新操作。客户端不持久化重试键、文件源路径或临时传输地址。

## 截图

四张图来自 `44e057e` 的 PostgreSQL 双实例专项。界面用 9 B 的合成文件演示版本切换，20 MiB 边界另由 `ResourceVersionsTest` 验证。

[从任务打开资料](task.png) · [仍有引用时的提示](protected.png) · [恢复后版本历史](history.png) · [离线收起](offline.png)
