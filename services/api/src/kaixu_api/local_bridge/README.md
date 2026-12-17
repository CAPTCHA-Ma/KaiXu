# Windows 本机桥接使用说明

[接口、错误码与请求样例](../../../../../contracts/81-local-bridge.md) · [验证边界](../../../../../docs/04-testing/81-local-bridge.md)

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

## QQ

- 配置用户已经授权的本机 NapCat HTTP 服务端口 KAIXU_ONEBOT_PORT 和访问令牌 KAIXU_ONEBOT_TOKEN。可独立配置 KAIXU_NAPCAT_WEBUI_PORT 供用户打开本机原生授权页。二维码仅在 NapCat 页面内查看、刷新和扫码，再由用户主动刷新 status。OneBot 未启动时可能连不上状态接口，此时显示 SOURCE_UNAVAILABLE，不能推断扫码状态。
- 在桌面选择群、成员和天数。使用 [OneBot v11](https://github.com/botuniverse/onebot-11/blob/master/api/public.md) 的登录、状态、群、成员及 NapCat 的 `get_group_msg_history`。仅在本机按发送者和上海时窗筛选。每页请求 100 条，短页继续，最早时刻等于起点也继续，按消息 ID 去重。空页或已越过起点正常结束。重复游标或 100 页仍未结束时显示 SOURCE_BLOCKED，可缩短时间窗重试。卡片和引用不加载外链。

### 选择附件来源

1. 适配目标为 [#110 指定的 NapCat v4.18.42](https://github.com/CAPTCHA-Ma/KaiXu/issues/110)。仅在桥接会话中将 `KAIXU_QQ_FILE_CACHE_DIR` 设为已授权的专用文件缓存目录，将 `KAIXU_RECEIVE_DIR` 设为另一个独立目录。两者不能互相包含。仅用本机固定磁盘上已存在的绝对路径，不指定整个用户目录、QQ 数据库目录、网络盘、符号链接或目录联接。
2. 显式选择附件后，桥接重查群历史，调用 `get_msg` 复核消息、原发送者和附件，再用 `get_file` 获取文件位置。只读指定缓存树下的普通文件，不扫描同名文件、不跟随链接、不使用返回的额外 URL。拒绝多硬链接文件。若位置不符，请自行核对授权范围，勿扩大到整个磁盘。
3. 不设置该缓存变量时可继续使用 [`get_group_file_url`](https://github.com/NapNeko/NapCatQQ/blob/main/packages/napcat-onebot/action/example/FileActionsExamples.ts)。`KAIXU_QQ_FILE_HOSTS` 仅填写获授权的精确主机名，以逗号分隔，默认不允许任何主机。仅接受 HTTPS 默认端口，独立连接不携带 OneBot 凭据，不跟随跳转。旧 `KAIXU_QQ_CACHE` 按文件名搜索仅用于已有上游 SHA-256 的文件。
4. 文件名必须合法，长度必须已知且精确，零字节有效。上游提供 SHA-256 或 MD5 时逐项核对。没有上游摘要时仅允许第 1 或第 3 项中的受控来源，按流核对大小并返回 SHA-256。此时 VERIFIED 只能说明来源和长度符合约定，本机指纹不能证明上游内容真实性。出现 FILE_INVALID 请重新核对文件，FILE_EXISTS 时原文件保持不动。取消后桥接不发布文件。详见[契约](../../../../../contracts/81-local-bridge.md)。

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
5. 按上方说明启动独立桥接，回到桌面「来源管理」刷新微信状态并重新选择群、成员和时窗。重复导入不必重启桥接。原文只留在本机，明确勾选和确认后才按已有入箱契约同步标题和元数据。快照为明文，限本人访问，不纳入版本控制或日志。停止使用后按授权范围清理自建快照与文件。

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
- UI 自动化默认关闭。仅用户明确发起 allowUiDownload=true，且已配置 KAIXU_WECHAT_VISIBLE_PID 指向用户选定的前台 WeChat 或 Weixin 窗口，缓存中没有同名文件时，尝试在该窗口找唯一可见、可用、带文件名和精确大小的下载按钮。仅调用 Invoke，不切换焦点、不输入、不发送。可访问名称必须严格为 “下载 demo.txt (4 B)” 或 “Download demo.txt (4 B)” 这类格式。无法精确核对、控件不支持或脚本受限时报 SOURCE_BLOCKED。实际版本可能不公开这些信息。下载完成后仍执行同一套摘要和唯一性校验。
- 取消不撤权。已发出的外部下载可能继续进入应用缓存，桥接不会将取消后产生的结果发布到接收目录。只读快照缺失或不可读时请使用获准的导出，不探查其他目录或登录材料。
