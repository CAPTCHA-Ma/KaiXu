# 独立检索进程、私有附件与恢复演练

## 启动

从仓库根目录进入 `services/api`，运行 `uv sync --locked`。先保留升级前完整备份，再执行 `uv run --locked alembic upgrade head`。迁移 `0018_attachment_object` 增加可空的对象键和待检索任务的部分索引。旧附件仍从数据库读取。回退需要恢复升级前的库，不能直接删除对象键。

API 与 Worker 共享以下配置，示例见 [env.example](../../infra/env.example)。

| 变量 | 用途 |
| --- | --- |
| KAIXU_DATABASE_URL | PostgreSQL 异步连接串 |
| KAIXU_REDIS_URL | 受控 Redis 实例，独立部署应使用不同的库或实例 |
| KAIXU_RETRIEVAL_BACKEND | 设置为 arq 开启独立进程。默认 inline 保留单机开发方式 |
| KAIXU_CREDENTIAL_MASTER_KEY、KAIXU_SOURCE_ENDPOINTS、KAIXU_CANVAS_BASE_URL | 两个进程使用相同的凭据解密密钥和来源配置 |
| KAIXU_S3_BUCKET、KAIXU_S3_REGION | 预先建立的私有桶和区域。省略桶名时新文件仍存入数据库 |
| KAIXU_S3_ENDPOINT | 自建 S3 兼容服务地址。AWS S3 可省略。生产环境使用 HTTPS |

分别在两个终端运行，生产环境应将两条命令作为独立服务管理。

```sh
uv run --locked python -m kaixu_api
uv run --locked python -m kaixu_api.jobs.worker
```

API 提交来源任务后返回 202。Worker 启动时及每 5 秒扫描已提交任务，按任务 UUID 去重，队列只传来源 ID 和任务 ID。检索前和写入前都核对任务、授权状态。若 Redis 丢失队列，重新启动 Worker 可从 PostgreSQL 恢复待处理请求。停用 Worker 会使请求等待，应监控最早的 queued_at 和 Worker 进程。重复执行可能再次访问上游，提交结果仍受任务 ID 约束。

附件沿用带权限校验的 API 和限时票据。应用通过 AWS SDK 凭据链访问私有桶，只需附件前缀的 GetObject 和 PutObject 权限。使用实例身份或进程环境注入 AWS_ACCESS_KEY_ID、AWS_SECRET_ACCESS_KEY，临时凭据还需 AWS_SESSION_TOKEN。文件长度和 SHA-256 在确认、下载和恢复历史版本时校验。恢复历史版本复用同一对象，不能按单个版本删除对象。上传中断或数据库回滚可能留下无引用对象，应定期对账，清理前核对历史版本及保留期内的备份。

## 备份与隔离恢复

以下命令使用服务端当前配置。在受限的加密存储上选择尚不存在的备份目录。仅从可信目录恢复，摘要用于检出损坏，不能认证备份来源。单独保管来源主密钥、JWT 配置和部署凭据。不要将备份或密钥提交到仓库。

```sh
uv run --locked python -m kaixu_api.recovery backup /secure/kaixu-snapshot
uv run --locked python -m kaixu_api.recovery restore /secure/kaixu-snapshot
```

默认调用本机匹配版本的 pg_dump、pg_restore。使用开发容器时，两条命令均可附加 `--container kaixu-postgres-dev`，容器内的 PostgreSQL 必须与连接串指向同一实例，支持本地套接字认证。

1. 备份在可重复读事务中导出 PostgreSQL 快照，由 pg_dump 和对象引用查询共享。只导出该快照引用的对象，逐一核对大小和 SHA-256，最后写出 manifest.json。缺少清单的目录不能用于恢复。
2. 恢复前先核对数据库归档及每个对象。恢复账号需要连接 postgres 管理库并创建新数据库，存在对象时还需要建桶权限。程序使用随机新库名和新桶名，不覆盖原库、原桶。恢复后复核对象引用、版本、账号数量和对象字节。失败时隔离保留已创建的目标，按日志核对后清理。
3. 业务验证时使用新库、新桶和独立 Redis，先禁用外部检索并隔离网络，避免重放真实来源任务。核对登录、授权、附件版本和下载后再安排切换。本工具不切换线上流量，不备份 Redis 缓存、数据库角色或外部密钥。

## 自动化复测

以下命令在 `services/api` 执行。演练需要 Docker Compose 和 Linux 容器。使用随机项目名、端口及密码，运行结束仅清理该项目。

```sh
uv run --locked pytest -q
uv run --locked pytest -qs tests/check_recovery.py
uv run --locked ruff check .
uv lock --check
```

演练使用两个合成账号、模拟 Canvas 上游、独立 Arq 进程、PostgreSQL 16、Redis 7 和 SeaweedFS S3。先提交任务再启用 Worker，随后上传两份内容并恢复旧版。篡改备份中的一个对象应被拒绝。还原正确内容后，重新创建数据库和桶，验证候选记录、三条附件版本、当前指针、成员重新登录与授权下载。

## 2026-12-18 验证结果

在 Windows 与 Docker Desktop 上运行。API 和 Worker 用独立进程执行，演练中的 API 由 ASGI 测试客户端调用。未连接生产数据或真实 Canvas 账号。

| 验证 | 结果 |
| --- | --- |
| API 全量 | 204 项通过，0 失败。Starlette 测试客户端有 1 条 httpx 弃用警告 |
| 独立恢复演练 | 1 项通过，33.65 秒。迁移至 0018，恢复 2 个账号、2 个独立对象、3 条附件版本，重新登录后成员下载内容一致 |
| 权限与损坏校验 | 首轮发现仅向 SeaweedFS 注入环境变量仍允许匿名读取，改用显式 S3 身份配置后匿名 GET 返回 403。损坏的备份对象在建库前被拒绝 |
| 回归与质量 | 工作区与 Windows 双设备联调均通过。Ruff、uv 锁文件与 OpenAPI 契约检查通过 |

临时 Compose 项目已清理。演练覆盖同一实例内的新库和新桶，尚未验证异地灾备、生产数据规模的恢复耗时和实际云厂商 IAM 配置。
