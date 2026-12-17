# AI 使用报告 · Windows 来源再次获取与候选预览

2026-12-16 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) · CNnx686 · K12/P1，GitHub 未设 Milestone

- **工具与用途**　Codex 按[派单](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7771914318)核对既有任务契约、构造断线回环、实现桌面修改、编写自动化测试并整理截图。使用本机 Git、GitHub CLI、JBR 21.0.9、Gradle 与固定 API 的隔离测试环境。
- **采用范围**　[实现和测试](https://github.com/CAPTCHA-Ma/KaiXu/commit/78710d56e3dd8515e39607d5d41113497b29cac1)仅改桌面获取请求、状态、计时和候选显示。桌面新增 jsoup 1.21.2 解析内存字符串。沿用服务端协议、轮询、取消和账号挂载保护，没有修改后端、数据库、Android 或全局 HTTP 行为。
- **复核和修正**　既有实盘反馈与后端重试边界来自项目派单。AI 复查发现复用连接在交接时断开可以复现相同症状，未据此认定现场根因。未采用遇错重发方案。核对截图后将短于 1 秒的结果显示为「不足 1 秒」，补测作为链接标题显示的 URL、预格式文本和独立 HTTP 错误响应。以上均属自动化和 AI 检查。
- **验证结果**　[Windows 验证记录及合成截图](../04-testing/81-retry-preview/README.md)列出基线复现、实际命令、三轮 HTTP 计数、受理后断开、时钟、切换及已存选课回归。[PR #94 检查](https://github.com/CAPTCHA-Ma/KaiXu/pull/94/checks)与正文记录最终提交结果。
- **数据边界**　只使用合成账号、课程、正文、令牌和临时库，不读取个人 Canvas PAT、私有候选或本机已登录的微信。截图由测试直接捕获合成界面。
- **独立复验后修正**　对 [5a947eb](https://github.com/CAPTCHA-Ma/KaiXu/commit/5a947ebcb2d80c1653de2762a65e67f3084e8d08) 的独立测试发现折行锚文本暴露查询值、代码与比较式丢字，并建议复核通用 504。Codex 对照合成用例重现并[修正](https://github.com/CAPTCHA-Ma/KaiXu/commit/78710d56e3dd8515e39607d5d41113497b29cac1)，先判断整个链接标题，收窄 HTML 识别，未确认的 504 仅回读状态。新增真实入口和回环断言及两张脱敏截图。旧版 5 项定向检查有 3 项失败，修正后 9 项定向检查通过。详见[验证记录](../04-testing/81-retry-preview/README.md)。
- **复跑记录**　Windows 固定 API 联调首轮一次配置保存等待超时，原因未确认。原样复跑 JVM 257 项通过，来源专项 29 项通过、1 项独立桥接跳过。未给配置写入增加自动重试。
- **英文前缀复测**　根据对 [1cf87ea](https://github.com/CAPTCHA-Ma/KaiXu/commit/1cf87eabbcfba0754622f49798ff0f064846ad12) 的复验反馈，Codex 用两个新增断言重现折行与分段值残留，改为在[整段判定](https://github.com/CAPTCHA-Ma/KaiXu/commit/6363cb3006462df5b81fff3e80c4c70c9e40083a)通过后才渲染可读标题。含特殊分隔符的标题可能简化为「链接」。已核对[合成截图](../04-testing/81-retry-preview/prefixed.png)并复跑原输入、侧栏和 HTTP 探针。定向 10 项通过，来源专项含定向共 30 项通过、1 项桥接跳过，共享 JVM 257 项通过。此次未复现配置保存超时。
- **待人工核验**　尚无本批非作者正式批准。由原独立复验者核对新提交，并由获授权者在实际网络验证立即及空闲后再次获取。主线合并、关闭事项、版本发布均未执行。
