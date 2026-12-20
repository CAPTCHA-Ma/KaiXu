# AI 使用报告 · 模拟微信演示应用与完整功能验证及答辩操作指南

2026-12-20 · [#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120) · [#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121) · [演示应用与操作指南 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F120-mock-wechat-demo-and-guide)

## 关联 Issue 和 PR

- 关联 Issue：[#120](https://github.com/CAPTCHA-Ma/KaiXu/issues/120)、[#121](https://github.com/CAPTCHA-Ma/KaiXu/issues/121)（对应工作区来源动态与微信/Canvas 联调收口批次）。
- 关联 PR：工作分支 `feat/120-mock-wechat-demo-and-guide` 面向 `master` 提交的收口 PR。

## 使用工具及用途

- 工具：AI 编码助手（Antigravity）。
- 用途：整理与脱敏已验收的模拟微信多账号群聊演示应用至 `scripts/mock-wechat-demo/`，编写无头标准库单元测试，撰写面向跨电脑演示同学的《完整功能验证与现场答辩操作指南》，并执行本机只读桥接端到端冒烟测试与隐私边界核查。

## AI 产出及采用范围

本次仅新增或更新演示脚本、单元测试与文档，**零改动 `apps/`、`services/` 与 `contracts/`**：

- `scripts/mock-wechat-demo/`：
  - `mock_wechat_chat.py`：纯标准库 `tkinter` 模拟微信多账号群聊应用（5 个虚拟账号 + 4 个演示群 + 退出/重置、双层隔离 `state/` vs `snapshot/demo-wechat-export.json`、`kaixu-wechat-v1` 原子导出、同名附件自动附加 `_HHMMSS` 时间戳防撞、重置清空 `received/`）。
  - `启动模拟微信群聊.bat`：Windows 双击启动脚本，优先调用仓库 `services\api\.venv\Scripts\pythonw.exe` / `python.exe`，便携复制时回退系统 `pythonw` / `python` / `py -3`。
  - `push-demo-message.ps1`：基于 `$PSScriptRoot` 的 PowerShell 辅助推消息脚本。
  - `cache/软工终稿提交清单.md`、`cache/答辩演示分工表.txt`：两份纯脱敏演示种子附件。
  - `.gitignore`：忽略运行期目录 `state/`、`snapshot/`、`received/`、`__pycache__/`、`*.pyc` 及运行期附件副本。
  - `README.md` 与 `test_mock_wechat_chat.py`：目录说明与 5 项隔离无头 `unittest` 用例。
- `scripts/README.md`：补充 `mock-wechat-demo/` 目录索引。
- `docs/04-testing/120-demo-walkthrough.md`：完整环境准备、一键启动命令、模块 A–E 逐项功能验证、5 分钟现场答辩动线与常见问题速查表。
- `docs/08-ai-and-contributions/120-demo-walkthrough-and-mock-wechat.md` 与 `docs/08-ai-and-contributions/README.md`：留痕报告与台账记录。

## 人工审查和修正了什么

- 逐文件核查源码、批处理脚本、PowerShell 脚本与操作文档，确认全部路径使用 `BASE_DIR = pathlib.Path(__file__).resolve().parent`、`$PSScriptRoot`、`%~dp0` 或通用占位符（如 `<仓库目录>`、`C:\Users\<用户名>\Documents\KaiXu-Demo-WeChat-Pack`），不含任何本机绝对用户名路径、PAT、令牌、真实微信号、学号或运行期快照/聊天记录。
- 对照 `apps/client/desktopApp` 与 `services/api/src/kaixu_api/local_bridge/` 源码逐条核验操作手册中的环境变量（`KAIXU_API_URL`、`KAIXU_BRIDGE_TOKEN`、`KAIXU_WECHAT_EXPORT`、`KAIXU_WECHAT_CACHE`、`KAIXU_RECEIVE_DIR`）、HTTPS 协议前提、按钮文案及错误提示，确保与当前 `master` 实际行为一致。
- 为 `启动模拟微信群聊.bat` 增加仓库虚拟环境优先探测逻辑，并使 `.gitignore` 精准放行两份种子附件同时忽略运行期新生成的附件副本，避免演示操作污染 `git status`。

## 实际执行的验证及结果

- 单元测试：`python -m unittest discover -s scripts/mock-wechat-demo -p "test_*.py" -v`，使用 `tempfile.TemporaryDirectory()` 全隔离运行，**5/5 通过**（覆盖陈同学快照隔离与禁泄教研室内部群、张老师/李同学/退出登录投影与 `snapshotVersion` 变化、发附件写缓存与 SHA-256、历史重名与 `received/` 同名防撞后缀、`reset_demo()` 恢复状态并清空 `received/`）。
- 本机桥接端到端冒烟：在临时虚拟环境与临时目录中直连 `kaixu_api.local_bridge.app.create_bridge` 与 `MockChatModel` 执行 ASGI 回环验证，确认 `POST /v1/WECHAT/status` 返回 `READY` / `demo_student_chen` / 64 位 `snapshotVersion`、`groups` 仅返 3 个群、切换张老师发附件后陈同学查询被 `403` 拦截、切回陈同学后 `snapshotVersion` 更新并按指定成员过滤拉取、`receive` 返回 `200 VERIFIED` 且落盘 SHA-256 一致、重复接收返回 `409 FILE_EXISTS` 不覆盖、`reset_demo()` 清空 `received/`，退出码 0（`BRIDGE_SMOKE_OK`）。
- 仓库红线核验：`git status`、`git diff --check`、`git diff --exit-code origin/master -- apps services contracts` 及敏感词/个人路径扫描全部通过，零生产代码改动、零运行期文件残留。

## 待人工复核的内容

- 由非作者审核者核对本 PR 差异、文档可读性、隐私边界与 GitHub Actions 检查结果后再按授权合并。
- 由演示同学在新 Windows 演示机上按 [完整功能验证与现场答辩操作指南](../04-testing/120-demo-walkthrough.md) 走查一遍实机分屏演练。
- [AI 使用与贡献台账](README.md)。
