# Windows 微信只读桥接使用说明

[接口、错误码与请求样例](../../../../../contracts/81-local-bridge.md) · [验证边界](../../../../../docs/04-testing/81-local-bridge.md)

仅注册 `POST /v1/WECHAT/{action}`，默认支持 status、groups、members、messages、receive 和 cancel。另有默认关闭的 [#132 快照导入](../../../../../contracts/120-workspace-source-feeds.md)。按 [#115](https://github.com/CAPTCHA-Ma/KaiXu/issues/115) 移除其他平台及其登录与接收入口。旧环境配置不会恢复这些入口，已有用户文件不受影响。

## 隔离演示

从 services/api 启动全新 PowerShell 会话。仅使用[合成 JSON](../../../../../contracts/examples/132-wechat-snapshot.json) 和当前用户的独立临时目录，避免指向现有档案。先执行以下命令，再从该会话启动需联调的隔离桌面实例，让它继承同一令牌和开关。

```powershell
$env:KAIXU_BRIDGE_TOKEN = (python -c "import secrets; print(secrets.token_urlsafe(32))")
$env:KAIXU_DEMO_SNAPSHOT_IMPORT = 'true'
Remove-Item Env:KAIXU_WECHAT_EXPORT,Env:KAIXU_WECHAT_CACHE,Env:KAIXU_RECEIVE_DIR -ErrorAction SilentlyContinue
```

仅在桥接会话指定目标。以下脚本预置同账号空快照。直接提交样例文件即可观察版本和群变化。联调增量时先用相同群和成员、空消息列表建立绑定，再把合成消息时间调到绑定后、当前时刻以内。

```powershell
$demo = New-Item -ItemType Directory -Path (Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString()))
$env:KAIXU_WECHAT_EXPORT = Join-Path $demo.FullName 'demo.json'
[IO.File]::WriteAllText($env:KAIXU_WECHAT_EXPORT, '{"format":"kaixu-wechat-v1","accountId":"example-account","groups":[]}')
uv run --locked python -m kaixu_api.local_bridge
```

仅 `KAIXU_DEMO_SNAPSHOT_IMPORT=true` 允许 `import-snapshot`。展示后停止两个进程并关闭临时会话，清理自建目录。日常运行不设置该变量。手动导入只替换本机授权导出，绝不调用微信或向共享工作区发送内容。

## 独立启动

在受控 Windows 用户会话中从 services/api 运行。先为当前会话生成随机令牌，从该会话启动桌面进程，使桌面只继承桥接令牌。再在桥接专用会话中设置下面的只读来源配置。用环境变量传递凭据，不将值放入命令、历史、文件、截图或报告。不要把服务端登录头用作本机令牌。

```powershell
$env:KAIXU_BRIDGE_TOKEN = (python -c "import secrets; print(secrets.token_urlsafe(32))")
```

桌面及桥接使用同一份临时值。结束时关闭对应会话，重启时换新值。确保依赖已就绪后执行以下命令。

```powershell
uv sync --locked
uv run --locked python -m kaixu_api.local_bridge
```

仅监听 127.0.0.1:17881，禁代理转发与访问日志。客户端禁止使用系统代理、跟随跳转或记录正文。服务端部署不启动此进程。配置接收与缓存目录时应使用当前用户专用的绝对本机路径，预先建立互相独立的目录，不使用网络盘或链接。仅指定允许读取的缓存子树。接收目录 KAIXU_RECEIVE_DIR 需支持同卷硬链接。

## 微信 · 用户主动分享

适用于能在微信界面复制或另存、且有权保存的内容。支持 Windows 手动粘贴和资源管理器「发送到」传入单个文件，无需编辑 JSON。工具不会自动读取剪贴板、连接微信、访问客户端数据目录、调用发送接口或启动网络监听。没有获授权的实时直读入口时，无法自动枚举全部群或成员，也无法判断微信登录状态。

1. 在当前用户专用的本机固定磁盘上准备三个互相独立、非仓库、非同步的目录，分别存放私密快照、手动另存的附件和接收结果。不要指定微信自身的目录。导入器和桥接共用下面的环境配置。首次指定一个**不存在**的 JSON 文件。每个账号单独一个文件。仅桥接需要桥接令牌。

```powershell
$root = Join-Path $env:LOCALAPPDATA 'KaiXu\PrivateShare'
foreach ($name in 'snapshot','shared','received') {
    New-Item -ItemType Directory -Force -Path (Join-Path $root $name) | Out-Null
}
$env:KAIXU_WECHAT_EXPORT = Join-Path $root 'snapshot\selection.json'
$env:KAIXU_WECHAT_CACHE = Join-Path $root 'shared'
$env:KAIXU_RECEIVE_DIR = Join-Path $root 'received'
uv run --locked python -m kaixu_api.local_bridge.wechat_share
```

2. 在安装了 Tk 的 Windows Python 环境打开上面的窗口。填账号标识、群标识和群名即可登记一个群，加成员标识、昵称及备注可登记成员。界面不提供内部标识时，使用固定且互不重复的本机别名，不能用同名昵称猜测身份。别名会用于桥接筛选及确认入箱。
3. 选择有权分享的一条消息，手动复制到正文框，填写发送者和可核实的消息时间（无偏移时按上海时间）。卡片或引用可粘贴可见摘要。点击确认后才写入。可继续登记其他群、成员和消息。相同群内相同消息标识会更新该发送者的整条消息，包括附件。留空标识时按发送者、时间、正文和附件生成稳定标识，完全相同的两条消息会合并，需要区分或后续更正时请自行指定不同的固定标识。
4. 附件可从微信手动另存到 `shared` 目录顶层并在窗口选择。也可在资源管理器 `shell:sendto` 中自行建立指向虚拟环境 `pythonw.exe`、参数为 `-m kaixu_api.local_bridge.wechat_share` 的快捷方式，前提是资源管理器已继承上述路径变量。选中文件后用「发送到」打开本机窗口，路径仅预填，仍须逐条确认。每条最多一个文件，须另有可信的字节数和 SHA-256（或 MD5），导入时核对一次，桥接接收时再次核对。缺少可信信息时请移除附件，仅分享文字。该工具不会把自行计算的摘要当作独立证据。
5. 按上方说明启动独立桥接，回到桌面「来源管理」刷新微信状态并重新选择群、成员和时窗。重复导入不必重启桥接。仅在明确勾选和二次确认后按入箱契约同步标题、可选正文和元数据，附件原文件保留在本机。快照为明文，限本人访问，不纳入版本控制或日志。停止使用后按授权范围清理自建快照与文件。

导入器只刷新自身创建的同账号快照，大小上限为 32 MiB，拒绝覆盖其他导出。写入失败保留旧版本。遇到并发写入请稍后重试。若进程异常退出，确认没有导入窗口运行后再处理快照旁的残留空锁目录（后缀 `.json.lock`）和临时文件。

## 微信 · 已有授权导出

群搜索匹配群名或群 ID，成员搜索匹配昵称、群名片、备注和标识。群名片取授权快照中的可选 `card`，缺失时返回 null。桥接不会从微信进程或受保护的数据库中提取该字段。

KAIXU_WECHAT_EXPORT 指向由用户授权并核对的 UTF-8 JSON 快照，最大 32 MiB。仅表示快照可读，不能证明实时微信已登录。导出可用 loggedIn:false 显式表示登录已失效。下面仅为数据形状示例，时刻需在所选时间窗内。

```json
{
  "format":"kaixu-wechat-v1",
  "accountId":"example-account",
  "groups":[{
    "groupId":"group-1","groupName":"示例群",
    "members":[{"username":"u1","nickname":"甲","remark":"示例备注","card":"示例群名片"}],
    "messages":[{
      "messageId":"m1","senderId":"u1","senderName":"甲",
      "occurredAt":"2026-12-16T08:00:00+08:00","text":"合成消息",
      "attachments":[{
        "sourceAttachmentId":"f1","fileName":"demo.txt","sizeBytes":4,
        "sha256":"2a97516c354b68848cdbd8f54a226a0a55b21ed138e207ad6c5cbb9c00aa5aea"
      }]
    }]
  }]
}
```

- 如需文件，指定 KAIXU_WECHAT_CACHE。按文件名、字节数、sha256 或 md5 匹配唯一缓存，expired:true 明确表示文件已过期。无可信摘要、重名无法唯一核实或目标已存在时拒绝接收。可在原客户端手动下载进入授权缓存，再重试。
- 仅从已授权缓存接收，缺失时请用户手动另存。兼容旧 allowUiDownload 字段，但不控制微信窗口、不自动点击或发消息。
- status 立即返回授权导出内容的 SHA-256 指纹 snapshotVersion。建议原子替换快照。全群仅在 messages 显式选择，详见[动态增量契约](../../../../../contracts/120-workspace-source-feeds.md)。
