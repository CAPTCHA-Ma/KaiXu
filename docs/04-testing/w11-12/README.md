# W11-12 · Android 在线工作区复验

[Refs #11](https://github.com/CAPTCHA-Ma/KaiXu/issues/11) · [分期结论](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194) · [ADR-011](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7646944631) · [验收矩阵](../workspace-sync-stage-b-plan.md#w11-12-android-在线读取与恢复) · [AI 使用报告](../../08-ai-and-contributions/11-android-workspace-read.md)

本次只验收阶段 B 的 Android 在线读取增量，负责人 CNnx686，正式 Milestone 延期。Windows 客户端及 API 使用 master [53f204d7371b5c0a9ff9b8771e0352bbf77d4571](https://github.com/CAPTCHA-Ma/KaiXu/tree/53f204d7371b5c0a9ff9b8771e0352bbf77d4571)。已包含 [#43 分库](https://github.com/CAPTCHA-Ma/KaiXu/pull/43)、[#49 工作区与队列](https://github.com/CAPTCHA-Ma/KaiXu/pull/49)、[#51 协作授权](https://github.com/CAPTCHA-Ma/KaiXu/pull/51)、[桌面 HTTP 修正](https://github.com/CAPTCHA-Ma/KaiXu/commit/c29ee5b3c0375011ef5b3e4e260c1a9dc6ee4fc0) 和 [#53 API](https://github.com/CAPTCHA-Ma/KaiXu/pull/53)。

## 2026-12-14 · PR #57 更新基线

[PR #57](https://github.com/CAPTCHA-Ma/KaiXu/pull/57) 从 [f41323a](https://github.com/CAPTCHA-Ma/KaiXu/commit/f41323a8f61c095023bd5e8341bcae1036088c6f) 合入 [master 3f86a678](https://github.com/CAPTCHA-Ma/KaiXu/commit/3f86a6782440af1c9fe9f1291239b85815790d2e)。唯一冲突为客户端变更记录，保留 [#58](https://github.com/CAPTCHA-Ma/KaiXu/pull/58) 的桌面 V23，Android 顺延到 V24。桌面目录与合入的 master 完全一致，Android 和共享源码、六张截图与原 PR 完全一致。

本轮使用 JBR 21.0.9，在 `apps/client` 执行下列命令。原 Gradle 后台进程意外退出后，改用独立进程构建。Android 10 项单测和共享 208 项 JVM 测试通过，无跳过。Lint 重新分析后通过，报告仍为 0 错误、2 条既有警告。调试包 SHA-256 为 `484cc708bea19a515f5b2a7fab5a33daac054f9d50470daa5a7ef1b69f5f2f78`，`apksigner verify --verbose` 通过。新旧 APK 摘要不同。

```powershell
./gradlew.bat --offline -PdesktopOnly=true :shared:jvmTest --rerun
./gradlew.bat --offline --no-daemon :androidApp:compileDebugKotlin --rerun :androidApp:packageDebug --rerun :androidApp:assembleDebug :androidApp:testDebugUnitTest --rerun :androidApp:lintAnalyzeDebug --rerun :androidApp:lintDebug --rerun
```

本轮未重新运行设备。下表和截图来自原 API 36 模拟器与 `53f204d` 桌面及服务的回环，不能据此认定在新版桌面上重做了跨端验证。可在本次合入提交的仓库根目录核对以下两条命令的输出，均应为空。

```sh
git diff --name-only f41323a8f61c095023bd5e8341bcae1036088c6f HEAD -- apps/client/androidApp apps/client/shared 'docs/04-testing/w11-12/*.png'
git diff --name-only 3f86a6782440af1c9fe9f1291239b85815790d2e HEAD -- apps/client/desktopApp services contracts
```

## 2026-12-14 · 原始设备与测试记录

Android 代码固定为 [828b0dc7859672461021eedf73bd49a54239077d](https://github.com/CAPTCHA-Ma/KaiXu/commit/828b0dc7859672461021eedf73bd49a54239077d)。调试 APK 的本次 SHA-256 为 `f3b94d5a94b2b87dc563506fd2a38df940fc475571b35b7871f4d6c17f349b71`，本地调试签名会影响独立构建的摘要。桌面与服务端版本见上。环境为 Windows、JBR 21.0.9、Gradle 8.13、Python 3.13.5、Uvicorn、独立 SQLite 和新建的 API 36 x86_64 模拟器（720 × 1520，300 dpi）。桌面使用真实登录、Room 和同步逻辑，操作由测试程序驱动。Android 运行调试 APK，由 ADB 和 UI Automator 点击原生 Compose 界面。

| 层次 | 核验与结果 |
| --- | --- |
| 构建及静态检查 | `:androidApp:assembleDebug`、`:androidApp:lintDebug` 通过。初次离线缺 Lint 依赖，联网补齐后发现调试回环配置缺少 includeSubdomains，设为 false 后全量命令成功。0 错误，保留原清单的应用图标、Android 12 备份规则两条警告。脚本 Ruff、阶段 B 契约检查（38 次合成交换）及差异空白检查通过。 |
| Kotlin 自动化 | Android 模块 [10 项 JVM 单测](../../../apps/client/androidApp/src/test/kotlin/com/kaixu/android/WorkspaceViewModelTest.kt) 和共享层 208 项 JVM 测试全部通过，无跳过。Android 单测读取 confirmed-read 和 access-change 合成样例，覆盖同版本课程投影替换、过期课程请求、登录及分页迟到、筛选与特殊字符游标、换号隔离、归档、越界任务、日期与带偏移精确时刻、401、403、404、超时、不可达、500/503 与重试。 |
| 桌面待同步 | 甲通过 API 建立课程、项目、任务并确认共享。乙接受邀请，桌面乙下载项目 v2，离线保存新说明后重开账号库。队列仍为同一操作，状态 PENDING，服务端仍是原稿。 |
| 模拟器读取 | 乙独立登录，只见[共享项目原稿 v2](v2.png)，仅显示「私人课程」。[任务详情](task.png)展示日期 2026-12-15，无零点、估时或执行记录。 |
| 断网与恢复 | 禁用模拟器 Wi-Fi 和移动数据，[正文立即收起](offline.png)。Windows 同步完成，队列为空，服务端同 ID 的版本为 3，离线期间未增加手机请求。重连重读得到[修订稿 v3](v3.png)。切后台再回前台，记录到同项目再次 GET 成功。 |
| 权限变化 | 乙在项目筛选下看到共享卡片，甲随后移除乙。点击原卡片，GET 404 后立即请求 `/workspaces?kind=PROJECT`，无旧游标。[原项目已消失](after-404.png)，乙仍能打开自己的项目和可见课程，无关联时不显示课程行，任务列表为空。 |
| 认证失效 | 测试控制端撤销乙的模拟器会话。手机刷新关联课程时先重读父项目，401 后[收起正文并要求重新登录](expired.png)。重新登录只读到自己的授权结果。初版脚本错误地期望由课程 GET 返回 401，已修正为核对父项目请求、重新认证、按原筛选读取首页三步。 |

**证据边界**　物理真机、生产 HTTPS、生产网络切换、Windows 图形界面操作未验。超时、不可达、5xx、同版本 PRIVATE 替换及分页中途拒绝为 Kotlin 替身证据。所有在线内容只在会话中读取。Android 未发出范围对账或破坏性清理请求，不据四个 GET 推断权威撤权。其余 #11 验收保持独立跟踪。

**接口偏差**　另用服务端 tests/conftest.py 的临时 ASGI 库和合成账号，经已有 API 创建 `estimatedMinutes=20`、`blockedNote="test"` 的任务。任务列表及详情均多出这两个非空字段，与[冻结 Task](../../../contracts/openapi-first-integration.yaml) 的 `unevaluatedProperties: false` 不符。已向协调人记录，请后端核对扩展字段兼容性。手机只将冻结字段映射到展示对象，不显示或存储扩展值。上表的双端流程用普通日期任务，与该独立偏差用例分开。

## 应用入口与边界

从本机任务首页进入「在线工作区」，登录后可按课程或项目、归档状态和关键词筛选。默认只读活动工作区。点卡片打开工作区及其任务，继续点任务进入详情，点「返回」重新读取父页。「刷新」回到当前筛选的第一页，详情刷新会以原 ID 重新授权。分页每次只保留当前页，游标作为不透明字符串编码。每次离开前台、断网、换号或刷新时丢弃上一轮结果。

Android 当前没有统一的账号注入。宿主按桌面约定提供安装 UUID 和服务根地址，认证仅使用既有 `POST /auth/login`，不存密码、刷新令牌或业务响应。退出在本机结束会话，不调用服务端注销。凭据失效后须重新登录。业务请求限定在 [四个 GET](../../../contracts/workspace-stage-b.md#3-uc12-只读视图与字段差异)。本机任务与草稿始终在原导航条目下，在线页不打开账号库或队列。未提交的搜索输入只在该页面的生命周期内按账号隔离。普通 403/404 不删除草稿。

## 独立运行

准备 JBR 21、Android SDK 36、platform-tools、Python 3.13、uv 和本仓库 Gradle Wrapper。以下 PowerShell 命令从仓库根目录运行，`JBR_HOME` 和 `ANDROID_HOME` 指向本机安装。调试包使用默认回环服务，首次构建允许联网下载依赖。验收脚本只允许专用新建的 `W1112_` 模拟器，测试期间切换该模拟器的网络。不要使用已有用户数据、物理设备或生产服务。

```powershell
$env:JAVA_HOME = $env:JBR_HOME
$env:KAIXU_API_URL = 'http://127.0.0.1:8000/api/v1'
$check = Join-Path $env:TEMP ("w1112-" + [guid]::NewGuid())
$env:ANDROID_AVD_HOME = Join-Path $check 'avd'
New-Item -ItemType Directory -Path $env:ANDROID_AVD_HOME -Force | Out-Null
Push-Location apps/client
./gradlew.bat :androidApp:assembleDebug :androidApp:testDebugUnitTest :shared:jvmTest :androidApp:lintDebug
./gradlew.bat -PdesktopOnly=true -I ../../docs/04-testing/w11-12/verify.gradle "-PphoneArgs=$check/phone.args" :desktopApp:phoneCheckClasspath
Pop-Location
uv run --project services/api --locked python scripts/check_stage_b_contract.py
uv run --project services/api --locked ruff check docs/04-testing/w11-12/verify.py
git diff --check origin/master...HEAD
```

安装 `system-images;android-36;default;x86_64` 后，选一个未使用的偶数控制台端口。下例用 5588。启动后等 `sys.boot_completed` 为 1，再运行测试。需要重测时新建独立 AVD，或在本次专用模拟器卸载刚刚安装的测试包。测试前确认安装包名 `com.kaixu.demo` 在该 AVD 上不存在。

```powershell
'no' | & "$env:ANDROID_HOME/cmdline-tools/latest/bin/avdmanager.bat" create avd -n W1112_check -k 'system-images;android-36;default;x86_64' -d pixel_6
Start-Process -WindowStyle Hidden -FilePath "$env:ANDROID_HOME/emulator/emulator.exe" -ArgumentList '-avd W1112_check -port 5588 -no-window -no-audio -no-snapshot -gpu swiftshader_indirect -cores 2 -no-boot-anim'
adb -s emulator-5588 shell getprop sys.boot_completed
uv run --project services/api --locked python docs/04-testing/w11-12/verify.py emulator-5588 "$check/phone.args" "$check/screens"
adb -s emulator-5588 emu kill
```

[验收脚本](verify.py) 仅监听随机回环端口，经 `adb reverse` 暂时映射模拟器的 8000 端口。脚本在临时目录创建 SQLite 测试库，并通过 API 注册合成账号、确认共享、接受邀请及移除成员。这些操作属于验收准备。[Gradle 脚本](verify.gradle) 只在显式指定时加载[桌面测试入口](desktop/PhoneCheck.kt)，从独立进程使用现有 DesktopApi、账号 Room 和同步用例。所有截图输出到指定目录，命令行不传账号密码或令牌。正常运行时临时服务库和桌面库随脚本退出清理。复验时可对照下表，也可直接在模拟器点击「在线工作区」连接自行准备的隔离测试服务。
