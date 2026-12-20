# Android 应用装配与生命周期

`AndroidApp.kt` 是本端 Compose 根界面：取得宿主范围的 AndroidAppContainer，应用本端主题，再调用 AndroidNavigation。`AndroidAppContainer.kt` 继承 Lifecycle ViewModel，持有一份共享 AppGraph。

适宜存放根界面、宿主依赖容器，以及将来本端对公共依赖图的装配接线。这里允许知道具体依赖实现来完成装配，不在这里写任务校验、HTTP 端点或数据库查询。

仓储和 UseCase 随宿主容器复用；页面 ViewModel 随导航条目创建。不要在 Screen 的重绘过程中直接 new AppGraph，也不要把所有页面草稿放进宿主容器。

登录后才挂载账号库和 AppGraph。断网时继续使用当前账号库，任务改动和待同步操作一起落库。恢复联网后由 WorkspaceViewModel 调用共享同步模块上传并拉取。退出登录时关闭账号库，清除本机加密会话。最近一次通过服务器身份核验后 7 天内，进程重启可从加密会话恢复账号并挂载本机库。恢复前台且联网后立即同步，之后每 60 秒检查更新。
