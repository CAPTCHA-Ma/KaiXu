# KaiXu 模拟微信群聊演示应用（`scripts/mock-wechat-demo`）

纯 Python 标准库（`tkinter`）实现的极简模拟微信多账号群聊演示应用，用于在 Windows 电脑上**零风控、零真实隐私、不触碰真实微信进程或本地数据库**地联调与现场演示 KaiXu 的微信工作区多源动态能力。

完整环境准备、功能验证与 5 分钟答辩演示动线见 **[KaiXu 完整功能验证与现场答辩操作指南](../../docs/04-testing/120-demo-walkthrough.md)**。

## 目录结构

| 文件 / 目录 | 职责 |
| --- | --- |
| `mock_wechat_chat.py` | 多账号群聊演示应用主程序（5 个虚拟账号 + 4 个演示群 + 退出登录 + 重置），支持双层隔离与 `kaixu-wechat-v1` 原子快照导出 |
| `启动模拟微信群聊.bat` | Windows 双击启动脚本（优先调用仓库 `services\api\.venv\Scripts\pythonw.exe` / `python.exe`，便携复制时回退系统 `pythonw` / `python` / `py -3`） |
| `push-demo-message.ps1` | PowerShell 辅助脚本，用于无界面场景下向当前 `snapshot/demo-wechat-export.json` 原子追加一条新演示消息 |
| `cache/` | 脱敏演示种子附件目录（内含 `软工终稿提交清单.md` 与 `答辩演示分工表.txt`；运行期发送的新附件会同步至此并被 `.gitignore` 忽略） |
| `test_mock_wechat_chat.py` | 无头标准库 `unittest` 单元测试，覆盖多账号权限隔离、登出状态、附件摘要与防撞名后缀、重置清空 `received/` |
| `.gitignore` | 忽略运行期生成的 `state/`、`snapshot/`、`received/`、`__pycache__/`、`*.pyc` 及运行期附件副本，避免污染 `git status` |

## 与 KaiXu 一起启动

本地演示脚本 `kaixu-walkthrough.py demo` 使用 `--receiver demo_student_chen`，窗口标题分别显示发言账号和接收账号。桥接读取 `snapshot/walkthrough-receiver.json`，只包含陈同学可见的群。切到张老师发送班级通知后，可直接在工作区刷新，无需切回陈同学。点击退出会暂停接收，选择任一模拟账号恢复。原有 `snapshot/demo-wechat-export.json` 仍按当前发言人导出。

单独运行下面的程序时，接收账号随登录账号切换，适合测试账号不一致的拦截行为。

## 快速启动

1. **方式一（直接在仓库运行）**：双击 `启动模拟微信群聊.bat`，或在终端执行：
   ```powershell
   python scripts\mock-wechat-demo\mock_wechat_chat.py
   ```
2. **方式二（便携演示包）**：将整个 `scripts/mock-wechat-demo` 文件夹复制到演示电脑固定磁盘（如 `C:\Users\<用户名>\Documents\KaiXu-Demo-WeChat-Pack`）后双击 `启动模拟微信群聊.bat`。
3. 首次启动会自动在同级目录生成 `state/chat-server-state.json`（内部模拟服务端状态，KaiXu 绝不读取）与 `snapshot/demo-wechat-export.json`（仅包含当前登录账号可见群与消息的只读投影）。
4. 演练结束后点击模拟微信右上角 **「重置」** 即可一键恢复初始群消息、清空 `received/` 并切回默认账号 **陈同学（`demo_student_chen`）**。

## 运行单元测试

```powershell
python -m unittest discover -s scripts/mock-wechat-demo -p "test_*.py" -v
```
