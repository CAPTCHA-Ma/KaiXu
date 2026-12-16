# K11 后端验证记录

2026-12-16，Windows、Python 3.13.5、PostgreSQL 16.8。关联 [#80](https://github.com/CAPTCHA-Ma/KaiXu/issues/80)、[#82](https://github.com/CAPTCHA-Ma/KaiXu/issues/82)、[PR #83](https://github.com/CAPTCHA-Ma/KaiXu/pull/83)。

## 自动化检查

工作目录为 `services/api`。先执行 `uv sync --locked`。

| 检查 | 实际结果 |
| --- | --- |
| `uv run --locked pytest -q` | 本地首轮 71 项通过。Starlette 对旧版 TestClient 使用 httpx 给出 1 条弃用提示。新增测试后的全量结果见 PR 的 API tests and OpenAPI。 |
| `uv run --locked pytest -q tests/test_resources.py tests/test_attachment_versions.py` | SQLite 6 项通过。覆盖同区关联、私有隔离、异常跨区引用过滤、删除任务、拒删回执与撤权，以及下列附件场景。 |
| `uv run --locked ruff check .`、`uv lock --check`、`git diff --check` | 均通过。 |
| `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator ../../contracts/openapi-first-integration.yaml` | 通过。同一工具校验 `create_app().openapi()` 导出的 JSON 也通过。 |

## PostgreSQL 实库

新建独立测试库，将 `KAIXU_DATABASE_URL` 指向该库，设置 `KAIXU_ENV=test`。执行 `uv run --locked alembic upgrade head`，实际从空库升级到 0009_invitation_membership。再将 `K11_TEST_DATABASE_URL` 指向同一测试库，执行 `uv run --locked pytest -q tests/test_attachment_versions.py`。此选项会向库中写入合成账号和测试附件，不自动建表或清空数据。实跑 3 项通过。

- 两个独立 FastAPI 实例使用同库与同一套临时签名密钥。同键并发 presign 返回同一编号和 ID，异参冲突。短流、超限、过期续签、20,971,520 字节完整上传和并发确认后仅有两条版本记录，当前指针只切换一次。
- 两账号各传一版。在恢复的数据库 flush 后注入异常，检查原历史、指针和回执。随后并发重试只生成一个 v3。逐版检查上传者、时间、摘要、当前标志和下载内容。上传到一半撤销成员后，旧票据、续签、确认与恢复均拒绝，所有者仍能下载。
- 写入符合旧表结构的已确认附件，核对原始时间、作者、字节和恢复后的新版本。

## 旧服务与跨重启实测

1. 从 `git archive f704f95 services/api/src` 导出原版服务端。在独立进程加载原代码，连接上面的实库，注册测试账号，创建私有工作区和 ATTACHMENT 资料。按旧版无幂等键 presign、PUT、complete 流程写入字节串 `old1` 和 `old2`，保存版本元数据与创建资料的幂等键，退出进程。
2. 通过 `pg_ctl restart` 重启独立 PostgreSQL。新 Python 进程加载本 PR，重新登录，按原键重放创建资料请求。核对真实创建者、旧附件 ID、时间和上传者。将 v1 恢复为 v3，逐版签发下载地址并比对内容。
3. 再次重启数据库，用第三个 Python 进程重新登录并下载全部版本。两轮按 v1、v2、v3 顺序得到 `old1`、`old2`、`old1`，当前指针均为同一 v3，旧创建回执重放成功。

以上进程通过 HTTPX ASGI 传输调用接口。断网隐藏和桌面、Android 缓存由客户端另验。#72 在 f19e83d 的 SyncProtocol.kt 仍需读取服务端真实创建者、引用和当前附件字段。
