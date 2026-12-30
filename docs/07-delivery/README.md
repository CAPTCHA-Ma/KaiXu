# 部署与交付

客户端候选版本为 **1.0.0**，Android 的 `versionCode` 为 2。服务端数据库须升级至 `0020_work_session_stage_ids`。本地开发见[根目录说明](../../README.md)，发布前逐项核对 [M4 验收报告](m4-verification.md)。

## 服务部署

```mermaid
flowchart LR
    W[Windows] -->|HTTPS| P[反向代理]
    A[Android] -->|HTTPS| P
    P --> F[FastAPI]
    F --> D[(PostgreSQL 16)]
    F --> R[(Redis 7)]
    F -.可选.-> S[(私有对象存储)]
    R -.检索队列.-> J[可选 Worker]
    J --> D
```

PostgreSQL 保存账号、工作区、任务和个人日程。Redis 用于限流，启用独立检索进程时也保存队列。默认附件存入数据库。启用私有对象存储后，新附件写入指定桶。

1. 暂停写入，备份数据库、附件和部署配置。在隔离环境恢复一次，确认能读取任务和附件。操作见[备份与恢复](../04-testing/40-worker-storage-recovery.md)。
2. 在服务进程中注入下表配置。代理负责 TLS，保留 `/api/v1` 路径，避免把下载票据和请求凭据写入日志。
3. 在 `services/api` 目录运行迁移。数据库用户首次建库需能启用 `pgcrypto`、`citext` 和 `pg_trgm` 扩展。

| 配置 | 要求 |
| --- | --- |
| `KAIXU_ENV`、`KAIXU_DEBUG`、`KAIXU_BUILD_VERSION` | 分别设置为 `production`、`false` 和本次构建标识 |
| `KAIXU_DATABASE_URL`、`KAIXU_REDIS_URL` | 分别使用 `postgresql+asyncpg://` 和 Redis 连接串 |
| `KAIXU_JWT_PRIVATE_KEY`、`KAIXU_JWT_PUBLIC_KEY` | 注入配对的 PEM 密钥。各实例使用相同的算法、签发方和密钥编号 |
| `KAIXU_CREDENTIAL_MASTER_KEY` | 保存外部来源凭据时配置，值为 32 个随机字节的 Base64 编码 |
| `KAIXU_RETRIEVAL_BACKEND` | 默认 `inline`。选择 `arq` 时另启 Worker，与 API 共用数据库、Redis 和来源配置 |

```powershell
uv sync --locked
uv run --locked alembic current
uv run --locked alembic upgrade head
uv run --locked alembic current
uv run --locked python -m kaixu_api
```

第二次 `current` 应显示 `0020_work_session_stage_ids (head)`。API 默认监听 `127.0.0.1:8000`。独立 Worker 的启动命令为 `uv run --locked python -m kaixu_api.jobs.worker`。

通过代理访问 `/api/v1/healthz`、`/api/v1/readyz` 和 `/api/v1/version`。确认进程存活、数据库及 Redis 就绪、构建版本正确，再开放客户端访问。Windows 本机长期运行可参考[持久化部署](../../infra/persistent.md)。

## 客户端打包

在 `apps/client` 目录使用 JDK 21。先把 `KAIXU_API_URL` 设为实际 HTTPS 服务根地址，例如 `https://api.example.org/api/v1`。此处域名仅示意。构建会拒绝缺失地址、HTTP、IP 字面量、单段主机名和含凭据或查询参数的地址。还需人工确认域名解析、证书和服务环境。

| 平台 | 准备工作 | 产物目录 |
| --- | --- | --- |
| Windows x64 | 安装含 `jpackage` 的 JBRSDK 21，配置 `JBR_HOME` 或 Gradle 属性 `jbrHome` | `desktopApp/build/compose/binaries/main/` 下的 `msi/` 和 `exe/` |
| Android 10 及以上 | 安装 SDK 36，用安全的构建环境注入签名文件路径 `KAIXU_KEYSTORE`、别名 `KAIXU_KEY_ALIAS`、库密码 `KAIXU_STORE_PASSWORD` 和密钥密码 `KAIXU_KEY_PASSWORD` | `androidApp/build/outputs/apk/release/` |

```powershell
.\gradlew.bat -PdesktopOnly=true :desktopApp:packageMsi :desktopApp:packageExe
.\gradlew.bat :androidApp:assembleRelease
```

Windows 安装包和 APK 在构建时写入服务地址。切换环境需要重新构建。分发前核对签名、版本、校验值和实际服务地址，测试证书生成的 APK 只用于构建验证。

## 升级和回退

- **Windows** 先退出旧程序，备份 `%LOCALAPPDATA%\KaiXu`。本地空间在 `local`，账号库在 `accounts\<UUID>`。安装后首次打开对应库时执行 Room 迁移。保留旧备份，核对未同步操作、阶段、备注和历史记录。
- **Android** 正式包 `com.kaixu.android` 与旧调试包 `com.kaixu.demo` 可并存。换包名后不能直接继承旧包的私有库。先在旧包确认同步完成，保留旧包，再用正式包登录同一账号核对记录。本机独有内容不会随账号迁移。后续覆盖安装必须沿用正式包名和签名，并提高版本号。
- **异常回退** 发现越权、重复写入或记录缺失时暂停相关写入，保留队列和日志。先在副本核对迁移前后的数据。旧版本无法读取新结构时，从备份恢复到独立环境，核对增量后再切换。直接降级 `0020` 会删除阶段关联列。
