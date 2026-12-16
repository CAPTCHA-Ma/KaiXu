# #81 后端增量核验记录

2026-12-16 · CNnx686 · K12/P1 · [本轮验收项](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7771914318) · [ADR-081](../adr/ADR-081-local-bridge.md) · [Windows 分享操作](../../services/api/src/kaixu_api/local_bridge/README.md)

以 [master 39c68e6](https://github.com/CAPTCHA-Ma/KaiXu/commit/39c68e6c0424b963e9c6073f7459c9353440ba14) 为基线。Windows、Python 3.13.5、锁定依赖。仅使用合成来源、临时库、回环和 MockTransport。未更改 OpenAPI、数据库、登录、入箱或桌面进度契约。

## Canvas

[课程与预算实现](https://github.com/CAPTCHA-Ma/KaiXu/commit/f699fffdf90d320a350ddbfa80eb18c269a14ac3) · [并发与取消](../../services/api/tests/test_canvas_pool.py) · [数据库核验](../../services/api/tests/test_intake_adapters.py)

每次获取共用一个 HTTPX 客户端，连接数和并发课程数上限均为 4。不同账号和任务不共享 Cookie。单课顺序仍为课程本体、作业、测验、公告，单课分页仍依次读。多课按选课顺序汇总，计分测验优先、可选模块 403/404 的脱敏统计和同源 HTTPS 限制沿用原规则。单课或课程发现不会获得四路加速。

[合成基准](../../services/api/tests/check_canvas_pool.py)使用临时受信证书、本机 Uvicorn HTTPS、每次响应等待 100 ms。相同代码分别启动 1 和 4 个课程任务，各用一个冷连接池。四门课共 16 次 GET，按上游看到的客户端端口计数，校验两组输出完全相同。

| 运行 | 串行 | 并行 | 串行 / 并行峰值 | 串行 / 并行 TCP 连接数 |
| --- | ---: | ---: | ---: | ---: |
| 首轮 | 2.386 s | 0.590 s | 1 / 4 | 1 / 4 |
| 复验 | 1.942 s | 0.580 s | 1 / 4 | 1 / 4 |

计时仅覆盖 `fetch_canvas`，不含数据库、桌面和公网。真实同济站点上轮验收由 Issue 记录，本轮未使用真实 PAT，不能据此推算实盘耗时。

- 八课乱序完成仍保持输出顺序，峰值为 4。八课 40 个响应中作业 ID 重复、分页且使用 gzip 分块，按去重前对象与解压后字节计费。499 个和 4,194,303 字节同时通过，任一达到 500 或 4,194,304 抛出 CanvasLimit。
- 请求前复核活动状态。在途请求长时间无返回时，协调协程每 0.5 秒尝试复核一次。失权、超限、取消和外层协程取消均等待在途任务退出。已发给上游的请求无法撤回。
- 四课先成功入箱 8 条。下轮前三课返回不同内容，末课分别模拟阻塞后取消、对象超限、字节超限和 401。均无部分写入，保留凭据、上次成功时间和原降级信息。取消不报失败，两类上限映射 SOURCE_LIMIT_EXCEEDED，失权映射 SOURCE_AUTH_FAILED。

## 实际 Uvicorn 和重复请求

[修复提交](https://github.com/CAPTCHA-Ma/KaiXu/commit/f5dd7a2e1179bf998f70702412432bd59b049a46) · [回环测试](../../services/api/tests/test_retrieve_uvicorn.py) · [原入队函数](https://github.com/CAPTCHA-Ma/KaiXu/blob/39c68e6c0424b963e9c6073f7459c9353440ba14/services/api/src/kaixu_api/modules/intake/router.py#L295-L339) · [原状态字段](https://github.com/CAPTCHA-Ma/KaiXu/blob/39c68e6c0424b963e9c6073f7459c9353440ba14/services/api/src/kaixu_api/modules/intake/router.py#L53-L85)

真实 TCP、HTTPX、FastAPI、独立 SQLite，使用测试开关和合成适配器。Redis 未开启，未验生产限流或 PostgreSQL。生产仍先按用户和来源限 5 次/60 秒，再判断 5 分钟内的活动 jobId 是否复用。

| 场景 | 实测 |
| --- | --- |
| 四个并发首次 POST | 基线 202、500、500、500。SQLite 未执行行锁，三个版本冲突抛 StaleDataError。冲突后回滚再查询本人来源，修复后四次 202、一个 jobId、一次执行。已变化且不再活动时返回冲突，不补派。 |
| 重复点击及空闲 | 活动期间复用。终态后立即点击和空闲 25 秒后再点击都返回 202 和不同的新任务，服务端 keep-alive 为 5 秒，客户端保留期限 60 秒，观察到新 TCP 流。四次点击均带同一个 Idempotency-Key，执行三次，最终一个候选。 |
| 202 已决定但响应不确定 | 测试层暂缓发送响应头，真实客户端读取超时。GET /status 仍可见 RUNNING 和 jobId，放行后 IDLE、成功时间更新，未补发 POST，仅执行一次。 |

`:retrieve` 没有操作键回执，终态重发可能新建任务。响应不确定时先读状态、对照版本和成功时间，不能仅凭一次 IDLE 判断请求一定没有到达。状态没有百分比、完成数或 queuedAt。未复现桌面未发出 POST 的现象，SQLite 竞争不能证明桌面连接问题的根因。桌面重连、原文和进度由客户端另验。

## 微信 · 主动分享可用，真实直读受阻

[导入提交](https://github.com/CAPTCHA-Ma/KaiXu/commit/466f73f2fa5e052b82e0569cce2f377852271b06) · [隐藏窗口回归](../../services/api/tests/check_wechat_share.py) · [桥接回归](../../services/api/tests/test_local_bridge.py)

- 隐藏的 Windows Tk 窗口注入合成选中文件与文字，模拟拒绝时无输出，确认后生成专用快照并清空消息及附件输入。未读取系统剪贴板、微信数据或真实附件。未实测资源管理器快捷方式和手机或电脑微信的实际分享。
- ASGI 测试从空快照添加两个群和成员，核对按备注筛选、指定发送者过滤、上海时间、重复分享去重和按标识更新。导入与接收均核对大小和 SHA-256 或 MD5，改动内容后拒收，恢复后核对接收内容与 SHA-256。越目录、冲突账号或发送者、外部导出和模拟替换失败均未覆盖原文件。
- 仅支持用户确认的可见选择。无平台标识时由用户指定固定别名。未提供获授权且有文档的个人微信直接读取接口或可验证的官方结构化导出样例，无法据快照证明登录、全量成员、历史消息或来源真实性。未接触进程内存、解密材料、受保护客户端库或发送能力。QQ 与 UI 自动下载未改动。本批保持 #81 打开。

## 复验

从 `services/api` 执行。前一轮全量 137 项通过，另有 Starlette TestClient 依赖弃用警告 1 项。新增 3 项微信测试后收集 140 项，其中本机桥接、并发和 Uvicorn 专项 25 项通过。最终提交以 PR 的 API tests and OpenAPI 检查为准。Ruff、锁文件、OpenAPI 和提交空白检查通过。

```powershell
uv sync --locked
$env:KAIXU_ENV = 'test'
$env:KX_TEST_IDLE_SECONDS = '25'
uv run --locked pytest -q
uv run --locked python tests/check_canvas_pool.py
uv run --locked python tests/check_wechat_share.py
uv run --locked ruff check .
uv lock --check
uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml
git diff origin/master --check
```

窗口脚本需要 Tk。CI 的 Uvicorn 快速回归默认空闲 2 秒，服务端窗口为 1 秒。
