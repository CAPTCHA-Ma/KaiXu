# K12 QQ 本机只读桥接 AI 使用报告与验证记录

> 历史记录。2026-12-18 [#115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) 已取代此方案。下列实现和测试链接指向下线前的版本。

2026-12-17 · CNnx686 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81)、[#110](https://github.com/CAPTCHA-Ma/KaiXu/issues/110) · [后端 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F110-qq-onebot)

## 使用与复核

- Codex 使用 Git、GitHub CLI 核对[产品定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7808591046)、基线与工作流，查阅 [NapCat 文件动作示例](https://github.com/NapNeko/NapCatQQ/blob/main/packages/napcat-onebot/action/example/FileActionsExamples.ts)。用 Python、uv、pytest、HTTPX 与 OpenAPI 校验器执行合成验证。
- 采用范围包括[分页与只读动作](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/services/api/src/kaixu_api/local_bridge/providers.py)、[受控接收](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/services/api/src/kaixu_api/local_bridge/files.py)、预览状态、回归用例、[操作说明](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/services/api/src/kaixu_api/local_bridge/README.md#qq)、[接口契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/contracts/81-local-bridge.md)及 [ADR-081](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/docs/adr/ADR-081-local-bridge.md)。无桌面、数据库或第三方软件变更。
- 产品已确认 #110 的选择范围和无摘要时的验收依据。AI 复查修正了短页夹具中误选的发送者，补测重叠页名片变化和不同上游响应间的摘要冲突。非作者尚待核对差异、凭据边界、取消、路径限制和无摘要时的风险，未记录人工批准或人工代码修正。

## 验证与追溯

在 Windows、Python 3.13.5、uv 0.11.19 的 `services/api` 目录执行，`KAIXU_ENV=test`。桥接使用 ASGI、MockTransport、临时目录、随机测试令牌与合成消息。未读取真实 QQ 授权材料、文件或群记录。

| 验收点 | 正常入口与观察结果 |
| --- | --- |
| 群历史 | [QQ 专项](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/services/api/tests/test_qq_bridge.py)通过 `/v1/QQ/messages` 请求 7 天历史。两页各 20 条再续一页，游标依次为初始、140、21。两端等值均保留，重叠去重，桌面分页得到 60、21、20 共 3 条。重复游标及 100 页耗尽均拒绝返回部分结果。 |
| 选择与接收 | `/v1/QQ/receive` 重查群、成员、消息与附件。已选的另一发送者、错误消息或附件均无法取得文件。无摘要的缓存文件 0、4、65537 字节均返回对应实算 SHA-256，白名单 HTTPS 独立下载通过，旧缓存同名不能替代。 |
| 安全失败 | 越界、UNC、非法名称、目录、硬链接、Windows 联接、大小不符或任一错误摘要均拒收。重复接收和原子发布竞争保留原文件。写入中 `cancel` 清除临时文件。[原桥接测试](https://github.com/CAPTCHA-Ma/KaiXu/blob/c4a1e228f32fa5a70d5b3fae3e611d6aaea79b76/services/api/tests/test_local_bridge.py)覆盖认证、只读白名单、切号切群与已有 HTTPS 行为。 |

- `uv sync --locked`、`uv run --locked pytest -q -rs tests/test_qq_bridge.py tests/test_local_bridge.py tests/test_local_batch.py` 通过，50 项通过、1 项跳过。当前 Windows 用户无创建符号链接权限，符号链接及链接父目录由 Linux CI 复验，Windows 目录联接在本机通过。
- `uv run --locked pytest -q -rs` 首轮 191 项通过、1 项跳过，Starlette TestClient 报 HTTPX 弃用警告。补充两项回归后的最终全量与三项 Actions 结果见关联 PR。
- `uv run --locked ruff check .`、变更 Python 文件的 Ruff 格式检查、`uv lock --check`、`uv run --locked python ../../scripts/check_stage_b_contract.py` 和 `git diff --check` 通过。用 `uvx --from openapi-spec-validator==0.7.2 openapi-spec-validator` 分别校验 `kaixu_api.main.app.openapi()` 导出的 81 路径 JSON 和 `../../contracts/openapi-first-integration.yaml`，均通过。独立本机桥接未新增服务端路径。

## 真实环境待验

合入后由产品与主人在已授权的 Windows 环境核对 NapCat v4.18.42 登录状态、群与名片、短页续读、所选附件实际缓存位置、接收内容及取消。无上游摘要时，受控来源、文件名与精确长度无法独立证明等长内容未被替换。以上合成结果不代表真实 QQ 已验收，#81 和 #110 保持开放。
