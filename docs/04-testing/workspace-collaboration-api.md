# 阶段 B 在线协作验证

[Refs #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [#45](https://github.com/CAPTCHA-Ma/KaiXu/issues/45) · [ADR-011](https://github.com/CAPTCHA-Ma/KaiXu/blob/c250ac1b/docs/adr/ADR-011-workspace-stage-b-collaboration.md) · [本机预览用法](../../services/api/src/kaixu_api/modules/collaboration/README.md) · [AI 使用报告](../08-ai-and-contributions/11-workspace-collaboration-api.md)

## 服务端实测

2026-12-13，Windows、Python 3.13.5，基于 master `dac6483` 的 `9909bec`。使用独立测试库与正式鉴权入口注册甲、乙、丙，无预置成员或直接授权。每轮使用新的随机邮箱与密码。并发测试另用两个新账号。服务端保存原操作的动作、主体、项目、参数摘要、必要的资格和邀请标识，审计不含邀请明文。阶段 A 的冻结读取接口及快照仍只使用原 DTO。

| 检查 | 实际结果 |
| --- | --- |
| `uv run --directory services/api --locked ruff check .` 及 `git diff --check` | 通过 |
| `uv run --directory services/api --locked pytest -q` | SQLite 全量 43 项通过，1 条已有 Starlette TestClient 弃用提示 |
| PostgreSQL 17.12，仅回环，SCRAM 认证，`alembic upgrade head`、`alembic check` | 空库经 0001–0004。首次检查发现 0002 定义的三元唯一约束名和 pg_trgm 索引缺少对应 ORM 元数据。按原迁移补齐后无差异，没有重建旧索引。 |
| Uvicorn + PostgreSQL，`uv run --directory services/api --locked python tests/check_local_collaboration.py <临时端口>` | 真实 HTTP 全流程及接受与撤销竞争通过。以下 requestId 来自本轮，未保存响应正文或邀请令牌。 |
| 事务失败 | SQLite 在接受、退出已经 flush 后注入回执写入失败，503 后资格、待接受邀请、范围版本均回滚，接受以原键重试成功。存在未覆盖的模块表时确认返回 503，仍为 PERSONAL。 |

复验请将 `KAIXU_DATABASE_URL` 指向一次性 PostgreSQL 库，账号具备安装 pg_trgm 权限，用同一环境从 services/api 目录运行 `uv run --locked alembic upgrade head`、`uv run --locked alembic check`、`uv run --locked uvicorn kaixu_api.main:app --host 127.0.0.1 --port 8000 --timeout-keep-alive 65 --no-access-log`。另一个终端运行上表回环脚本，端口填 8000。脚本会注册新账号和写入记录，不在生产环境执行。迁移遵循单向规则，应用回退与备份恢复见上方用法。

## 真实请求节选

项目 `7ba2ce3c-cee8-4236-8363-830117017383`，甲私有课程关联项目，乙为受邀人，丙从未获权。初态项目 v1，新增两个任务后逐页展示，甲作出确认后 v2，乙编辑成功后 v3。成员变动只推进范围版本。

| 操作 | 结果 | requestId |
| --- | --- | --- |
| 预览后新增任务，再用旧 revision 确认 | 409 SNAPSHOT_CHANGED | req_3b0f3f3b02614a83 |
| 只传错业务版本 | 409 VERSION_CONFLICT | req_8ef106fe20ee4689 |
| 重新预览并确认、首次签发 | 200 SHARED、201 | req_62eee7190eb44fd0、req_a45ee7df2cbd45eb |
| 乙接受，丙重用 | 200 PRIVATE、409 INVITATION_USED | req_71edd34877bb4be7、req_716901c9e8454595 |
| 乙 push 改说明，按 limit=1 拉首页 | 200 APPLIED、200 PRIVATE | req_62c6c9ec56ed4a10、req_b0786ae5637f48cd |
| 甲移除乙，乙持原游标拉下一页 | 204、403 MEMBERSHIP_REVOKED | req_5d0973543f324b6f、req_16b61cc30b354f1d |
| 乙重放 push | 200，单项 REJECTED / MEMBERSHIP_REVOKED，必须重新对账 | req_7c56272931c64832 |
| 新邀请再加入、延迟移除旧资格 | 200、409 MEMBERSHIP_CHANGED | req_62d44d2a31d244c9、req_928298676b5742f8 |
| 乙退出、原键重试 | 204、403 MEMBERSHIP_REVOKED | req_c6aa40c815694ca7、req_3bcf6553597a46ef |
| 另一项目并发接受、撤销 | 200、409 INVITATION_USED，仅一个生效 | req_24f2c803746e4610、req_cd711f75283440a7 |

## 组合复验

2026-12-13，集成 `master 6a1fcb0` 中的 #49、#46、#44 后，在代码提交 `ad145d1` 上复验。保留上面的首轮记录，以下为本次新增结果。

| 范围 | 证据 |
| --- | --- |
| 契约与回归 | `uv run --project services/api --locked python scripts/check_stage_b_contract.py` 通过 38 次合成交换。SQLite 全量 57 项通过，仍有同一弃用提示。实测 HTTP 交换同时用阶段 B 契约和 FastAPI 导出模型验证，覆盖八项协作和四项冻结读取。首轮发现三个 204 误带 JSON 类型头，本版已明确返回无正文、无 Content-Type 并回归。旧路径误传的令牌在应用日志和 Problem 中做遮蔽。 |
| PostgreSQL 17.12 | 在一次性独立数据库逐例安装 citext、pg_trgm，以临时数据库配置替换测试的 SQLite 地址，运行 `test_collaboration.py` 全部 8 项通过。两种加锁顺序下，先撤权则乙的同步写被拒、项目 v2，先编辑则保留 v3，二者最终均失权。另以迁移库复跑 Uvicorn 回环脚本，接受 200、并发撤邀 409 的请求编号分别为 req_765cc29c8c964a29、req_7c8999bf94564905。 |
| 旧库升级失败与恢复 | 新隔离库迁至 0003，用注册和工作区 API 创建账号与项目。在该库创建与新索引同名的临时测试表，升级 0004 在建索引时失败。确认 Alembic 仍为 0003、新邀请表不存在、原项目读取结果完全不变。移除冲突表后升级至 0004，check 无差异，原项目可确认和邀请，接受后 revision 为 3。此项验证事务回滚，没有运行不受支持的降级。 |
| Windows 桌面 | JBR 21.0.9、Gradle 8.13，`uv run --project services/api --locked python scripts/verify_workspace_sync.py --offline` 通过。这里的 offline 仅禁止 Gradle 下载依赖。第一次使用脚本默认的 SQLite 服务端，第二次用临时启动器改为已迁移的 PostgreSQL 连接并跳过建表，两次都通过相同的 [Room 回环断言](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/CollaborationSmoke.kt)。设置 JAVA_HOME 和 JBR_HOME 为本机 JBR 21 目录，首次下载依赖时省略 --offline。 |

桌面甲通过用例创建课程、项目、任务并同步。乙先建立自己的同名项目，接受邀请后按 limit=1 下载，两个 ID 同时可读，私人课程为 PRIVATE 且本地无课程外键。乙显式 CLEAR 返回 403 FORBIDDEN，KEEP 改说明后甲看到 v3 和原课程。乙离线编辑后关闭账号库，甲在此期间移除乙。乙重开后首次对账即清除授权范围、任务、outbox 及进度，没有尝试 push，自己的同名项目保留。乙用新邀请获得新资格，下载甲的已确认版本，再本人退出，受限范围再次清除。此为桌面会话和 Room 集成测试，协作管理请求通过测试内的 HTTP 客户端发起，未验收图形界面。

## 验收边界

- W11-08/09/10/13/14/18 已覆盖现有工作区与任务的服务端路径。移除或退出后仅乙的已知范围进入 revokedScopeKeys，丙没有撤权提示。详情 404、批内拒绝不触发清库。共享历史、其他范围和甲的课程保留。成员显式 CLEAR / SET 已随 [#46](https://github.com/CAPTCHA-Ma/KaiXu/pull/46) 纳入服务端回归。
- W11-12 仍需 Android 真机安装可登录的在线只读版本，配桌面同账号独立会话，验证断网、恢复、前台重读、换号、页间失权与无业务缓存。W11-16 的来源、共同事件、资料和个人执行数据还需各模块提供同步模型、范围版本和本人脱链入口。当前只公开已同步的项目及任务，未验证生产代理、追踪系统或外部日志。
- 交接不在八个操作内。仍需交接发起、接受及取消的已确认接口，真实交接后再验新旧所有者的权限与私人课程投影。未执行非作者审核，#11 保持开启。
