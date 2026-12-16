# AI 使用报告 · Windows 来源再次获取与候选预览

2026-12-16 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [PR #94](https://github.com/CAPTCHA-Ma/KaiXu/pull/94) · CNnx686 · K12/P1，GitHub 未设 Milestone

- **工具与用途**　Codex 按[派单](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7771914318)核对既有任务契约、构造断线回环、实现桌面修改、编写自动化测试并整理截图。使用本机 Git、GitHub CLI、JBR 21.0.9、Gradle 与固定 API 的隔离测试环境。
- **采用范围**　[实现和测试](https://github.com/CAPTCHA-Ma/KaiXu/commit/74d7ad2cba620dd7a8c7c62406d018cd4ee7e348)仅改桌面获取请求、状态、计时和候选显示。桌面新增 jsoup 1.21.2 解析内存字符串。沿用服务端协议、轮询、取消和账号挂载保护，没有修改后端、数据库、Android 或全局 HTTP 行为。
- **复核和修正**　既有实盘反馈与后端重试边界来自项目派单。AI 复查发现复用连接在交接时断开可以复现相同症状，未据此认定现场根因。未采用遇错重发方案。核对截图后将短于 1 秒的结果显示为「不足 1 秒」，补测作为链接标题显示的 URL、预格式文本和独立 HTTP 错误响应。以上均属自动化和 AI 检查。
- **验证结果**　[Windows 验证记录及合成截图](../04-testing/81-retry-preview/README.md)列出基线复现、实际命令、三轮 HTTP 计数、受理后断开、时钟、切换及已存选课回归。[PR #94 检查](https://github.com/CAPTCHA-Ma/KaiXu/pull/94/checks)与正文记录最终提交结果。
- **数据边界**　只使用合成账号、课程、正文、令牌和临时库，不读取个人 Canvas PAT、私有候选或本机已登录的微信。截图由测试直接捕获合成界面。
- **待人工核验**　尚无本批非作者审核或人工修正记录。需独立复核无重放边界、身份和任务隔离、脱敏展示，并由获授权者在实际网络验证立即及空闲后再次获取。主线合并、关闭事项、版本发布均未执行。
