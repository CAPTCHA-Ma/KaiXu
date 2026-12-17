# AI 使用报告 · Windows 候选预览

2026-12-17 · CNnx686 · K12 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [#99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99) · [Windows 综合 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F81-99-candidate-preview)

## 工具与采用范围

Codex 在 Orca 中通过 Git 与 GitHub CLI 核对第三轮验收和变更范围，依据[固定契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/81-local-bridge.md)修改桌面来源页面、消息选择状态、入箱请求白名单及详情展示，并编写合成回环、Compose 测试和验证记录。使用 Gradle、JDK 21 与 JBR 21 执行 Windows 验证。

纳入[附件专项 AI 使用报告](81-candidate-files.md)所述 Windows 附件贡献，补充硬链接失败的用户提示及清理检查。在独立归档中使用 Python 3.13、uv、Alembic、Uvicorn 和 SQLite 运行固定后端与本机桥接。测试端口由操作系统分配，外部来源使用合成样例。未使用真实群聊、凭据、学号、个人文件或既有桥接。未改 Android、Room 结构或服务端。

## 核验与待办

产品范围与批次见 [#99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)。AI 对照契约区分标题的 UTF-16 单元与正文的 Unicode 码点，将正文换行统一为 U+2028 后再确认，并将群消息详情与 Canvas 富文本分开处理。实际运行范围、结果与未验项见[Windows 验证记录](../04-testing/windows-candidate-preview/README.md)。

本报告未代填人工审查结论。待非作者核对逐条授权、取消和重试、账号隔离、附件访问权限与文件保存边界，真实平台行为须另行授权验证。
