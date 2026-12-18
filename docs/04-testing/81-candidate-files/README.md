# Windows 候选详情附件复验

> [#115 下线说明](../115-windows-retire-qq/README.md)已取代下文的 QQ 接入与接收流程。本文保留当时的验证结果，当前 Windows 只支持连接 Canvas 和微信。

2026-12-17 · K12 · CNnx686 · Refs [#81 第三轮](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7796925569) · Refs [#99 验收条件 2](https://github.com/CAPTCHA-Ma/KaiXu/issues/99)

基于 [638c7eb](https://github.com/CAPTCHA-Ma/KaiXu/commit/638c7ebce262219ca775e69e210c1f5761857825)，按 [7e98a68 的契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/81-local-bridge.md) 和 [合成样例](https://github.com/CAPTCHA-Ma/KaiXu/blob/7e98a684463816ac699db44d7c731646db4dc835/contracts/examples/81-candidate-files.json) 设计。自动化只用临时目录、合成凭据和显式注入的随机回环端口。未连接既有桥接或真实来源。

## 集成位置

- `SourceRoute.kt` 的 `CandidateRow` 在详情正文下方调用 `CandidateAttachments`。附件状态由 `SourceViewModel.files` 管理，在切源、删除、重新预览和退出页面时取消。正文呈现、标题和 `:ingest` 构造由其他提交负责。
- `SourceRepository.kt` 读取可空的 `sourceMessageId`。`CandidateFiles.kt` 核对当前来源和选择范围。`LoopbackBridge.kt` 将接收范围限制为当前发送者，复用回环令牌和取消协议。
- `DesktopSession.kt` 用当前会话给固定 KaiXu 地址加登录头。`CanvasDownload.kt` 复用资料的 20 MiB 限额和同目录暂存方式，按流逐块写入。保存位置沿用桌面 `chooseLocalFile`。

## 复现

Windows 使用 JDK 21 和 JBR 21。在仓库根目录执行，`JAVA_HOME` 和 `JBR_HOME` 分别指向两个运行时。离线构建需要已有依赖缓存。

```powershell
$env:KAIXU_CANDIDATE_EVIDENCE = Join-Path (Get-Location) 'apps/client/desktopApp/build/candidate-files'
Set-Location apps/client
.\gradlew.bat --offline --console=plain --max-workers=2 '-PdesktopOnly=true' "-PjbrHome=$env:JBR_HOME" :desktopApp:test --rerun --tests '*CandidateFiles*Test' --tests '*SourceRepositoryTest' --tests '*SourceDiscoveryTest' --tests '*SourcePreviewTest'
```

## 断言范围

| 入口 | 检查 |
| --- | --- |
| 来源内候选 → 查看原文 → 下载附件 | 保存对话框返回取消时零请求。用户选择的位置优先于服务端文件名。再次选择同名目标时保留原内容。403 只显示可读提示。 |
| Canvas 登录 GET | 仅访问已配置 KaiXu 根下的固定 UUID 与正整数路径。校验 Bearer 和无查询参数，拒绝错误源、非法 ID、跳转、非二进制响应、断流和超限。已声明和未声明长度两种模式均测试 20 MiB 与超一字节。候选旧大小只用于展示。 |
| 同目录临时文件 | 串流期间新建同名目标、阻塞时取消、当前会话失效后检查最终文件和临时目录。校验后使用排他硬链接发布，不支持硬链接的目标盘会保存失败。 |
| 微信来源内候选、QQ 全部候选 → 查看详情 → 接收文件 | 重新读取来源与本机状态。核对当前平台、账号、群、发送者与授权时间窗。仅将单个发送者、原消息和附件定位信息交给本机接收，禁自动扩大天数。 |
| 回执与历史 | 仅接受 VERIFIED、同名、大小一致和格式有效的 SHA-256。摘要由桥接计算并核验。FILE_EXISTS 单独提示同名且内容未核验。历史缺字段或来源已删仍可读，接收按钮禁用。 |

## Windows 测试记录

在 JDK 21.0.13 与 JBR 21.0.9 上执行。首轮 38 项中 36 项通过。首次遇到 JOB_CHANGED 时沿用了获取任务的提示，已改成提示刷新来源。QQ 测试把侧栏固定按钮当成可滚动项，已改用直接点击。另补充对候选中夹带查询参数的附件 ID 和媒体类型的过滤与断言。

修正后按上方命令复跑，JUnit XML 共 38 项全部通过，零跳过。桌面 `:desktopApp:classes` 编译通过。

| 测试类 | 通过 | 截图或断言 |
| --- | ---: | --- |
| CandidateFilesTest | 10 | 受控 GET、长度、同名保护、取消、权限、两种桥接平台的请求体和回执 |
| CandidateFilesUiTest | 3 | 来源内 [Canvas 已保存](canvas.png)、[无权限](denied.png)、[微信已接收](wechat.png)、[同名未核验](conflict.png)。全部候选内 [QQ 已接收](qq.png)、[缺失消息 ID](legacy.png) |
| SourceDiscoveryTest | 8 | 既有发现、筛选、接收与取消 |
| SourcePreviewTest | 5 | 既有正文显示和敏感链接过滤 |
| SourceRepositoryTest | 12 | 既有来源状态、候选读取与挂载隔离 |

## 边界

测试从实际 `SourceRoute` 和候选详情按钮进入，替换原生保存选择器，截图只截取测试界面。本机接收替身按契约返回合成回执，未读取或写入真实聊天文件。另只读对照后端 `ccda9c9709b826329022204d2a53594293cc3c02` 的定位字段、下载响应头和暂停处理。固定后端联调、真实桥接落盘、Windows 原生文件选择器、真实授权与非作者人工评审待核验。见 [AI 使用报告](../../08-ai-and-contributions/81-candidate-files.md)。
