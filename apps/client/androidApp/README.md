# Android 客户端

首次使用、主动退出、离线授权失效或服务器拒绝身份后需要联网登录。最近一次成功核验身份后 7 天内可离线冷启动。登录前只显示账号入口。认证成功后挂载 `kaixu-account-<UUID>.db`，任务和日程始终使用同一个账号库。断网后仍可查看已缓存的日程和编辑任务。旧的独立数据库 `kaixu.db` 保持原样，不自动归入任何账号。

任务写入和待同步操作在同一 Room 事务中保存。登录、恢复前台、重连、在线写入和手动刷新都会触发同步。应用在前台且网络可用时每 60 秒请求一次账号同步，后台暂停轮询。客户端通过 `/sync/scopes` 核对权限和版本，通过 `/sync/push` 提交待同步操作，再通过 `/sync/pull` 分页拉取合并后的快照。断线后先查询未确认操作的回执。不同 ID 的任务分别保留，普通任务和单次固定日程更新会基于修改前、本机和服务器三个版本比较字段。不同字段可自动合并并在本轮追加一次提交。截止日期与精确截止时间、开始与结束时间分别成组比较。相同字段不同值、旧队列缺少基线或涉及删除等情况保留原有冲突处理。

构建时从 `KAIXU_API_URL` 读取服务根地址（HTTPS，路径 `/api/v1`）。调试包默认使用 `http://10.0.2.2:8000/api/v1`，Android Studio 模拟器可直接连接宿主机上监听 `127.0.0.1:8000` 的 Docker API，重启后无需 ADB 转发。若已设置 `KAIXU_API_URL`，构建时会优先使用它。正式包需要配置 HTTPS。不要把凭据放进服务地址。安装标识保存在应用私有设置中。登录令牌使用 Android Keystore 管理的密钥加密，绑定当前 API 地址，不保存密码。退出会清除离线登录信息。退出账号会关闭账号库，保留已同步的业务数据。详见 [W11-12 复验](../../../docs/04-testing/w11-12/README.md)。

登录后默认打开日程。可新建个人日程、调整单次时间、安排单个任务时段或标记完成。共享固定事件只读。任务先展示详情，按权限提供编辑和状态更新，只有独立任务提供删除入口。项目与课程以查看为主，允许有权限的成员新增任务。工作区管理、批量排程和重复规则维护留在桌面端。

| 目录或文件 | 适宜存放的内容 |
| --- | --- |
| `src/main/kotlin/com/kaixu/android/` | 本端启动与应用代码，包名和目录对应 |
| `app/`（上述源码根内） | AndroidApp 根界面、AndroidAppContainer 宿主依赖容器 |
| `presentation/`（上述源码根内） | 页面、Route、导航、组件、主题及本端特有状态和 ViewModel |
| `build.gradle.kts` | 本端依赖、编译与应用 ID、SDK、签名等配置 |

启动关系是 MainActivity → AndroidApp → AndroidNavigation。WorkspaceViewModel 挂载账号数据源并管理同步，任务和日程使用该账号的 AppGraph。不要在 Activity、Window 或 Screen 中直接发业务请求。

本端页面可以与桌面完全不同；只有交互流程相同才共用 ViewModel。不要复制 shared/domain 的标题、日期、权限规则或 shared/data 的仓储实现。需要宿主参与的平台能力可在这里实现公共接口并注入；纯库级平台驱动也可放 shared 的平台源集。

Manifest、应用资源、安装权限与 Activity 接入放本模块。Android 图标和 strings.xml 可放 src/main/res，当前页面文字仍在 Kotlin 中。构建命令：在客户端根目录运行 ./gradlew :androidApp:assembleDebug。真机返回键、旋转和进程恢复需要另外验收。

详见 [客户端总览](../README.md) 和 [本端源码说明](src/main/kotlin/com/kaixu/android/README.md)。
