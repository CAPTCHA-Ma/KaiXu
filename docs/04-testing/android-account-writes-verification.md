# Android 应用级会话与业务写入验证（#69）

2026-12-15，基于 master 的 d978837。范围对应[双端接入方案](../03-design/system-design/09-client-server-integration-plan.md)中的 Android 侧。Windows 客户端和服务端业务实现未改动。

## 环境与证据边界

- Android API 37 模拟器。使用 MainActivity 和正式 AndroidWorkspaceApi，通过 adb 操作 Compose 页面。仅调试包名增加 .integration，避免替换已有安装。没有调用 syncProbe。
- Windows 通过临时 Gradle 测试入口调用 DesktopApi、DesktopSession、AppGraph、AccountSync 及真实桌面 Room。验证桌面数据层，未操作 Windows 图形界面。
- Docker Desktop 已手动暂停，本轮在本机启动 FastAPI 测试实例，使用独立临时 SQLite 库和测试签名密钥。未验证 PostgreSQL、Redis、生产 HTTPS 或发布签名。
- 普通 debug 包构建成功。WorkspaceViewModelTest 10 项、AccountApiTest 6 项通过，0 项失败。联调按开发阶段分次执行，最终普通包另行编译和运行单元测试。

## 双端实测

| 操作 | 实际结果 |
| --- | --- |
| Windows 随机账号创建 WinProject 与 WinTask，连续同步两次 | Windows 读取一条 TODO，Android 登录后显示 WinTask v1 |
| Android 改期到 2027-01-15，开始、暂停、恢复和结束专注 | 改期 v2，专注创建 201、后续变更与回读均 200 |
| Android 完成 WinTask 并新增 AndroidTask | Windows 两轮同步后仅有两条任务。WinTask 为 COMPLETED 且日期一致，AndroidTask 为 TODO |
| Android 重开 WinTask | Windows 再次两轮同步，WinTask 为 TODO，日期保留，记录数仍为 2 |
| 第二会话将任务改为 ConcurrentEdit，Android 用旧版本提交 WinTaskLocal | PATCH 返回 409，Android 展示服务器 v5 及可重新载入的本地草稿 |
| 返回本机再进入在线工作区 | 无需重新登录。设备列表可读，撤销当前设备返回 204，回到登录页 |
| 个人时段、快速录入、项目邀请 | 时段由 08:00–09:00 改为 08:15–09:15；候选创建 201、回读 200；接受邀请 200、退出项目 204 |
| 新用户注册、新建项目、主动退出 | 注册 201、身份核验 200、项目详情 v1、退出 204 |

断网中断写入、并发 401 刷新、丢失回执及重复点击使用模拟传输做单元测试。未做公网弱网或长时间后台保活测试。Android 进程结束需要重新登录，未提交编辑没有跨进程恢复承诺。

## 复测方法

在 apps/client 下运行单元测试和普通构建。

~~~powershell
.\gradlew.bat :androidApp:testDebugUnitTest :androidApp:assembleDebug
~~~

使用隔离的开发 API 和模拟器时，两端配置同一服务地址。下面假设本机 API 已监听 18669 端口。

~~~powershell
$env:KAIXU_API_URL = 'http://127.0.0.1:18669/api/v1'
adb reverse --no-rebind tcp:18669 tcp:18669
.\gradlew.bat -PisolatedAndroidTest :androidApp:installDebug
adb shell am start -n com.kaixu.demo.integration/com.kaixu.android.MainActivity
~~~

使用合成账号，在 Windows 登录并新建项目和任务。Android 从“在线工作区”登录同一账号，按表中顺序验证，Windows 在每次回读前手动同步两次。冲突测试在 Android 已打开任务后，从另一会话先修改同一记录。时段与邀请需提前准备一条未取消的本人工作时段和另一账号的共享项目邀请。复测结束后退出账号，卸载隔离包并移除本次 adb 转发。
