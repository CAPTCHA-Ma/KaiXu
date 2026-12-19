# Windows 本机持久化服务

服务组为 `kaixu-persistent`。所有命令在仓库根目录运行，使用 Windows、Docker Desktop 的 Linux 容器及已安装 uv 的环境。开发 API 仅监听 http://127.0.0.1:8000，PostgreSQL 和 S3 仅向本机发布 15432、18333。Redis 只在 Compose 网络内开放。

## 首次部署

```powershell
uv sync --project services/api --locked
services/api/.venv/Scripts/python.exe infra/persistent_init.py
$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value
icacls infra/.env.persistent /inheritance:r /grant:r "*${sid}:(F)" "*S-1-5-18:(F)" "*S-1-5-32-544:(F)"
docker compose --env-file infra/.env.persistent -f infra/compose.persistent.yml up -d --build --wait
./infra/register_persistent_backup.ps1
```

初始化脚本拒绝覆盖已有文件。请将被 Git 忽略的 `infra/.env.persistent` 单独安全备份，包含数据库密码、来源主密钥、JWT 密钥和 S3 凭据。保留当前工作路径和虚拟环境以便计划任务执行。若移动仓库，需重新注册任务。

## 日常操作

```powershell
docker compose --env-file infra/.env.persistent -f infra/compose.persistent.yml up -d --wait
docker compose --env-file infra/.env.persistent -f infra/compose.persistent.yml ps
Invoke-RestMethod http://127.0.0.1:8000/api/v1/readyz
Get-ScheduledTaskInfo -TaskName KaiXu-Persistent-Daily-Backup
```

PostgreSQL、Redis、SeaweedFS 分别使用 kaixu-persistent_pgdata、kaixu-persistent_redisdata、kaixu-persistent_s3data。Redis 使用 AOF，每秒刷盘一次，突然断电可能丢失最近的写入。停止服务使用 compose stop。不要使用 down -v 或删除上述卷。关闭电脑前保留 Docker 数据目录，登录后启动 Docker Desktop，容器按 unless-stopped 策略恢复。

## 备份和恢复

Windows 计划任务使用当前用户登录会话，每小时整点运行一次。每天首次成功后跳过余下检查，失败下个整点重试。需要用户已登录、Docker 可用。备份位于 `%LOCALAPPDATA%\KaiXu\Backups`，每次一个目录，成功标记为 complete.json，失败可查看 errors.log 与任务返回值。保留所有备份，请监控空间并另存异地加密副本。备份目录包含敏感数据。

```powershell
# 立即生成一份完整副本
services/api/.venv/Scripts/python.exe infra/persistent_backup.py
# 使用指定副本恢复到随机新库和新桶，原服务保持不变
services/api/.venv/Scripts/python.exe infra/persistent_backup.py --restore "$env:LOCALAPPDATA\KaiXu\Backups\<备份目录名>"
```

PostgreSQL 和 S3 共用快照清单。Redis RDB 单独生成并校验，不与数据库保证同一时刻。恢复命令只校验 RDB 摘要，避免向运行中的 Redis 重放历史队列。如需验证 Redis，在独立的空白 Redis 7 容器停止时将 redis.rdb 复制为 /data/dump.rdb，禁用 AOF 后启动，核对键值。不要直接覆盖现有卷。

## 验证

`services/api/.venv/Scripts/python.exe infra/check_persistent.py` 会新建合成账号、工作区、任务、附件和 Redis 键，重启五个容器并复查原令牌、重新登录、任务、键值和附件内容。每次运行保留新样本，并短暂打断本机服务。

2026-12-19 本机已验证容器重启、首次计划备份和隔离恢复。恢复环境使用独立的 PostgreSQL、Redis、SeaweedFS 容器，复查任务 ID、Redis 键值和附件 SHA-256 后清理。未执行宿主机重启、断电或异地恢复。
