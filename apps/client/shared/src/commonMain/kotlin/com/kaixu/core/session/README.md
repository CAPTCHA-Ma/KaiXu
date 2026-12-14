# 桌面账号会话边界

[SpaceContext](SpaceContext.kt) 记录空间、模式、账号和本次挂载序号。桌面启动先打开原有 local/kaixu.db。认证模块向 `KaiXuWindow(sessionEvents = …)` 提供按顺序交付的 `Flow<String?>`。每次登录、换号或重新绑定都发一次服务确认的 user.id 或 GET /me 的 id，同账号重登也要发送。只有显式退出发 null。不要把超时、401 或服务故障解释为退出或撤权。令牌留在认证模块。

`DesktopAppContainer` 只用规范化 UUID 选择 accounts/<UUID>/kaixu.db，不复制独立库。每个 `DesktopSpace` 拥有单独的页面、订阅作用域、AppGraph 和 LocalDataSources。退出或换号先撤下旧页面，拒绝新调用，已接收的写入在原库执行完再关库。打开失败保持锁定。窗口关闭等待同样的收尾过程。

后续同步模块应捕获发起请求时的 `DesktopSpace`，在其 `scope` 中订阅，通过 `publishIfCurrent(space)` 发布回调。持久化必须走同一个 `space.sources.writeTransaction`，禁止在回调到达时重新查询当前账号来选择写入库。

默认会话流为空。暂未接入真实登录、服务器授权、业务与队列原子写入、回执或安卓账号入口。
