# Windows 共享资料与附件版本验收

2026-12-16 · [#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80) · [PR #88](https://github.com/CAPTCHA-Ma/KaiXu/pull/88) · [产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7762353193) · [引用保护变更 #82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82)

## 验收组合

| 组成 | 固定版本与范围 |
| --- | --- |
| Windows | [`7238a98188857380b7529a208aa6d31ca3bb2a01`](https://github.com/CAPTCHA-Ma/KaiXu/commit/7238a98188857380b7529a208aa6d31ca3bb2a01)，从合入 #72 的 `master` 3cfe3dabffce5e969aa03d186403a4f494e64cdd 开发。JDK 21、JBR 21.0.9、Gradle 8.13。 |
| 后端 | [#83 的 `24084d923766be7fdec91f986f95034ac7e801e2`](https://github.com/CAPTCHA-Ma/KaiXu/commit/24084d923766be7fdec91f986f95034ac7e801e2)，与前端分别检出。两个 FastAPI 实例共用临时 SQLite 数据库和本轮内存签名密钥。未改服务端。 |
| 依赖 | [同一投影、关联和删除契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/24084d923766be7fdec91f986f95034ac7e801e2/contracts/examples/resource-sync.md) 与 [附件协议](https://github.com/CAPTCHA-Ma/KaiXu/blob/24084d923766be7fdec91f986f95034ac7e801e2/services/api/src/kaixu_api/modules/resources/README.md)。联调时 #83 未合入。请先部署具备这些字段和语义的服务端，旧服务端缺少创建者时快照校验会失败。 |

## Windows 复现

在前端仓库根目录的 PowerShell 运行。需要 uv、JDK 21 和 JBR 21。将 `JBR_HOME` 指向本机 JBR 根目录。测试只向 127.0.0.1 的 58280、58281 发请求，请先确认两个端口空闲。每次启动服务会新建临时库，账号、设备及凭据随机生成。无需真实用户数据。

```powershell
$front = (Get-Location).Path
$sha = '24084d923766be7fdec91f986f95034ac7e801e2'
$run = Join-Path $env:TEMP ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Path $run | Out-Null
git fetch origin pull/83/head
git archive -o "$run/api.zip" $sha services/api
Expand-Archive -LiteralPath "$run/api.zip" -DestinationPath $run
Push-Location "$run/services/api"
uv sync --locked
uv run --locked pytest -q tests/test_resources.py tests/test_attachment_versions.py --tb=no
uv run --locked python "$front/docs/04-testing/80-desktop/serve.py"
```

看到 `Ready` 后在前端仓库另一个 PowerShell 运行。服务使用真实业务路由，日志关闭。结束时在第一个窗口按 Ctrl+C 或在临时 services/api 目录创建名为 `stop-80` 的文件。

```powershell
Set-Location apps/client
$env:KAIXU_RESOURCE_TEST = '1'
$env:KAIXU_SCREENSHOT_DIR = "$env:TEMP/kaixu-resource-screens"
./gradlew.bat -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test --tests "*ResourceVersions*" --tests "*WorkspaceDetailsScreenTest.accountWorkspaceQueuesLinkFromInlineEditor"
```

未设置 `KAIXU_RESOURCE_TEST` 时两个回环用例按条件跳过，文件边界、签名路径、旧账号快照和原桌面回归可独立运行。需要手动体验时，设置 `KAIXU_API_URL` 为对应回环服务的 `/api/v1` 基地址，用测试账号从设置登录。进入共享项目，选择「全部资料」和「上传文件」，在资料详情上传新版本、按版本下载或恢复。任务详情的「关联已有资料」只列该任务工作区的资料。

## 验收记录

| 检查 | 实际结果 |
| --- | --- |
| Windows 共享 JVM | 45 个套件、251 项通过，无失败、错误或跳过。包含 AccountSyncTest 的 16 项。 |
| Windows 桌面专项 | 5 项通过，无失败、错误或跳过。ResourceVersionsTest 三项、ResourceVersionsUiTest 一项、WorkspaceDetailsScreenTest.accountWorkspaceQueuesLinkFromInlineEditor 一项。最终复跑使用 `--offline --max-workers=1 --no-daemon "-Dorg.gradle.jvmargs=-Xmx1408m -Dfile.encoding=UTF-8" "-Pkotlin.compiler.execution.strategy=in-process"`。 |
| 隔离服务 | 固定 #83 的 test_resources.py 与 test_attachment_versions.py 共 6 项通过。 |
| 全量桌面回归 | Windows 全量运行期间 Gradle 常驻进程退出，未计为通过。代码提交的 [GitHub Ubuntu 全量 JVM 与桌面测试](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49754290224/job/153273097517) 通过。CI 未设置回环开关，两个显式联调用例仅在 Windows 跑。 |

| 情形 | 操作与观察 |
| --- | --- |
| 账号和权限 | 两个独立登录、两个目录 `owner/kaixu.db` 与 `member/kaixu.db`，分别访问实例 A、B。所有者建立共享项目和私人项目。成员只见共享范围，可编辑共享文本，创建者保持不变。错配登录身份不会发布投影。写入检查最新工作区的 UPDATE 权限，服务端逐次校验。 |
| 旧库、游标和范围 | 给已有 revision 的 Room v9 写入旧全零创建者后重开。第二页故意换 revision，未写入半份数据。再拉从空游标开始，真实创建者和附件指针生效，同 revision 后续跳过。无法解析的任务不显示 ID 或标题。 |
| 任务关联与删除 | 同一资料关联两项任务，重复关联不重复写入。REST 409 RESOURCE_IN_USE 与同步 HTTP 200 内 REJECTED 均保留原资料、两项引用和版本。同步拒删还原旧墓碑并提示核对。显式解除一项后另一项保留，全部解除后新操作才可删除。 |
| 上传和重试 | v1 来自所有者。成员为 20,971,520 B 的 v2 申请后仅发送 1 B，收到 409 CHECKSUM_MISMATCH。20,971,521 B 在客户端拦截。同键改文件返回 409 OPERATION_ID_REUSED。此时历史仅 v1。改回原文件后同键重试两次只产生一个 v2，attachmentId 与预留一致。 |
| 历史与恢复 | 跨两个实例读取历史。用同一恢复键两次将 v1 恢复为 v3，刷新后仅 v3 为当前，v1/v2/v3 各自下载并逐字节比对，核对大小、SHA-256、上传人、时间和当前指针。保存时拒绝覆盖源文件、已有目标及校验失败的文件。 |
| 断网与失权 | 模拟同步超时后收起共享资料、附件历史及下载入口，私人缓存保留名称、说明，正文和链接收起。普通 403 不清库。实际移除成员后下载被拒且无落盘文件，403 MEMBERSHIP_REVOKED 携对应 scopeKey 时清理范围。失权者不能读历史或重放恢复，所有者仍可下载。 |
| 失败回滚 | 固定后端的 test_attachment_versions.py 在提交前注入异常，核对回滚后旧历史和指针、重试以及撤权期间的传输。桌面不注入服务端事务异常。 |

响应与约定一致。上传中断用不完整请求体复现，服务端对短内容返回 CHECKSUM_MISMATCH。未确认的预留版本不进历史，客户端以确认列表和快照当前指针为准，不按连续编号猜测当前版本。截图仅使用本轮合成资料，系统文件选择器由测试路径替代。未实测物理拔网线、Windows 安装包、PostgreSQL 或服务端进程重启，跨实例分支已覆盖。

## 并行工作

[本地关联 #75](https://github.com/CAPTCHA-Ma/KaiXu/issues/75) 的 3284b86 在 v9 后增加 v10/v11。账号引用仅在授权快照中与同范围任务求交集。独立空间继续使用已有入口。本单不改 Room 表和迁移，后端也无需 0011。用 `git merge-tree` 对代码提交预演，#79 的 7e5eace 和 #81 的 0085023 无代码冲突。#75 的 ResourceDataSource.kt 与原 master 已有冲突，本单未改该文件。没有合并或运行这些分支的组合。

服务端仍按当前账号、成员关系和操作分别授权。桌面进入页面时先核对身份和范围，停留期间每 15 秒复查，收到同步失联或撤权信号立即收起。已导出的文件由用户自行管理，应用不提供离线打开副本的入口。上传或恢复失败后，在当前页面点「重试本次上传」或「重试本次恢复」会沿用操作键。重新选择文件会发起新操作。客户端不持久化重试键、文件源路径或临时传输地址。

## 截图

[从任务打开资料](task.png) · [仍有引用时的提示](protected.png) · [恢复后版本历史](history.png) · [离线收起](offline.png)
