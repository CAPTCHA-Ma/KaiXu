# K12 第三轮服务端验证与追溯

2026-12-17 · CNnx686 · [#81 第三轮](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7796925569) · [变更 #99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99) · [PR #103](https://github.com/CAPTCHA-Ma/KaiXu/pull/103) · [决策](../adr/ADR-081-local-bridge.md) · [AI 报告](../08-ai-and-contributions/81-confirmed-files.md)

[固定契约 7e98a68](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/81-local-bridge.md) · [合成 JSON](../../contracts/examples/81-candidate-files.json) · [服务端实现](https://github.com/CAPTCHA-Ma/KaiXu/commit/ccda9c9709b826329022204d2a53594293cc3c02)

## 变更验收

| 需求与场景 | 操作和证据 | 可观察结果 |
| --- | --- | --- |
| FR-I01、FR-I02 · #99 场景 1，显式确认 | [微信、QQ 入箱测试](../../services/api/tests/test_local_batch.py)使用合成勾选记录，向本人有效来源提交 confirmed 和正文，检查入箱、列表、详情及重放 | 仅 JSON true 通过。4000 个补充平面字符成功，4001 个、控制字符、HTML 和本机路径整批 422。空值回退 title。列表省略原文，详情展示脱敏正文，同键改正文返回 409，新键产生新版本，稳定键不变。其他用户不可见。旧定位缺失或与群、消息散列不符为 null。 |
| FR-I06 · #99 场景 2，Canvas 候选 | [Canvas 测试](../../services/api/tests/test_canvas_files.py)覆盖作业、测验、公告，混入相对路径、重复文件、异源、异课和变化的签名 | 仅合法文件入箱，相同 ID 保留一条。变更签名不改变版本。数据库、差异、历史回执、返回头和 HTTP 调试日志中均未发现合成签名值。 |
| FR-I06 · #99 场景 2，下载授权 | 本人下载后更换选课、暂停、撤权和删除。另测匿名、跨用户、错误文件 ID、锁定、隐藏、上游失权、异常目的地及重定向 | 本人成功取得样例字节。只有课程元数据 API 收到 PAT。文件请求及跳转均不附带授权头和 Cookie。不满足本地关联时不访问上游。重新选课后未开始下发的旧操作返回 JOB_CHANGED。 |
| FR-I06 · #99 场景 2，传输失败 | 命中 20971520 字节、超一字节、伪报长度、短读、无长度与模拟 ASGI 客户端中断 | 等值可下载。开流前声明超限返回 413。实际超限或短读在开流后中断，无正常结束帧，连接释放。上游媒体类型不透传，响应固定为二进制附件并使用安全 UTF-8 文件名。 |
| FR-I02 · #99 场景 2，本机接收 | [回环桥接测试](../../services/api/tests/test_local_bridge.py)及合成样例中的 receive | 文件只经本机桥接。按当前范围查原消息、附件，核对大小及摘要，成功返回 VERIFIED。FILE_EXISTS 只证明同名，不能据此宣称内容已核验。无定位和超窗不能绕过授权。 |

用户是否主动勾选、二次确认、未勾选记录是否没有发出、候选排版与保存位置均需由桌面实测核对。服务端只能核对收到的批次与授权。服务端不接收聊天文件字节。上表使用合成账号、HTTPX MockTransport 和临时文件，不证明真实同济 Canvas、微信或 QQ 已验收。未批准的外部存储域名和未知下载路径会被拒绝。

## 复验步骤

在 `services/api` 设置 `KAIXU_ENV=test`，Windows、Python 3.13.5。用隔离临时库运行，禁止使用生产数据库或真实聊天。

1. `uv sync --locked`、`uv run --locked pytest -q tests/test_local_batch.py tests/test_canvas_files.py` 共 17 项通过。早期全量运行时一项 Uvicorn 测试在启动的 5 秒等待内超时，单独复跑 `uv run --locked pytest -q tests/test_retrieve_uvicorn.py` 三项通过。全量命令为 `uv run --locked pytest -q`，最终提交上的结果见 [PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/pull/103/checks)。
2. `uv run --locked ruff check .`、`uv lock --check`、`git diff --check` 通过。
3. 运行下列命令，运行时 81 个路径与首轮冻结契约均通过校验。核对 422 错误、content 最大长度、confirmed 常量、列表及详情定位字段、下载二进制类型。

```powershell
uv run --locked python -c "import json,tempfile,pathlib; from kaixu_api.main import app; (pathlib.Path(tempfile.gettempdir())/'kaixu-81-third-openapi.json').write_text(json.dumps(app.openapi()),encoding='utf8')"
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator "$env:TEMP/kaixu-81-third-openapi.json"
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml
```

## 旧库升级

使用仅监听回环、随机口令的独立 PostgreSQL 16.8。先 `uv run --locked alembic upgrade 0014_attachment_restored_from`。写入 1 个合成账号、101 条审核版本为 1 的 Canvas 候选和 1 条审核回执，正文、标题、差异及回执均含同一合成签名标记。再执行 `uv run --locked alembic upgrade head` 至 [0015](../../services/api/migrations/versions/0015_scrub_source_content.py)。

| 核对项 | 结果 |
| --- | --- |
| 候选行数、正文或字段或差异仍含标记的行数、版本之和 | 101、0、101 |
| 回执行数、仍含标记的行数 | 1、0 |
| `uv run --locked alembic check` | 无待生成操作 |

临时库已关闭。SQLite 回归另验证迁移重复执行不改变标识。此次为不可逆的内容脱敏，无结构变更。部署时停止旧写入进程再升级，回滚应用也不能从已脱敏的库恢复原签名。

## QQ 边界

协调方提供的独立调研结果显示，QCE 合成导出缺少完整群名册、稳定附件标识和可信摘要，桥接合成短页存在漏读。本轮保留 OneBot，未启用 kaixu-qq-v1。默认 7 天窗口之外，用户需重新选择并验证当前有效范围，候选 ID 不授予读取权限。真实 QQ 登录、群历史与文件接收仍未验收。
