# Android 客户端

正式包为 `com.kaixu.android`，调试包沿用 `com.kaixu.demo`。两者使用不同的私有目录，换包前请核对[升级说明](../../../docs/07-delivery/README.md)。日程、任务、工作区和专注条支持查看阶段和步骤。阶段编辑与步骤勾选在 Windows 端完成。

首次使用、主动退出、离线授权失效或服务器拒绝身份后需要联网登录。最近一次成功核验身份后 7 天内可离线冷启动。登录前只显示账号入口。认证成功后挂载 `kaixu-account-<UUID>.db`，任务和日程始终使用同一个账号库。断网后仍可查看已缓存的日程和编辑任务。旧的独立数据库 `kaixu.db` 保持原样，不自动归入任何账号。

任务写入和待同步操作在同一 Room 事务中保存。登录、恢复前台、重连、在线写入和手动刷新都会触发同步。应用在前台且网络可用时每 60 秒请求一次账号同步，后台暂停轮询。客户端通过 `/sync/scopes` 核对权限和版本，通过 `/sync/push` 提交待同步操作，再通过 `/sync/pull` 分页拉取合并后的快照。断线后先查询未确认操作的回执。不同 ID 的任务分别保留，普通任务和单次固定日程更新会基于修改前、本机和服务器三个版本比较字段。不同字段可自动合并并在本轮追加一次提交。截止日期与精确截止时间、开始与结束时间分别成组比较。相同字段不同值、旧队列缺少基线或涉及删除等情况保留原有冲突处理。

构建时从 `KAIXU_API_URL` 读取服务根地址（HTTPS，路径 `/api/v1`）。调试包默认使用 `http://10.0.2.2:8000/api/v1`，Android Studio 模拟器可直接连接宿主机上监听 `127.0.0.1:8000` 的 Docker API，重启后无需 ADB 转发。若已设置 `KAIXU_API_URL`，构建时会优先使用它。正式包需要配置 HTTPS。不要把凭据放进服务地址。安装标识保存在应用私有设置中。登录令牌使用 Android Keystore 管理的密钥加密，绑定当前 API 地址，不保存密码。退出会清除离线登录信息。退出账号会关闭账号库，保留已同步的业务数据。详见 [W11-12 复验](../../../docs/04-testing/w11-12/README.md)。

登录后默认打开日程。可新建个人日程、调整单次时间、安排单个任务时段或标记完成。共享固定事件只读。任务先展示详情，按权限提供编辑和状态更新，只有独立任务提供删除入口。项目与课程以查看为主，允许有权限的成员新增任务。工作区管理、批量排程和重复规则维护留在桌面端。

## 入口与构建

[MainActivity](src/main/kotlin/com/kaixu/android/MainActivity.kt) 启动 AndroidApp，由 AndroidNavigation 管理页面。WorkspaceViewModel 挂载账号数据源，任务和日程共用该账号的 AppGraph。

在 [客户端目录](../README.md)执行 `.\gradlew.bat :androidApp:assembleDebug`。调试包默认使用 `com.kaixu.demo`，传入 `-PisolatedAndroidTest=true` 可改用独立的 `com.kaixu.demo.integration`。正式包的签名配置见[交付指南](../../../docs/07-delivery/README.md)。
