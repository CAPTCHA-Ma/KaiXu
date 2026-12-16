# #81 阶段二后端与本机桥接核验

2026-12-16 · K12/P1 · [契约及合成交换样例](../../contracts/81-local-bridge.md) · [ADR-081](../adr/ADR-081-local-bridge.md) · [Windows 使用说明](../../services/api/src/kaixu_api/local_bridge/README.md)

## 验收范围

| 来源 | 已运行 | 仍受阻 |
| --- | --- | --- |
| Canvas | MockTransport 验证[课程接口](https://developerdocs.instructure.com/services/canvas/resources/courses)的请求、加密凭据复用、同源翻页、去重、选课、降级与取消 | 本次无获准同济账号和 PAT。实际课程权限、页签、完整拉取、暂停恢复、候选及 K06 联调未验 |
| QQ | 合成 OneBot、模拟群文件下载、回环端口实测。仅静态核对用户指定的 QQ-Collector-Web(1).zip 内 get_login_info、get_group_msg_history、message_seq 和 WebUI 登录动作名称，未解包运行 | 未获授权连接现有 NapCat。实际安装版本、扫码及刷新结果、群成员、历史、文件和暂停恢复未验。参考 [4.18.9 登录页记录](https://github.com/NapNeko/NapCatQQ/issues/1962) 与 [4.18.41 版本差异](https://github.com/NapNeko/NapCatQQ/issues/2136)，不能据此推断用户版本可用。缺只读接口、可信 SHA-256 或获准 HTTPS 主机时不接收 |
| 微信 | 合成 UTF-8 快照、临时目录、缓存与模拟下载。Windows PowerShell 解析脚本无语法错误。只使用用户明确指定的导出路径 | 没有获准的真实导出或可验证的可见下载控件。实际客户端版本、登录、交互下载、真实文件及暂停恢复未验。需用户提供授权快照与缓存；快照可读不代表客户端在线 |

## 自动化测试

从 services/api 执行。测试数据为合成账号、消息和文件。CI 仍需核对 PR 最新提交。

| 检查 | 证据 |
| --- | --- |
| C1/C2 | [test_intake_adapters.py](../../services/api/tests/test_intake_adapters.py) 覆盖本人、撤权、测试凭据、选课、课程主体与可选资源、重复记录、跨域及带令牌分页拒绝、字节与条数上限。发现和抓取共享操作内预算 |
| B1/B2 | [test_local_bridge.py](../../services/api/tests/test_local_bridge.py) 覆盖随机令牌、Host/Origin、登录头隔离、只读动作、四种异常、群与成员翻页、搜索、时间窗口、切群切号与取消、文件名、过期、歧义、校验和排他发布 |
| I1 | [test_local_batch.py](../../services/api/tests/test_local_batch.py) 重放合成契约，验证登录、用户及当前范围、显式确认、拒绝正文、暂停及撤权、同键及异参、候选版本与投影、200 条且 2097152 字节等值可接收，201 条或超一字节零写入 |
| 首轮 | API 全套 109 项通过，新增桥接 7 项独立通过。Ruff、uv lock --check、git diff --check 通过。最初旧测试期待无效课程范围先排队，改为按定稿在保存或拉取前拒绝；修正发现请求的模拟响应路径后复验 |
| 专项复验 | `uv run --locked pytest -q tests/test_local_bridge.py tests/test_intake_adapters.py tests/test_local_batch.py tests/test_intake.py` 37 项通过，包括跨分页 499/500 和 4194303/4194304、用户主动下载后摘要不符、历史分页及拒绝缺独立摘要的 QQ 文件 |
| 合并 #88 后 | Windows 全套 116 项通过（加五项边界测试前）。[a5a2290 服务端 CI](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/49780741671) 121 项通过、1 项既有 Starlette 测试客户端弃用警告，Ruff、锁与 OpenAPI 通过 |
| 最终补验 | 追加同账号替换微信快照后丢弃已校验临时文件、拒绝同一请求含多个 confirmed 字段。重新运行 test_local_bridge.py、test_local_batch.py，13 项通过。最终全量结果以 [PR #90](https://github.com/CAPTCHA-Ma/KaiXu/pull/90/checks) 当前提交为准 |

## 本机进程和数据库

- 在 Windows 以全新随机令牌启动独立的 `python -m kaixu_api.local_bridge`，仅配置合成登录页端口。netstat 仅见 127.0.0.1:17881 监听。缺令牌 401、跨域 403、伪 Host 403、合法 login 200 返回固定路径、OneBot 未配置 503。stdout/stderr 均为 0 字节。未打开任何真实登录会话，进程已停止。
- PostgreSQL 16.8 临时回环实例执行 `uv run --locked alembic upgrade 0010_fixed_event_recurrence`，写入合成用户和有 courseIds 的旧连接，再 `uv run --locked alembic upgrade head`。单一 head 为 0012_source_warnings，原显示名和范围保留，旧 warnings 为空，随后成功写入并读回 quizzes、403 和计数 1。实例已停止。

## 人工复核

在获准环境由用户发起登录和文件接收。核对桌面切换后无旧结果、明文或自动同步，受阻时提示可操作；同一选择重放仅有一个候选，撤权后重放拒绝。测试记录仅附版本、脱敏状态和计数。不得附带真实请求头、QR、URL 参数、原始聊天、联系人或文件。
