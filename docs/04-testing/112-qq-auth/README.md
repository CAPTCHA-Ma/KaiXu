# Windows QQ 扫码授权与等待验证

2026-12-17 · CNnx686 · K12 批次 · [#81 最新结论](https://github.com/CAPTCHA-Ma/KaiXu/issues/81#issuecomment-7812765909) · [#112 定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/112#issuecomment-7812764044)

从 [master 356364c7](https://github.com/CAPTCHA-Ma/KaiXu/commit/356364c702744603d2cb64331d36f910ef966b43) 建立 `feat/112-qq-auth-status-polling`。沿用[回环契约](../../../contracts/81-local-bridge.md)。只改 Windows 客户端和验证记录。K12 按主单跟踪，未另建 Milestone。

## 复验路径

1. 在侧栏选择「来源管理 → 连接来源 → QQ」。核对本机启动已获授权的 NapCat、退出电脑端同账号 QQ、保持手机 QQ 在线三项提示。停留超过一个轮询周期，检查授权、浏览器、状态请求均为零。也可单独点击「刷新本机状态」检查一次。
2. 点击「打开扫码授权页」。只有 `POST /v1/QQ/login` 返回 `INTERACTIVE` 和精确的 `http://127.0.0.1:{配置端口}/webui/qq_login` 才分派给系统浏览器。错误状态、其他端口、用户信息、查询、片段和路径变体均被拒绝。浏览器调用失败后没有轮询。
3. 浏览器调用成功后开始计时，每 2 秒执行 `POST /v1/QQ/status`。等待中可以立即刷新或取消。请求在途时跳过新查询。收到 401 且 `code=SOURCE_AUTH_FAILED`、`state=SCAN_REQUIRED` 时继续等。其他失败停止并显示提示。只在 `READY`、平台为 QQ、账号有效且与已有来源一致时结束等待并请求一次群列表。
4. 点击「取消等待」、切换来源、退出账号或离开页面，检查等待结束且旧响应不生效。第 120 秒即使请求仍在途也恢复手动刷新，迟到的 `READY` 不触发群列表。

| 证据 | 覆盖内容 |
| --- | --- |
| [正常侧栏测试](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceSidebarTest.kt) · [隔离 HTTP 服务](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceFixture.kt) | 通过 DesktopApp 进入来源管理。临时数据目录、动态回环端口、随机测试令牌与合成身份。浏览器替身仅核对 URI 或抛出失败。检查未点击、扫码等待、自动加载、取消、切换微信和离页。 |
| [授权专项](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/QqAuthorizationTest.kt) | 合成响应分别覆盖地址、失败状态、错误平台与账号。虚拟时间在第 2 秒触发首查，第 119.999 秒累计 59 次定时查询，在此时手动查询并挂起到第 120 秒。恢复忽略取消的旧请求，检查超时、换号、离页及新一轮等待均不受影响。 |
| [来源发现回归](../../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceDiscoveryTest.kt) | 回环精确地址、单次检查、群筛选、切换与桥接取消。 |

[准备提示](qq-guide.png) · [等待与取消](qq-wait.png) · [合成群列表](qq-ready.png)

## Windows 执行记录

Windows 11、JDK 21、JBRSDK 21.0.9。在 `apps/client` 打开独立 PowerShell，将 `JBR_HOME` 指向本机 JBRSDK 21.0.9 安装目录。清除本进程的可选实盘开关和桥接环境变量。

```powershell
Get-ChildItem Env:KAIXU_* | ForEach-Object { Remove-Item -LiteralPath "Env:$($_.Name)" }
$env:KAIXU_DISCOVERY_EVIDENCE = Join-Path (Get-Location) 'desktopApp/build/reports/qq-auth'
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :desktopApp:test --tests "*QqAuthorizationTest" --tests "*SourceSidebarTest.qq*" --tests "*SourceDiscoveryTest"
```

首轮专项 15 项通过，其中授权专项 5 项、侧栏 2 项、来源发现 8 项。随后增加侧栏停留一整个节拍的检查，以及离页时收到原 `requestId` 取消请求的断言。全量回归使用下方命令，最新提交的专项复跑结果、全量结果及两轮 Client tests 链接见[关联 PR](https://github.com/CAPTCHA-Ma/KaiXu/pulls?q=is%3Apr+head%3Afeat%2F112-qq-auth-status-polling)。

```powershell
Remove-Item Env:KAIXU_DISCOVERY_EVIDENCE -ErrorAction SilentlyContinue
.\gradlew.bat --offline --build-cache --max-workers=1 --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" :shared:jvmTest :desktopApp:test
```

## 未验证边界

没有连接现有桥接、打开实际授权页、操作用户 QQ、读取第三方凭据或启动 NapCat。未验证系统默认浏览器的实际分派、真实扫码、真实群权限、Windows 安装包与 K06 后续流程。截图来自 KaiXu 测试根窗口，只含合成数据。独立评审和授权环境实测待完成。
