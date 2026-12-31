# KaiXu 开序

开序把课程和项目里的任务安排到个人日历。小组可以一起维护任务、资料和截止时间，每个人自己决定何时做、做多久。Windows 端负责拆解任务和安排整周计划，Android 端方便随时查看日程、录入任务和更新进度。

例如，小组要在周五交一份调研报告。负责人把任务拆成访谈、整理和撰稿。组员在电脑上避开课表，给自己排出访谈和写作时间。手机同步后能看到每段要做的事，其他组员只看到共享任务的进度。

```mermaid
flowchart LR
    A[课程通知或手动录入] --> B[确认任务]
    B --> C[拆分阶段和步骤]
    C --> D[生成周计划草案]
    E[课表、截止时间和可用时段] --> D
    D --> F[调整并确认]
    F --> G[在手机上查看今天的安排]
```

[功能与权限](docs/01-requirements/README.md) · [迭代总结](docs/05-iterations/README.md) · [部署与打包](docs/07-delivery/README.md) · [M4 验收报告](docs/07-delivery/m4-verification.md)

## 本地运行

Windows 本地空间可离线使用。构建需 JDK 21，建议用带 `jpackage` 的 JBRSDK 21。设置 `JAVA_HOME` 后，在仓库根目录执行以下命令。首次构建需要联网。

```powershell
Set-Location apps/client
.\gradlew.bat -PdesktopOnly=true :desktopApp:run
```

要在两端使用同一账号，先启动服务。准备 Python 3.12 及以上版本、uv 和 Docker Compose。用下面的配置新建 `infra/.env`，将两处 `CHANGE_ME` 换成相同的本地密码。已有配置可直接沿用。其余选项见[环境变量说明](infra/env.example)，未用的可选项请删掉或注释。

```dotenv
POSTGRES_PASSWORD=CHANGE_ME
KAIXU_DATABASE_URL=postgresql+asyncpg://kaixu:CHANGE_ME@127.0.0.1:5432/kaixu_dev
KAIXU_REDIS_URL=redis://127.0.0.1:6379/0
```

从仓库根目录打开另一个终端，等 PostgreSQL 和 Redis 就绪后再迁移数据库。

```powershell
docker compose --env-file infra/.env -f infra/compose.dev.yml up -d --wait
Set-Location services/api
uv sync --locked
uv run --locked alembic upgrade head
uv run --locked python -m kaixu_api
```

打开[就绪检查](http://127.0.0.1:8000/api/v1/readyz)和[接口文档](http://127.0.0.1:8000/docs)。开发环境未配 JWT 密钥时，服务重启后需重新登录。

Android 需要 SDK Platform 36、Build Tools 和 Android 10 及以上的设备。用 `ANDROID_HOME` 或 `apps/client/local.properties` 的 `sdk.dir` 指定 SDK。在 Android Studio 启动模拟器，再从仓库根目录运行以下命令。

```powershell
Set-Location apps/client
.\gradlew.bat :androidApp:installDebug
```

Windows 默认连接 `127.0.0.1:8000`，模拟器通过 `10.0.2.2:8000` 访问同一服务。真机请在构建前设置 `KAIXU_API_URL`，指向真机可访问的 HTTPS 地址，路径为 `/api/v1`。在电脑上注册账号，在手机上登录同一账号。独立本地空间的记录不会自动转入账号库。

## 构建与测试

| 工作目录 | 命令 | 用途 |
| --- | --- | --- |
| `services/api` | `uv run --locked pytest -q` | 接口、权限、同步和迁移 |
| `apps/client` | `.\gradlew.bat :shared:jvmTest :desktopApp:test :androidApp:testDebugUnitTest` | 共享逻辑、桌面交互和 Android 单元测试 |
| `apps/client` | `.\gradlew.bat :androidApp:assembleDebug` | 在 `androidApp/build/outputs/apk/debug/` 生成调试包 |

安装包的版本、签名和升级限制见[交付指南](docs/07-delivery/README.md)。

## 仓库导航

| 目录 | 内容 |
| --- | --- |
| [apps/client](apps/client/README.md) | Kotlin Multiplatform、Compose 双端界面、Room 数据库和同步队列 |
| [services/api](services/api/README.md) | FastAPI 服务、Alembic 迁移和接口测试 |
| [contracts](contracts/) | 接口约定、同步规则与请求示例 |
| [infra](infra/README.md) | 数据库、缓存、附件存储和备份脚本 |
| [docs](docs/README.md) | 需求、设计、验证记录和交付资料 |
| [tests/acceptance](tests/acceptance/) | 分功能手工验收步骤 |
