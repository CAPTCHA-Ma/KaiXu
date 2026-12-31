# Windows 客户端

桌面端支持本地空间和账号空间。用户可在工作区维护课程、项目和资料，在任务详情中拆分阶段，再到日历按周安排时段。登录后，个人时段及关联阶段可在同一账号的 Android 端查看。

## 从哪里读代码

- [Main.kt](src/main/kotlin/com/kaixu/desktop/Main.kt) 打开窗口。[DesktopAppContainer](src/main/kotlin/com/kaixu/desktop/app/DesktopAppContainer.kt) 管理账号、数据库和在线服务。
- [DesktopNavigation](src/main/kotlin/com/kaixu/desktop/presentation/navigation/DesktopNavigation.kt) 负责页面切换。桌面界面和窗口行为在本模块实现，排程规则和数据读写见 [shared](../shared/README.md)。
- [DesktopSession](src/main/kotlin/com/kaixu/desktop/sync/DesktopSession.kt) 处理服务连接和凭据。开发时默认访问本机，安装包使用构建时指定的 HTTPS 地址。

## 选择桌面运行时

自定义标题栏使用 JBR API。要在 Windows 上启动、测试和打包，可按以下步骤配置 JBRSDK 21。

1. 从 [JetBrains 官方发行页](https://github.com/JetBrains/JetBrainsRuntime/releases) 下载与本机系统、架构匹配的 **JBRSDK 21**，优先选择不附带 JCEF 的普通版本。Windows 常用 `windows-x64`；不要下载仅运行时的 `jbr` 或 `fastdebug` 包。
2. 解压到固定目录，确认根目录包含 `release`，且 `bin` 下包含 `java`、`javac`、`jlink`、`jpackage`（Windows 为 `.exe`）。Android Studio 自带 JBR 可能缺少打包工具，可用于启动验证，但完整打包应使用 JBRSDK。
3. 配置本机路径，二选一：用户级 Gradle 属性 `jbrHome`，或环境变量 `JBR_HOME`。属性优先于环境变量。路径必须指向 SDK 根目录，不能指向 `bin`；不要把本机路径写进仓库。

推荐在用户目录的 `.gradle/gradle.properties` 中加入以下一行（Windows 路径使用正斜杠，无需引号）：

```properties
jbrHome=C:/Dev/Java/jbrsdk-21
```

也可以在 PowerShell 中为当前终端设置（替换为实际解压路径）：

```powershell
$env:JBR_HOME = 'C:\Dev\Java\jbrsdk-21'
```

IDE 中将 Project SDK 和 Gradle JDK 选择为这个 JBRSDK 21，并重新同步 Gradle。设置环境变量时如果 IDE 已经运行，需要重启 IDE 才能读取新值；使用用户级 Gradle 属性则不依赖这一步。推荐通过 Gradle 的 `:desktopApp:run` 启动；直接运行 `Main.kt` 时，须另外确认运行配置的 JRE。

在客户端根目录执行（PowerShell）：

```powershell
.\gradlew.bat -PdesktopOnly=true :desktopApp:desktopRuntimeInfo
.\gradlew.bat -PdesktopOnly=true :desktopApp:run
```

第一条命令应显示预期的 `java.home`、`java.vendor = JetBrains s.r.o.` 和 Java 21 版本。`gradlew --version` 显示的是 Gradle 的 Java，不能替代这项检查。

先按[交付指南](../../../docs/07-delivery/README.md)设置 HTTPS 服务地址，再在 Windows 上检查打包运行时：

```powershell
.\gradlew.bat -PdesktopOnly=true :desktopApp:createDistributable
.\gradlew.bat -PdesktopOnly=true :desktopApp:runDistributable
.\gradlew.bat -PdesktopOnly=true :desktopApp:packageMsi
```

桌面运行、测试和打包优先使用指定的 JBRSDK。编译目标为 Java 21。Linux 和 macOS 使用 `./gradlew`，Windows 安装包需在 Windows 上制作。

## 界面测试

在客户端根目录运行 `.\gradlew.bat -PdesktopOnly=true :desktopApp:test`。自动化流程在 Ubuntu 的 Xvfb 中运行，使用 Noto CJK 字体。报告和截图保存在 GitHub Actions 的 `client-test-results` 中，保留 7 天。

本次打包和联调结果见 [M4 验收报告](../../../docs/07-delivery/m4-verification.md)。
