# AI 使用报告 · Windows 候选预览

2026-12-17 · CNnx686 · K12 · [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81) · [#99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99) · [Windows 综合 PR #107](https://github.com/CAPTCHA-Ma/KaiXu/pull/107)

## 工具与采用范围

Codex 在 Orca 中通过 Git 与 GitHub CLI 核对第三轮验收和变更范围，依据[固定契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/81-local-bridge.md)修改桌面来源页面、消息选择状态、入箱请求白名单及详情展示，并编写合成回环、Compose 测试和验证记录。使用 Gradle、JDK 21 与 JBR 21 执行 Windows 验证。

纳入[附件专项 AI 使用报告](81-candidate-files.md)所述 Windows 附件贡献，补充硬链接失败的用户提示及清理检查。在独立归档中使用 Python 3.13、uv、Alembic、Uvicorn 和 SQLite 运行固定后端与本机桥接。测试端口由操作系统分配，外部来源使用合成样例。未使用真实群聊、凭据、学号、个人文件或既有桥接。未改 Android、Room 结构或服务端。

## 核验与待办

产品范围与批次见 [#99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)。AI 对照契约区分标题的 UTF-16 单元与正文的 Unicode 码点，将正文换行统一为 U+2028 后再确认，并将群消息详情与 Canvas 富文本分开处理。实际运行范围、结果与未验项见[Windows 验证记录](../04-testing/windows-candidate-preview/README.md)。

Windows 综合专项 56 项通过、2 项按开关跳过。两次分别配对 #103 固定提交和合入后的主线服务端，均以隔离数据库执行 0015，按真实桌面路径验证确认、回读、下载、接收与文件冲突。AI 复核 CI 报告并比对主线，记录共享任务权限用例的失败位置。同步含 #109 的主线后，对照测试归档和合入提交的 Git 树，Windows 共享模块 265 项通过，桌面 225 项通过、4 项按开关跳过，推送和 PR 检查通过。未将回环替身或合成上游记为真实设备验证。

本报告未代填人工审查结论。待非作者核对逐条授权、取消和重试、账号隔离、附件访问权限与文件保存边界，真实平台行为须另行授权验证。
