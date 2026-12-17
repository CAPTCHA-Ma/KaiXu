# K12 / K11 第二轮服务端验证

2026-12-16，Windows、Python 3.13.5、PostgreSQL 16.8、Uvicorn 0.56.0。Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7793235214)、[#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80#issuecomment-7793236226)。[固定契约](https://github.com/CAPTCHA-Ma/KaiXu/commit/26ed2bc84965afe66bd482daee098fb21df5924b) · [PR #97 与最终检查](https://github.com/CAPTCHA-Ma/KaiXu/pull/97) · [AI 使用报告](../08-ai-and-contributions/81-80-round-two.md)

## 复验入口

在 `services/api` 使用独立测试环境与合成记录。执行 `uv sync --locked`、`uv run --locked pytest -q`、`uv run --locked ruff check --no-cache .`、`uv lock --check` 与 `git diff --check`。本地 150 项通过，仅一条 Starlette TestClient 与 httpx 的弃用提示。Ruff、锁文件和空白检查通过。最新提交的 CI 链接记录在 PR。可单独运行下表的测试文件。

| 用例 | 已核对 |
| --- | --- |
| [删除与重建](../../services/api/tests/test_delete_source.py) | SQLite 显式开启外键，PostgreSQL 使用实际迁移。匿名 401、他人及重复删除 404、本人 204 空体。跨账号同外部账号隔离。原连接与凭据消失，进行中任务的活动检查失效，重建后迟到的成功或失败均未写回。 |
| [候选审核](../../services/api/tests/test_delete_source.py) 和 [本机入箱](../../services/api/tests/test_local_batch.py) | 保留全部五种状态和正式任务。来源及候选游标仍可续读，切换账号或筛选拒绝旧游标。列表、详情、忽略重放中的 sourceId 为空。删除后仍可确认待办与处理字段变更。已删连接无法重放入箱，重建后原键不能跨连接使用。新键同版本复用候选，新版本指回同一任务。 |
| [本机桥接](../../services/api/tests/test_local_bridge.py) | 合成 OneBot 和授权快照。按群名、群 ID 或成员群名片进行大小写无关查询，验证分页前筛选、空白、256/257 字符、游标绑定，核对名片缺失、昵称和备注共存。消息接口仍拒绝 query。 |
| [附件](../../services/api/tests/test_attachment_versions.py) 和 [迁移](../../services/api/tests/test_attachment_migration.py) | 两账号、两实例，普通上传的来源为 null。恢复事务 flush 后注入失败，历史、当前指针和回执未改变。同键并发恢复仅生成一个新版本，异参拒绝。再次恢复取直接选择的版本，旧回执重放重新计算 isCurrent。失权后旧票据、恢复及重放均拒绝。 |

### PostgreSQL 升级与必要回退

1. 新建仅监听回环的独立临时库。设置 KAIXU_DATABASE_URL，先 `uv run --locked alembic upgrade 0012_source_warnings`，再升至 `0013_private_session_state`。使用 [b33321b](https://github.com/CAPTCHA-Ma/KaiXu/commit/b33321b9479cb844b2c73882727f52b868304384) 旧服务注册合成账号，创建项目资料、上传两个不同文件并恢复 v1 为 v3。
2. `uv run --locked alembic upgrade head`，`heads` 和 `current` 均为单头 0014_attachment_restored_from。查询 information_schema.columns 确认新增一个可空 integer，旧三行均为 NULL。核对 pg_constraint 中候选指向来源的外键未配置级联删除，凭据外键为 ON DELETE CASCADE。
3. 仅在一次性库执行 `uv run --locked alembic downgrade 0013_private_session_state`，确认只移除新增列，然后重新升级到 head。每步检查 v1/v2/v3 文件字节与当前指针一致。已有新恢复记录时回退会丢失该列数据，须先备份。0013 本身仅支持向前迁移。
4. `uv run --locked alembic check` 首次发现 [0006](../../services/api/migrations/versions/0006_resources_tables.py) 创建的 ix_resource_name_trgm 未在 ORM 声明。补齐 PostgreSQL 专用索引元数据后复验无待生成操作，未删除或重建索引。
5. 将 K11_TEST_DATABASE_URL 和 K12_TEST_DATABASE_URL 指向上述已迁移测试库，`uv run --locked pytest -q tests/test_delete_source.py tests/test_attachment_versions.py` **6 项通过**。新进程重新登录旧账号，检查旧版三个来源字段仍为空，从 v3 恢复的 v4 返回 3，重放相同。按票据下载 v1 至 v4，逐字节核对为 old1、old2、old1、old1。

### 连接、重试与证据边界

在 PowerShell 设置 `$env:KX_TEST_FULL_IDLE='1'`，运行 `uv run --locked pytest -q tests/test_write_uvicorn.py`，**2 项通过**。默认 CI 缩短空闲窗口以加快回归。测试使用三个独立 HTTPX 客户端与一个真实 Uvicorn 回环服务，绕过系统代理。连接池到期时间设为 95 秒，超过服务端 65 秒。通过比较同一客户端各次响应的 network_stream 对象确认复用或重连。

| 请求 | 预热后空闲 6 秒，复用 | 再空闲 66 秒，重连 |
| --- | --- | --- |
| PATCH 来源凭据 | 200，版本 2 | 新操作 200，版本 3 |
| POST :ingest | 200 | 原键原参 200，相同候选 ID，仅一条 |
| POST invitations | 201 | 原键原参 200，同一邀请 ID，仅一条，未重发邀请码 |

另在第三次 PATCH 已提交后阻塞响应。客户端读取超时后查状态见版本 4，服务端共收到三次 PATCH。无幂等回执时不能从超时推断写入失败。应用入口默认 65，环境 72，显式参数 80 覆盖环境，低于 65 拒绝。另拦截 Uvicorn CLI 解析后的 run 参数，裸命令为 5，进程环境设 17 得 17，显式 65 得 65。见[部署命令](../../services/api/README.md#本地运行)。

从正式入口启动进程时将 UVICORN_TIMEOUT_KEEP_ALIVE 设为 5，命令行传 65，实测空闲 6 秒后复用原连接。在独立 PostgreSQL 库中临时增加阻止删除的外键，删除返回 409，来源、加密凭据与候选关联均保留。解除测试约束后同一来源删除返回 204，历史候选的 sourceId 为空。

以上仅验证服务端等待窗口与测试客户端的行为。请求未出现在应用日志，尚不能区分桌面连接池、网络或反向代理提前关闭等因素。原实盘故障及其根因、真实桌面客户端重试、生产代理和真实平台授权均未在本轮复现。微信名片依赖上游授权快照，未验证客户端数据库直读。

### QQ 独立调研结论

独立调研在禁用网络的隔离环境中运行三个 Windows 程序，均止于首次配置。另行执行的 17 次合成请求显示，[旧 Lagrange 的历史续页](https://github.com/LagrangeDev/Lagrange.Core/blob/625e9b29268c94feddaa64d57287b622b5bb2293/Lagrange.OneBot/Core/Operation/Message/GetGroupMessageHistoryOperation.cs#L19-L37) 与当前桥接不兼容，桥接可能将 [go-cqhttp 的 20 条短页](https://github.com/LagrangeDev/go-cqhttp/blob/b8893b52d984f18d0a87e086f03dd89e5969351c/coolq/api.go#L1297-L1326) 误判为末页，遗漏更早的消息。所查候选均缺少可独立核验的群文件来源 SHA-256。真实扫码、群与文件接收未验，暂不选替代方案。另见 [Lagrange 官方说明](https://lagrangedev.github.io/Lagrange.Doc/v2/)。

### OpenAPI

用 `uv run --locked python -c "from kaixu_api.main import app; import json; open('runtime-openapi.json','w',encoding='utf8').write(json.dumps(app.openapi()))"` 导出到测试目录。实际导出 80 个路径、102 项操作，检查 DELETE 无请求体、204 无 content，AttachmentView.restoredFromVersionNo 为 integer 或 null。用 `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator` 分别校验导出文件及 `../../contracts/openapi-first-integration.yaml`，均通过。独立回环桥接使用单独的 JSON 契约。
