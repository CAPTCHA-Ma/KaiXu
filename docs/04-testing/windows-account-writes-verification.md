# Windows 账号业务写入与同步验证

关联 [#71](https://github.com/CAPTCHA-Ma/KaiXu/issues/71) 和 [工作区同步验证](workspace-room-sync-verification.md)。

## 复现

在仓库根目录使用已安装本项目依赖的 API 虚拟环境、JDK 和 Android SDK。联调脚本自动分配本机端口并创建临时 SQLite 数据库。测试注册随机账号，打开两个独立设备会话和 Room 文件，结束时清理临时库。无需修改正式服务地址或登录个人账号。

```powershell
& services/api/.venv/Scripts/python.exe scripts/verify_workspace_sync.py
Set-Location apps/client
.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:testDebugUnitTest :androidApp:assembleDebug
```

Gradle 依赖已缓存时，两条测试命令都可以追加 `--offline`。此开关只限制 Gradle 获取依赖，联调依然会访问本机 API。

## 验证记录

2026-12-15 在 Windows 上使用本仓库 FastAPI 和临时 SQLite。联调调用桌面客户端的 DesktopSession、AppGraph 与 Room 数据源。界面由桌面测试单独覆盖。未执行 Docker、生产部署、两台物理机或 Android 与 Windows 跨端互操作测试。

共享层 250 项、桌面 144 项、Android 10 项共 404 项全部通过，无跳过。Android Debug 构建成功。下表两组联调均通过，脚本通过 Ruff 静态与格式检查。Kotlin 增量缓存关闭异常时，Gradle 自动回退至完整编译并成功。

| 入口 | 核对内容 |
| --- | --- |
| verifyWindowsWrites | 断网期间创建项目、个人和项目任务、固定事件、私人时段及文本资料，重开数据库后补传，第二设备每页拉取一条并核对估时和引用 |
| verifyWindowsWrites | 第二设备改截止日期、完成和重开任务、编辑事件和时段、修改资料，再删除个人任务、事件及资料，取消时段，第一设备连续同步两次 |
| verifyWindowsWrites | 两端基于同版本编辑，后提交的一端保留草稿并提示待处理，已接受版本保持不变 |
| verifyWorkspaceSync | 登录与刷新、响应丢失、依赖重放、账号隔离、共享成员、撤权后停止上传、退出后保留离线修改 |
| AccountSyncTest、WorkspaceDetailsScreenTest | 事务回滚、旧回执与后续修改、私人时段所有权、撤权、账号任务估时输入和入队 |

## 数据边界

- 账号库在同一事务中保存业务行和待提交命令。个人任务和私人时段进入本人范围，项目任务、项目事件、链接和文本资料进入所属工作区。时段备注不会出现在共享任务载荷里。
- 任务预计用时可共享，个人剩余时间从本人快照读取。本机提醒、原文摘录、来源地址、锁定状态、专注历史及本机文件不上传。账号事件只支持单次事件，附件只展示资料信息。
- 同步冲突保留本地修改并显示待处理。当前没有逐字段合并界面。缺少服务器版本的旧本地记录不会被自动补传或覆盖。
