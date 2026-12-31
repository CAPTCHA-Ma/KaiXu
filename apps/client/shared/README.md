# 客户端共享库

`shared` 提供任务、工作区、排程和同步所需的业务规则与数据访问代码。页面、导航和窗口生命周期由两端各自管理。

| 源码目录 | 用途 |
| --- | --- |
| [commonMain](src/commonMain/kotlin/com/kaixu/) | 领域对象、用例、Room 表和迁移、同步逻辑、共享 ViewModel |
| [jvmAndroid](src/jvmAndroid/kotlin/com/kaixu/) | 两端共用的 JVM 实现，包括会话凭据的读写 |
| [jvmMain](src/jvmMain/kotlin/com/kaixu/) 与 [androidMain](src/androidMain/kotlin/com/kaixu/) | 桌面和 Android 各自的数据库创建入口 |
| [commonTest](src/commonTest/) 与 [jvmTest](src/jvmTest/) | 业务规则、旧库迁移、事务和跨设备数据合并测试 |

每台设备单独保存 Room 数据。登录后的账号数据通过服务端同步，独立本地空间只保存在原设备。同步过程与测试命令见[客户端总览](../README.md)。
