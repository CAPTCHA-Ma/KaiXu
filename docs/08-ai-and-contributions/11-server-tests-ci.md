# #11 阶段 A 服务端 CI 使用报告

2026-12-11（纽约），负责人 CNnx686。[Issue #11 分期决定](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194) · [PR #42](https://github.com/CAPTCHA-Ma/KaiXu/pull/42)

## AI 使用声明

使用 Codex 阅读阶段 A 验收记录、测试夹具和现有客户端工作流，编写[服务端 PR 工作流](../../.github/workflows/server-tests.yml)，核对工具版本与权限，执行检查并整理记录。采用范围限于工作流、报告和台账。服务端实现、测试、锁文件和冻结契约保持原样。

## 验证与人工复核

- 在 Windows 上以 CPython 3.13.5、uv 0.11.19、`KAIXU_ENV=test` 执行[阶段 A 的五条命令](../04-testing/workspace-sync-server-stage-a.md#本地复测)。锁定依赖安装成功，pytest 37 项通过，Starlette TestClient 使用 httpx 触发 1 条弃用提示。Ruff、锁文件检查、openapi-spec-validator 0.7.2 校验均通过。
- 本地核对了触发路径、只读权限、检出凭据设置、Action 提交和命令。以 #41 分支为目标的[首次 Ubuntu 作业](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48930818997/job/150492380264)在 `20cb114` 上通过，pytest 同为 37 项通过、1 条提示。最新提交与运行链接见 [PR #42 的验证结果](https://github.com/CAPTCHA-Ma/KaiXu/pull/42)。测试使用临时 SQLite 和夹具，真实 PostgreSQL、Redis 与跨端联调另行验收。
- 项目负责人已确认分期并暂缓正式 Milestone。工作流的触发范围、权限、依赖来源及运行日志待非作者复核。人工修正与正式批准以 PR 评审记录为准。
