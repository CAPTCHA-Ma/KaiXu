# Android 应用装配与生命周期

`AndroidApp.kt` 是本端 Compose 根界面：取得宿主范围的 AndroidAppContainer，应用本端主题，再调用 AndroidNavigation。`AndroidAppContainer.kt` 继承 Lifecycle ViewModel，持有一份共享 AppGraph。

适宜存放根界面、宿主依赖容器，以及将来本端对公共依赖图的装配接线。这里允许知道具体依赖实现来完成装配，不在这里写任务校验、HTTP 端点或数据库查询。

仓储和 UseCase 随宿主容器复用；页面 ViewModel 随导航条目创建。不要在 Screen 的重绘过程中直接 new AppGraph，也不要把所有页面草稿放进宿主容器。

本机任务与日程使用 AppGraph 和 Room。在线工作区使用宿主级 WorkspaceViewModel 与 AndroidAppContainer 的 SessionStore，返回本机或跨页面保留登录，退出账号、进程结束后重新认证。安装标识保存在本机，账号视图、凭据和未提交内容只在内存中保留。账号写入通过服务端接口完成，不能自动导入本机任务。
