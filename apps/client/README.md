# Windows 和 Android 客户端

两个客户端共用 Kotlin 业务代码，各自维护 Compose 界面和 Room 数据库。Windows 可单独使用本地空间。Android 首次启动需要登录，联网后按账号同步。

| 模块 | 主要职责 | 入口 |
| --- | --- | --- |
| [desktopApp](desktopApp/README.md) | 工作区管理、任务拆解、周排程、资料与来源 | [Main.kt](desktopApp/src/main/kotlin/com/kaixu/desktop/Main.kt) |
| [androidApp](androidApp/README.md) | 日程、任务、阶段查看和移动端操作 | [MainActivity.kt](androidApp/src/main/kotlin/com/kaixu/android/MainActivity.kt) |
| [shared](shared/README.md) | 业务规则、数据访问、同步与可复用的 ViewModel | [公共源码](shared/src/commonMain/kotlin/com/kaixu/) |

## 工作时段如何同步

以在电脑上修改工作时段为例。客户端先把改动和待提交操作一起保存。手机在下次同步时拉取本人可见的变化。

```mermaid
sequenceDiagram
    participant W as Windows
    participant L as 电脑上的 Room
    participant S as FastAPI
    participant A as Android
    W->>L: 保存时段、阶段关联和待提交操作
    W->>S: 核对权限和版本，提交操作
    S-->>W: 返回回执或冲突
    W->>L: 记录结果，保留待处理的冲突
    A->>S: 核对同步范围并拉取个人数据
    S-->>A: 工作时段及 stageIds
    A->>A: 更新账号库，显示阶段和步骤
```

服务端的 `me` 范围包含本人时段。项目成员从共享范围读取任务和进度，收不到其他成员的时段。`stageIds` 为空数组表示明确清空关联。旧服务端响应缺少该字段时，客户端保留本地关联。

Room 当前为 v17。升级和分库规则见[本地数据源](shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/README.md)和[账号会话](shared/src/commonMain/kotlin/com/kaixu/core/session/README.md)。

## 启动和检查

在 Android Studio 或 IntelliJ IDEA 打开本目录。使用 JDK 21，Windows 建议设置 `JBR_HOME` 指向 JBRSDK 21。默认构建还需要 Android SDK 36。只运行桌面端时，`-PdesktopOnly=true` 可以省去 Android SDK。

```powershell
.\gradlew.bat -PdesktopOnly=true :desktopApp:run
.\gradlew.bat :androidApp:assembleDebug
.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:testDebugUnitTest
```

桌面界面测试需要图形会话。服务端和模拟器地址见[本地运行](../../README.md)，正式包的域名与签名要求见[部署指南](../../docs/07-delivery/README.md)。依赖版本集中在 [libs.versions.toml](gradle/libs.versions.toml)，改动发布行为时同步更新[变更记录](../../CHANGELOG.md)。
