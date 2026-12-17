# K12 第三轮服务端 AI 使用报告

2026-12-17 · CNnx686 · Refs [#81](https://github.com/CAPTCHA-Ma/KaiXu/issues/81)、[#99](https://github.com/CAPTCHA-Ma/KaiXu/issues/99) · [PR #103](https://github.com/CAPTCHA-Ma/KaiXu/pull/103)

- **工具及用途**　Codex 使用 Git、GitHub CLI 与 API 核对来源契约、讨论与差异，查阅 [Canvas 文件接口](https://developerdocs.instructure.com/services/canvas/resources/files#method.files.api_show)及公开控制器代码。用 Python、uv、pytest、HTTPX、Alembic、临时 PostgreSQL 和 OpenAPI 校验器编写并执行验证。
- **产出及采用范围**　[契约与合成样例](../../contracts/81-local-bridge.md)、[ADR-081](../adr/ADR-081-local-bridge.md)、HTML 文件提取和脱敏、本人来源受控下载、确认正文与定位、历史脱敏迁移、日志中间件、回归、[验证记录](../04-testing/81-confirmed-files.md)和本报告。未增加 QQ 适配器。
- **产品与人工复核**　采用 #81 第三轮与 #99 已明确的用户确认、附件边界。协调方转达 QQ 调研结论。尚无非作者人工批准或人工修正记录。AI 复查时补充了历史回执和差异清理、无正文旧请求幂等兼容、开流前授权复核和客户端中断释放。
- **验证**　17 项专项回归、运行时与冻结 OpenAPI、Ruff、锁文件和带数据迁移通过。全量运行及复跑记录见[验证步骤](../04-testing/81-confirmed-files.md#复验步骤)和 [Actions](https://github.com/CAPTCHA-Ma/KaiXu/pull/103/checks)。测试材料仅为合成数据或临时凭据，未使用个人 Canvas PAT、真实聊天、原始聊天文件或本机平台授权材料。
- **待核对**　请非作者核验用户二次确认与实际上传范围、历史数据升级、流异常和跨账号隔离。需在用户授权的真实环境另验同济文件路径与跳转、本机接收和桌面落盘。真实 QQ 登录、历史和文件尚未验证。
