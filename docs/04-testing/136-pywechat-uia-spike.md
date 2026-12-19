# #136 实验报告：基于 `pywechat`/`pyweixin` 纯 Windows UIA 只读微信快照可行性验证

2026-12-19 · 实验分支 `spike/136-pywechat-uia-readonly`（基线 `origin/master` `d33fe56bab1e13697f26008abd57239e4e045535`）· Refs [#136](https://github.com/CAPTCHA-Ma/KaiXu/issues/136) · [ADR-120](../adr/ADR-120-workspace-source-feeds.md) · [本机桥接使用说明](../../services/api/src/kaixu_api/local_bridge/README.md)

> **核心结论：No-Go（不建议合入主干或接入桌面端默认功能）**。
> 在本机实测的 Windows 微信 **4.2.1.11** 客户端上，纯 Windows UIAutomation（UIA）仅能看到外层 `Qt51514QWindowIcon` 与空的 `MMUIRenderSubWindow` 壳容器，**完全无法暴露 `mmui::MainWindow` 及群列表/成员/消息 UI 树**；且上游 `Hello-Mr-Crab/pywechat` 亦已确认微信 4.1+ 收紧无障碍策略后，Windows「讲述人」及注册表唤醒方式已失效。同时，即便在历史开放 UI 树的账号上，`pyweixin` 读消息仍存在抢占前台焦点与窗口置顶、模拟键鼠滚动风控、缺失稳定成员/消息 ID、缺失时间戳或可信附件摘要等结构性阻塞。按实验止损准则，**E3 及时止损（未修改桌面端）**，仅在实验分支保留已验证的纯只读后端适配器原型、默认关闭的门控端点与完整合成单元测试。

## 1. 实验环境与安全边界

- **操作系统与运行时**：Windows 桌面环境，Python `3.13.5`，`uv 0.11.19`。
- **本机微信版本**：`Weixin.exe` **4.2.1.11**（`ProductName: Weixin`，简体中文，登录态运行且主窗口可见、未最小化）。
- **上游依赖与隔离方式**：在仓库外临时目录建立独立隔离虚拟环境（未改动 `services/api/pyproject.toml` 与 `services/api/uv.lock`），浅克隆 `https://github.com/Hello-Mr-Crab/pywechat`（提交 `57f4807`，包版本 `pywechat127==1.9.8`），安装 `pywinauto==0.6.9`、`comtypes==1.5.0`、`pywin32==312`、`psutil==7.2.2`。
- **安全与隐私红线执行情况**：
  - 全程仅执行 **2 次** 轻量、非侵入式纯只读窗口/UIA 树探测，未触发任何微信强退或风控；
  - 严禁且未调用任何发消息、回复、群发、加好友、点击或按键操作；
  - 严禁且未读取微信进程内存、提取密钥或解密本地加密数据库；
  - 探测脚本与本报告严格脱敏，仅记录控件类型、类名、窗口尺寸与节点计数，**零真实群名、零微信号/昵称、零真实聊天内容、零本机个人目录路径**。

## 2. E2 本机实测过程与客观结果

### 2.1 执行的命令与输出摘要

1. **客户端版本与运行状态核查**（PowerShell）：
   ```powershell
   (Get-Item '<ProgramFiles>\Tencent\Weixin\Weixin.exe').VersionInfo | Select-Object FileVersion, ProductVersion, ProductName
   ```
   结果：`FileVersion = 4.2.1.11`，`ProductVersion = 4.2.1.11`，`ProductName = Weixin`；检测到 5 个 `Weixin.exe` 进程与多个 `WeChatAppEx.exe` 子进程，主窗口标题为 `微信`。

2. **探测 #1：纯只读 `pywinauto` UIA 树结构统计**（隔离虚拟环境执行，无点击/按键/置顶）：
   - Windows 讲述人状态：`narrator_running = false`；
   - COM 异常计数：`uia_errors = []`（**零 COM 异常**）；
   - 主窗口（`win32_class = Qt51514QWindowIcon`，`is_visible = true`，`is_iconic = false`，尺寸 `1956x971`）：
     - `uia_class = "Qt51514QWindowIcon"`，**`has_mmui_class = false`**；
     - 直接子节点仅 3 个 `Pane`：`Chrome_WidgetWin_0`（1）、`Qt51514QWindowIcon`（1）、`MMUIRenderSubWindow`（1）；
     - 全部后代节点共 33 个，全部来自内嵌 Chromium 子视图（`RootView`、`BrowserView`、`OmniboxViewViews`、`ImageButton` 等），**`sampled_list_items = 0`**，无任何聊天列表、会话列表或联系人控件；
   - 另外 2 个可见 `Qt51514QWindowIcon` 独立窗口（尺寸 `862x1091`、`982x851`）：
     - 同样 `has_mmui_class = false`，后代总数仅为 `1` 与 `2`（仅空 `Qt51514QWindowIcon` / `MMUIRenderSubWindow` 面板），**`sampled_list_items = 0`**。

3. **探测 #2：纯只读 `pyweixin.Tools` 探测**（隔离虚拟环境执行，无点击/按键/置顶）：
   ```json
   {
     "is_weixin_running": true,
     "pyweixin_detected_version": "4.2.1.11",
     "pyweixin_detected_language": "简体中文",
     "where_weixin_found": true,
     "get_weixin_hwnd": 0,
     "main_window_mmui_exists": false,
     "main_window_selector": {
       "title": "微信",
       "class_name": "mmui::MainWindow",
       "framework_id": "Qt"
     },
     "warnings": []
   }
   ```
   结果：`pyweixin` 可识别进程、版本与语言，但 `Tools.get_weixin_hwnd()` 返回 `0`，`Main_window.MainWindow`（要求 `class_name = "mmui::MainWindow"`）在本机完全不可匹配。

### 2.2 关键可行性问题逐项核验

| 核查项 | 实测 / 源码审计结论 | 证据来源 |
| --- | --- | --- |
| 本机微信版本 | `Weixin 4.2.1.11`（简体中文） | `Weixin.exe` 文件版本 + `GlobalConfig.Version` |
| 是否必须开启「讲述人」唤醒 UI 树 | **开启讲述人亦已失效**。上游 `Hello-Mr-Crab/pywechat/Weixin4.0.md` 明确记载：微信 4.1+ 收紧无障碍策略后，讲述人及修改讲述人注册表均无法唤醒从未开启过无障碍模式的账号 UI 树，仅少量历史老号仍可见 | 本机探测 #1/#2 + 上游 `Weixin4.0.md` |
| 是否出现 COM 异常 | **否**（`uia_errors = []`）。说明并非本机 COM/权限故障，而是微信 4.2.x 主动不暴露 `mmui::*` 控件树 | 探测 #1 输出 |
| 是否抢占前台窗口焦点 | **是**（只要进入读群/读消息流程）。审计 `pyweixin` 源码（`WeChatTools.py`、`WeChatAuto.py`、`utils.py`）确认：`Navigator.open_weixin` / `open_dialog_window` / `open_chat_history` 均调用 `MoveWindow`、`SetWindowPos(HWND_TOPMOST)`、`click_input`、`set_text`、`type_keys` 与 `pyautogui.press` 驱动键鼠翻页，会强制置顶并抢占焦点 | `pyweixin` 源码审计 |
| 能否稳定提取发送人 / 时间 / 正文 / 附件 | **否**。1）本机 4.2.1.11 提取数为 0；2）即便在 UI 树可见账号上，UIA 仅可见显示名，无法获得稳定 `wxid` / `groupId` / `messageId`（同名或改昵称即冲突）；3）`Messages.pull_messages` 完全不返回时间戳；4）`Messages.dump_chat_history` 需弹历史记录独立窗并用正则从拼接文本中抽取时间（红包/转账无时间戳）；5）附件只有 UI 标签文本，缺少独立可信字节数与 SHA-256/MD5，无法满足 KaiXu 附件校验契约；6）遇未适配 `mmui::*` 类名时上游解析函数存在 `UnboundLocalError` 风险 | `pyweixin/utils.py`、`WeChatAuto.py` 源码审计 |

### 2.3 成功项与阻塞项汇总

- **成功项**：
  - 在隔离虚拟环境中可零污染安装并运行 `pywinauto` / `pyweixin`；
  - 纯只读探测可稳定识别微信运行状态、客户端版本（`4.2.1.11`）、界面语言及顶层 Win32 窗口，且无 COM 异常、未触发风控；
  - 后端独立只读适配器 + 默认关闭门控端点 + 120 秒冷却 + 同目录临时文件原子替换原型已通过全部合成测试，与既有 `kaixu-wechat-v1` 及 `status` / `groups` / `members` / `messages` 契约完全兼容。
- **失败 / 硬阻塞项**：
  - **硬阻断 1（UI 树不可见）**：微信 `4.2.1.11` 仅暴露空 `Qt51514QWindowIcon` / `MMUIRenderSubWindow`，`mmui::MainWindow` 与所有会话/群/成员/消息控件不可见，且讲述人唤醒已失效；
  - **硬阻断 2（交互侵入与风控）**：`pyweixin` 实际拉取群/成员/消息必须前置置顶窗口并模拟真实鼠标点击与键盘滚动，无法静默运行且存在微信 4.1+/4.2.x 强退风控；
  - **硬阻断 3（数据契约缺口）**：缺少稳定 ID、稳定时间戳及可信附件摘要，且高度脆弱地耦合于微信小版本 Qt/mmui 控件类名。

## 3. E1 后端只读适配器原型与自动化验证

在实验分支 `spike/136-pywechat-uia-readonly` 上实现了隔离的后端只读适配原型（默认完全关闭，对既有流程零影响）：

- 新增纯只读适配器 [pywechat_uia.py](../../services/api/src/kaixu_api/local_bridge/pywechat_uia.py)：
  - 仅定义只读探测与规范化能力（`normalize_snapshot`、`write_snapshot_atomic`、`CooldownGuard`、`PyWeChatUiaReader`），静态隔离所有写/发消息/内存读取/数据库解密接口；
  - 将只读抓取结果规范化为标准 `kaixu-wechat-v1` UTF-8 JSON（上限 32 MiB，上海时区偏移 ISO-8601，确定性别名与消息 ID）；
  - 通过同目录 `.json.lock` 互斥与 `.part` 临时文件 `fsync` + `os.replace` 原子替换 `KAIXU_WECHAT_EXPORT`，任何校验或写入失败均保留旧快照并清理残留文件；
  - 实机 `PyWeChatUiaReader` 在探测不到 `mmui::MainWindow` 时直接返回 `503 SOURCE_BLOCKED` 止损，不抢占焦点、不模拟键鼠、不拉起讲述人。
- 在 [app.py](../../services/api/src/kaixu_api/local_bridge/app.py) 与 [protocol.py](../../services/api/src/kaixu_api/local_bridge/protocol.py) 接入受门控端点 `POST /v1/WECHAT/experimental-uia-refresh`：
  - 未设置或非 `KAIXU_EXPERIMENTAL_PYWECHAT_UIA=true` 时直接返回 `404 NOT_FOUND`；
  - 开启后复用既有 `guard()`（回环 Host/Origin、随机令牌、禁止 `Authorization`、128 KiB 载荷限制与 `Cache-Control: no-store`）；
  - 强制服务端冷却保护（下限 120 秒，不可通过环境变量调低），冷却期内返回 `429 SOURCE_RATE_LIMITED` 与 `Retry-After`；
  - 响应仅返回脱敏摘要与新 `snapshotVersion`，零本机路径回显。
- 新增合成单元测试 [test_pywechat_uia.py](../../services/api/tests/test_pywechat_uia.py)：
  - 覆盖默认关闭 404（含空值/`false`/`0`/`1`/`yes`）、`guard()` 鉴权与参数校验、原子替换与新 `snapshotVersion` 与下游 `/status`/`/groups`/`/members`/`/messages` 联通、120 秒冷却 429 + `Retry-After`、异常与超限保留旧快照、以及 AST 级零发送/零内存/零数据库解密静态检查。
- 实际执行的回归验证命令（均在 `services/api` 目录）：
  - `uv run --locked ruff check src tests`：通过（`All checks passed!`）；
  - `uv lock --check`：通过（`Resolved 63 packages`，`uv.lock` 未被污染）；
  - `uv run --locked pytest`：全量 **217 项通过**（`217 passed, 1 warning in 323.61s`，含新增 `tests/test_pywechat_uia.py` 13 项及既有 `tests/test_local_bridge.py` 15 项，零回归失败）。

## 4. E3 桌面端决策：及时止损

依据实验准入规则：E2 在本机真实微信 `4.2.1.11` 上存在**不可绕过的 UI 树不可见硬阻断**，且上游方案本身存在焦点抢占、键鼠模拟风控与数据契约缺口。因此执行**及时止损**，**不对 `apps/client/desktopApp` 做任何修改**，不在桌面端引入不可用或高风险的实验按钮，仅保留经单测验证的后端只读适配原型在实验分支中归档。

## 5. 与现有 KaiXu 快照架构对比

| 维度 | 现有方案（`KAIXU_WECHAT_EXPORT` 授权快照 + `wechat_share`） | 实验方案（`pywechat`/`pyweixin` 纯 Windows UIA） |
| --- | --- | --- |
| 微信版本兼容性 | 与微信客户端版本完全解耦，3.9 / 4.1 / 4.2+ 均稳定工作 | 强耦合 Qt/`mmui::*` 控件树；实测微信 `4.2.1.11` 普通账号完全不可见 |
| 风控与合规边界 | 零进程接触、零窗口操控、零键鼠模拟，符合 ADR-081 / ADR-120 | 即使在可见账号上也需置顶窗口与模拟键鼠翻页，存在 4.1+ 强退风控 |
| 用户体验干扰 | 无前台抢占，随时在后台按 SHA-256 `snapshotVersion` 探测刷新 | 刷新时强制抢占前台焦点、置顶并滚动微信窗口，干扰当前工作 |
| 数据完整性 | 明确账号/群/成员别名、带时区时间戳、附件独立字节数与 SHA-256/MD5 | 无稳定内部 ID、`pull_messages` 缺时间戳、附件无独立可信摘要 |
| 隐私与最小授权 | 仅保存用户主动勾选/授权导出内容 | 一旦打开会话滚动易误读非目标消息，需额外过滤与冷却兜底 |
| 工程维护成本 | 低，零平台原生 RPA 依赖 | 高，依赖 Windows COM/pywinauto/桌面会话且随微信小版本频繁失效 |

## 6. Go / No-Go 建议与下一步

- **正式结论：No-Go**。不建议将 `pywechat`/`pyweixin` UIA 方案合入 `master` 或作为桌面端默认刷新能力交付。
- **下一步建议**：
  1. **维持并增强现有标准快照主路径**：继续以 `kaixu-wechat-v1` + 原子替换 + `snapshotVersion` 作为微信只读接入的唯一主干协议，优先改善用户主动导入体验（如批量粘贴/拖放解析、已授权本地导出工具对接、更顺畅的 `wechat_share` 交互）。
  2. **长期观察而非强行对抗风控**：不采用内存读取、数据库解密、Hook 注入或 OCR 模拟键鼠翻页等高风险绕过手段；仅当未来微信官方提供受控的无障碍规范支持或官方本地只读导出接口时，再基于本实验分支的纯只读适配器契约重新评估。
  3. **分支处置**：保留 `spike/136-pywechat-uia-readonly` 作为 Issue #136 的实证留痕分支，不合入 `master`。
