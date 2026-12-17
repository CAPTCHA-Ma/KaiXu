# ADR-081B Windows 写请求的连接和重试条件

2026-12-16 · [#81 定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7793235214) · 桌面实现待非作者审核

## 背景与约束

空闲后更新 Canvas 令牌、导入所选微信消息或首次生成邀请时，连接可能在提交与收取响应之间断开。客户端无法从 EOF 判断服务端是否已执行操作。[PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) 已为获取任务使用独立连接和只读核对。获取任务进入终态后再次提交可能新建任务。

## 备选方案

缩短客户端空闲时限或延长服务端保活可以减少两端时限不一致的情况，仍可能遇到中间代理关连接。每次写入单独建连会增加握手开销，但可以避免写请求取到上一轮的连接。读取继续使用原连接池。

## 决策与理由

1. 在 `DesktopApi.send` 中统一为 POST、PATCH、DELETE 新建 HTTP/1.1 客户端，调用结束即关闭。沿用 HTTPS 和本机回环限制、禁止重定向、5 秒建连和 15 秒请求时限。附件字节流仍走原传输方法。
2. 只有 JBR 21 报告响应头解析器未收到任何字节，且异常链包含 EOF 或连接重置，才考虑重连。解析器报告部分状态行、已收头后断流、超时、取消、TLS 错误、HTTP 错误及解析失败均不触发传输重试。运行时诊断格式变化时，默认停止重试。
3. 还需校验 UUID 幂等键以及请求方法与路由。允许的桌面调用包括 [本机确认入箱](../../services/api/src/kaixu_api/modules/intake/router.py)、[项目协作](../../services/api/src/kaixu_api/modules/collaboration/service.py)、[资料增删改](../../services/api/src/kaixu_api/modules/resources/router.py)、[预签和恢复](../../services/api/src/kaixu_api/modules/resources/attachments.py)。重连仅一次，复用原请求、原键和原正文。来源配置、来源删除和 `:retrieve` 不在重试列表。
4. 服务端只在首次创建邀请时返回明文。若同键回执只有邀请记录，界面提示先撤销再重新生成。不会自动创建第二条邀请。获取回执丢失后继续查状态与候选并跟踪活动任务。

## 影响与验证

此次调整不修改服务器协议、系统级连接参数、认证刷新规则、Room 或 Android。测试用动态回环端口区分请求次数和同键副作用次数，详见[验证记录](../04-testing/windows-round2/README.md)。
