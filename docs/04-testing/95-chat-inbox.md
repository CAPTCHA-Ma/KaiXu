# K06 · 群消息 AI 候选

本轮实现 Windows 业务逻辑。手工粘贴和来源撤回通知已移出本轮范围。界面尚未接入，首页 ViewModel 已获得当前登录空间的候选流与处理入口。

## 启用一组关注规则

先通过现有来源管理配置 QQ 或微信的本机桥接、群组、可读取成员及时间范围。登录 KaiXu 后使用已同步的工作区 ID 和该账号的来源 ID。KaiXu 来源服务和模型端点均须使用 HTTPS。请只在允许向所选模型服务发送群消息的场景启用，模型调用可能产生费用。

现在由桌面进程读取下列环境变量。修改后重启桌面并重新登录。API 密钥由启动环境注入，不写入配置样例、工作区、命令行参数或候选文件。

| 变量 | 值 |
| --- | --- |
| `KAIXU_AI_ENABLED` | 只有 `true` 启用 |
| `KAIXU_AI_ACCOUNT` | KaiXu 用户 UUID，切换到其他账号时停用 |
| `KAIXU_AI_ENDPOINT` | 支持 JSON 对象输出的 Chat Completions 完整 HTTPS 地址 |
| `KAIXU_AI_MODEL` | 上述服务提供的模型标识 |
| `KAIXU_AI_API_KEY` | 该端点的密钥，使用 Bearer 认证 |
| `KAIXU_AI_WATCHES` | 下方 JSON 数组，可配置多个来源，每个来源只绑定一个工作区 |

```json
[
  {
    "workspaceId": "00000000-0000-4000-8000-000000000001",
    "sourceId": "00000000-0000-4000-8000-000000000002",
    "sourceType": "QQ",
    "externalAccountId": "10001",
    "groupId": "20001",
    "memberIds": ["30001", "30002"]
  }
]
```

所有值均为示例。微信使用 `WECHAT`。成员 ID 必须是来源已授权成员的非空子集。首次启用从首次轮询时刻开始，更换绑定或关注名单后按新规则重新起算。配置错误时可检查 `DesktopSpace.invalidChatSettings`。

## 运行与数据边界

1. 仅在在线账号空间挂载期间运行。每轮结束后等待 60 秒，按来源读取桥接分页。校验工作区、来源状态、外部账号、群、发送者、消息时间和消息 ID。退出账号会取消任务。重新登录后仅补读桥接窗口内尚未处理的消息。
2. 复用消息正文及文件名检查。仅向模型传送经检查的正文、上海时区发送时刻和本条消息中的文件名。敏感或超长正文跳过。模型返回 NONE、TASK 或 EVENT，文件只能引用本条消息中实际存在的文件。不会自动下载或共享文件内容。
3. 本地按账号与绑定写入 `accounts/<账号>/chat-inbox/` 下的 JSON 文件。待处理项含过滤后的正文、发送者、建议字段和关联文件元数据，文件未额外加密。闲聊、忽略和已处理记录仅留摘要键与时间。成功核对授权后清理超出来源窗口的记录，停用或移除规则不会主动删除旧文件。模型错误下轮重试。
4. 首页通过 `HomeViewModel.candidateInbox?.suggestions` 订阅候选，通过 `problems` 查看按来源归类的失败。候选不占用日程，不触发正式提醒。调用 `ignore(id)` 可在本机忽略。编辑后调用 `confirm(id, reviewed)`，日期有歧义时必须人工核对并清除 `needsDateReview`，事件须有合法起止时刻。
5. 确认时再次校验授权。先提交来源定位、发送者、时间、核对后的标题和选中文件元数据，再用候选版本向 `:accept` 提交日期、描述和工作区。群消息原文不会自动入库到 KaiXu 服务端。两步之间中断时，服务端可能已有待确认候选。原样重试复用幂等键，已确认时读取已有目标。成功返回正式事项类型和 ID，并请求账号刷新。
6. 对已有服务端候选，`SourceRepository` 提供 `detail`、`accept`、`ignore`、`decide`。变更审核需要用户对全部变化字段选择接受或拒绝，并传入目标版本。不会自动应用来源变更。

## 本地验证

2026-12-17，桌面 8 个测试类共 74 项通过，无跳过。FastAPI 临时 SQLite 测试共 21 项通过，覆盖任务、事件、相同请求重放和工作区回读。

使用合成消息、模型替身和临时数据目录。客户端与服务端分开验证，未使用真实群聊、真实密钥或真实模型。客户端在 `apps/client` 下使用 JDK 21，服务端在 `services/api` 下使用项目虚拟环境与测试配置。

```powershell
.\gradlew.bat --offline :desktopApp:test --tests "*ChatInboxTest" --tests "*SourceDiscoveryTest" --tests "*SourceRepositoryTest" --tests "*ConfirmedMessageTest" --tests "*CandidateFilesTest" --tests "*SourceRetrievalHttpTest" --tests "*SourcePreviewTest" --tests "*HomeAgendaScreenTest"
```

```powershell
$env:KAIXU_ENV = "test"
.\.venv\Scripts\python.exe -m pytest -q tests/test_local_batch.py tests/test_intake.py
```
