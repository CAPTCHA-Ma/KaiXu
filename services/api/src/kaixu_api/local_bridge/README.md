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
- 本机按群和成员选择，使用 [OneBot v11](https://github.com/botuniverse/onebot-11/blob/master/api/public.md) 的登录、状态、群、成员及 NapCat 的 get_group_msg_history 与 [get_group_file_url](https://github.com/NapNeko/NapCatQQ/blob/main/packages/napcat-onebot/action/example/FileActionsExamples.ts)。群历史接口按群返回，桥接仅在本机内存按指定发送者及上海时窗筛选。每次最多 100 页，每页请求 100 条。无法继续分页时报告受阻。卡片和引用不加载外链。
- 可指定 KAIXU_QQ_CACHE。无匹配缓存时，只有已提供可信 SHA-256、大小和文件 ID 的消息才允许下载。KAIXU_QQ_FILE_HOSTS 由本机用户按实际授权配置为逗号分隔的精确主机名，默认不允许任何主机。仅接受 HTTPS 默认端口，单独连接不携带 OneBot 凭据，不跟随重定向。若当前版本不提供摘要，显示 UNVERIFIED 并拒绝接收。不能把下载后自行计算的摘要当作独立校验依据。

## 微信授权导出

KAIXU_WECHAT_EXPORT 指向由用户授权并核对的 UTF-8 JSON 快照，最大 32 MiB。仅表示快照可读，不能证明实时微信已登录。导出可用 loggedIn:false 显式表示登录已失效。下面仅为数据形状示例，时刻需在所选时间窗内。

```json
{
  "format":"kaixu-wechat-v1",
  "accountId":"example-account",
  "groups":[{
    "groupId":"group-1","groupName":"示例群",
    "members":[{"username":"u1","nickname":"甲","remark":"示例备注"}],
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
