# 在线项目协作

八项操作沿用 [ADR-011 与阶段 B 契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/c250ac1b/contracts/workspace-stage-b.md)。从仓库根目录运行 `uv run --project services/api --locked python -m kaixu_api.modules.collaboration.preview <项目 UUID> --port 8000` 可登录本机 API，核对已同步的公开清单并选择是否确认。只在交互终端操作，勿重定向项目内容。输入 SHARE 才提交。

预览从 `/sync/scopes` 取 revision，按 ID 读详情并遍历所有直属任务页，最后再读 revision。只展示可公开的字段，课程只显示占位。当前服务无来源、事件或资料存储，本地独有资料不会上传。新增服务端存储前须补齐公开范围判定、完整预览和 revision 联动。确认事务遇到未登记的表会返回 503。不要仅凭一个快照页确认。

写操作使用独立 UUID 幂等键。共享、接受和移除与常规工作区写共用项目锁。邀请首次响应中的令牌只给受邀者，丢失时先撤销再换键。不要在 URL、请求头、日志、追踪或截图中保存它。接入层须关闭请求正文和响应正文采集。接受时仅通过 JSON 正文提交。按 membershipId 撤权，退出后重新加入会获得新资格。

部署前执行 Alembic 升级。沿用仓库的单向迁移约定，应用回退时保留新表，禁止删除资格和审计数据。回退前停用协作入口并保留带 #45 校验的服务版本。数据库需回退时从升级前的备份恢复至隔离库并比对升级后的变更。

[联调、权限边界与验证结果](../../../../../../docs/04-testing/workspace-collaboration-api.md)
