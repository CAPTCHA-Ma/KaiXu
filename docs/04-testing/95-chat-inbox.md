# K06 · 群消息 AI 候选

Windows 已接入首页、设置和工作区。手工粘贴和来源撤回通知已移出本轮范围。

> [#120 / #121 工作区来源动态](120-windows/README.md) 取代下文的单绑、环境变量自动启用和独立 60 秒轮询。原有记录保留作旧版验收依据。新版在设置中显式保存并启用 HTTPS 模型，且指定成员绑定选择 AI 辅助后，才会向该端点发送经检查的内容。全群、基础动态及 QQ 历史不调用模型。

## 桌面操作

1. 在设置中登录，打开「AI 辅助」，填写支持 JSON 输出的 Chat Completions 完整 HTTPS 地址、模型名称、API Key，然后点击「保存配置」。关闭开关立即停止本次监听。更改地址时须重填密钥。「清除配置」移除密钥与模型设置，保留工作区绑定。
2. 打开已同步的工作区，在右侧档案区点击「绑定课程群」。完成本机微信导出授权，搜索群、勾选成员、设置天数后保存。可从「管理课程群」修改或解除绑定。解除绑定不删除来源和正式事项。当前服务端对每个 KaiXu 用户、平台、外部账号只允许一个来源，本机每个工作区和来源各绑定一次。
3. 在首页右上「候选事项」中打开卡片。窄窗口使用底部入口。核对来源和相关文件，可修改标题、描述、事项类型和时间。时间存在歧义时勾选核对项后才能确认。忽略不会创建正式记录。
4. 设置底部的「配色方案」可切换全局主题，菜单中每项展示主题名与主色。

配置保存在本机 `accounts/<账号>/ai-settings.dat`。Windows 使用当前系统用户的 DPAPI 保护该文件，其他系统只在会话内使用密钥。保存后自动更新当前账号的监听，无需重启。配置不会同步到其他设备。

## 启用一组关注规则

先通过现有来源管理配置微信的本机桥接、群组、可读取成员及时间范围。登录 KaiXu 后使用已同步的工作区 ID 和该账号的来源 ID。KaiXu 来源服务和模型端点均须使用 HTTPS。请只在允许向所选模型服务发送群消息的场景启用，模型调用可能产生费用。

没有本机配置文件时，桌面进程仍可通过下列环境变量初始化。修改环境变量后重启桌面并重新登录。请勿把密钥写入配置样例、工作区、命令行参数或候选文件。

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
    "sourceType": "WECHAT",
    "externalAccountId": "10001",
    "groupId": "20001",
    "memberIds": ["30001", "30002"]
  }
]
```

所有值均为示例。新绑定仅支持微信 `WECHAT`。成员 ID 必须是来源已授权成员的非空子集。首次启用从首次轮询时刻开始，更换绑定或关注名单后按新规则重新起算。配置错误时可检查 `DesktopSpace.invalidChatSettings`。

## 历史绑定

[#115](115-windows-retire-qq/README.md) 下线 QQ 后，旧配置仍可读取。原绑定在所属账号启用 AI 且对应工作区可用时保留本地历史候选，只展示已保存的内容，不再请求桥接、调用模型或提交候选。解除绑定会停止在首页展示该群的本地候选，保留本地文件。已入箱候选仍可从「来源管理 → 全部候选」读取。

## 微信运行与数据边界

1. 仅在在线账号空间挂载期间运行。每轮结束后等待 60 秒，按来源读取桥接分页。校验工作区、来源状态、外部账号、群、发送者、消息时间和消息 ID。退出账号会取消任务。重新登录后仅补读桥接窗口内尚未处理的消息。
2. 复用消息正文及文件名检查。仅向模型传送经检查的正文、上海时区发送时刻和本条消息中的文件名。敏感或超长正文跳过。模型返回 NONE、TASK 或 EVENT，文件只能引用本条消息中实际存在的文件。不会自动下载或共享文件内容。
3. 本地按账号与绑定写入 `accounts/<账号>/chat-inbox/` 下的 JSON 文件。待处理项含过滤后的正文、发送者、建议字段和关联文件元数据，文件未额外加密。闲聊、忽略和已处理记录仅留摘要键与时间。成功核对授权后清理超出来源窗口的记录，停用或移除规则不会主动删除旧文件。模型错误下轮重试。
4. 首页订阅 `HomeViewModel.candidateInbox` 及其 `suggestions`，通过 `problems` 查看按来源归类的失败。候选不占用日程，不触发正式提醒。调用 `ignore(id)` 可在本机忽略。编辑后调用 `confirm(id, reviewed)`，日期有歧义时必须人工核对并清除 `needsDateReview`，事件须有合法起止时刻。
5. 确认时再次校验授权。先提交来源定位、发送者、时间、核对后的标题和选中文件元数据，再用候选版本向 `:accept` 提交日期、描述和工作区。群消息原文不会自动入库到 KaiXu 服务端。两步之间中断时，服务端可能已有待确认候选。原样重试复用幂等键，已确认时读取已有目标。成功返回正式事项类型和 ID，并请求账号刷新。
6. 对已有服务端候选，`SourceRepository` 提供 `detail`、`accept`、`ignore`、`decide`。变更审核需要用户对全部变化字段选择接受或拒绝，并传入目标版本。不会自动应用来源变更。

## 本地验证

2026-12-17，界面接入后 Windows 桌面 12 个测试类共 134 项，133 项通过，1 项真实来源测试因未启用 `KAIXU_DISCOVERY_LIVE` 跳过。覆盖卡片位置、详情编辑、日期核对、密钥保存与地址变更、群成员回显与解绑、配色切换及导航回归。可在 `apps/client` 运行以下命令。

```powershell
.\gradlew.bat :desktopApp:test --tests "*ChatUiTest" --tests "*ChatInboxTest" --tests "*SourceRepositoryTest" --tests "*SourceDiscoveryTest" --tests "*LocalScheduleScreenTest.settingsPalette*" --tests "*HomeAgendaScreenTest" --tests "*AppNavigationTest" --tests "*SourceSidebarTest" --tests "*WorkspaceDetailsScreenTest" --tests "*WorkspaceScreenTest" --tests "*WorkspaceOverviewScreenTest" --tests "*RecordCardDetailTest"
```

业务逻辑阶段的桌面 8 个测试类共 74 项通过，无跳过。FastAPI 临时 SQLite 测试共 21 项通过，覆盖任务、事件、相同请求重放和工作区回读。

使用合成消息、模型替身和临时数据目录。客户端与服务端分开验证，未使用真实群聊、真实密钥或真实模型。客户端在 `apps/client` 下使用 JDK 21，服务端在 `services/api` 下使用项目虚拟环境与测试配置。

```powershell
.\gradlew.bat --offline :desktopApp:test --tests "*ChatInboxTest" --tests "*SourceDiscoveryTest" --tests "*SourceRepositoryTest" --tests "*ConfirmedMessageTest" --tests "*CandidateFilesTest" --tests "*SourceRetrievalHttpTest" --tests "*SourcePreviewTest" --tests "*HomeAgendaScreenTest"
```

```powershell
$env:KAIXU_ENV = "test"
.\.venv\Scripts\python.exe -m pytest -q tests/test_local_batch.py tests/test_intake.py
```
