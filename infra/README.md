# KaiXu 服务端基础设施

- [开发环境](compose.dev.yml) 包含 PostgreSQL 和 Redis。根据 [示例](env.example) 配置私有环境变量。
- [恢复演练](compose.recovery.yml) 使用临时项目、回环随机端口和独立的 S3 兼容存储。通过 [演练脚本](../services/api/tests/check_recovery.py) 启动，结束后移除本次演练的容器和卷。
- [操作手册](../docs/04-testing/40-worker-storage-recovery.md) 包含迁移、后台进程、S3 配置和恢复命令。
