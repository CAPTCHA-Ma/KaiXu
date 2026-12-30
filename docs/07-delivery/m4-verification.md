# M4 发布验收报告

**2026-12-30 · 1.0.0 候选版 · 暂未通过发布验收**

本地自动化回归、数据库迁移和试打包已通过。安装包使用示例域名，APK 使用临时证书。正式签名、预发布服务和双端实机结果尚未核实，当前产物仅供测试。

本次检查基于 [f2976cf](https://github.com/CAPTCHA-Ma/KaiXu/commit/f2976cf) 和 [#163](https://github.com/CAPTCHA-Ma/KaiXu/issues/163) 的本地改动。验收条件见[客户端与服务端接入方案](../03-design/system-design/09-client-server-integration-plan.md)。

## 自动化回归

Windows 上使用 JBRSDK 21、Android SDK 36 和服务端虚拟环境。按用例去重，**916 项通过，0 项失败**。

| 测试 | 常规通过 | 单独补测通过 | 核对内容 |
| --- | ---: | ---: | --- |
| `pytest -q` | 211 | 0 | 接口、权限、数据迁移与同步 |
| `:shared:jvmTest` | 313 | 0 | Room 升级、队列、时段关联与冲突 |
| `:desktopApp:test` | 357 | 4 | 排期、界面、资料版本与来源 |
| `:androidApp:testDebugUnitTest` | 31 | 0 | 账号、日程、阶段和步骤显示 |
| 合计 | 912 | 4 | |

常规命令见[仓库首页](../../README.md)。桌面测试默认跳过四个依赖本地服务的用例。本次用临时 SQLite、合成账号和模拟来源补跑四项，同时复跑 19 项周排程测试。复跑项未重复计数。服务端另有一条 Starlette 测试客户端的弃用提示。

- [资料版本](../04-testing/80-desktop/serve.py)使用两个 API 实例，验证双账号读取、历史版本和受限操作。
- [模拟 Canvas](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/SourceLiveTest.kt)首次运行因旧设置入口超时。更新用例后先核对设置页绑定卡片，再单独加载模拟来源页面，验证版本变更、暂停、重试和退出隔离。
- [工作区来源](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/WorkspaceFeedLiveTest.kt)使用临时桥接和合成附件。沿用 [#120 的样例](../04-testing/120-windows/verify.py)，按当前模型建临时库，未执行旧脚本限定在 0016 的迁移断言。

## 迁移与打包

| 检查项 | 实测结果 | 未覆盖范围 |
| --- | --- | --- |
| [Room v16 → v17](../../apps/client/shared/src/jvmTest/kotlin/com/kaixu/data/datasource/local/SpaceMigrationTest.kt) | 打开构造的 v16 文件，保留有效关联、笔记、专注目标及完成状态，跳过已删除时段 | 旧版 Android 应用的私有库 |
| [PostgreSQL 16.6](../../services/api/migrations/versions/0020_work_session_stage_ids.py) | 隔离空库先升级至 0019，再到 0020。确认 `stage_ids` 为非空 JSONB，默认 `[]` | 生产数据副本、恢复耗时 |
| [阶段同步](../../services/api/tests/test_work_session_stage_ids.py) | 个人更新未改变共享范围版本，工作区返回内容不含他人时段及 `stageIds` | 正式安装包之间的同步 |
| Windows | 已生成 MSI 和 EXE。MSI 解包后能启动并建库。另测桌面应用目录，窗口响应正常，启动器载入包内 HTTPS 地址，Room v17 完整性检查通过 | 安装向导、快捷方式、覆盖安装与卸载 |
| Android | Debug 和 Release APK 构建成功。Release 包名为 `com.kaixu.android`，版本 `1.0.0 (2)`，临时签名校验通过 | 正式签名与真机安装 |
| 构建保护 | HTTPS 回环地址被拒绝，未提供签名配置时 Release 构建被拒绝 | 实际域名解析、TLS 证书及服务可用性 |

## 待完成的实机验收

使用同一套 HTTPS 预发布服务。账号 A 在 Windows 和 Android 同时登录，账号 B 使用另一台设备或独立用户环境。以下流程用于核对个人排期与共享任务的边界。

```mermaid
sequenceDiagram
    participant W as Windows · A
    participant S as 预发布服务
    participant M as Android · A
    participant B as 项目成员 B
    W->>S: 新建共享任务，安排本人时段
    M->>S: 刷新任务和日程
    S-->>M: 任务、步骤及 A 的时段关联
    B->>S: 查看共享任务
    S-->>B: 共享进度，不含 A 的时段
    W->>S: 移除成员 B
    B->>S: 重连并请求原项目资料
    S-->>B: 拒绝访问
```

| 对应用例 | 操作 | 通过标准 |
| --- | --- | --- |
| T01、T08 | 安装后冷启动，按图操作。在手机改期并完成任务，电脑重开任务，连续刷新两次 | 两端编号、状态和日期一致，无重复时段。Android 只能查看阶段和步骤 |
| T02、T03、T06、T07 | 断网编辑并重启，模拟回执丢失、同字段冲突和分页中断 | 队列可恢复，同一操作只生效一次，冲突可见，已删除任务不复活 |
| T04、T05 | 切换账号，移除成员后让旧设备重连、重新加入 | 旧账号响应不进入新账号，撤权后不能读取项目或下载附件，旧写入不重放 |
| T09 | 保留旧库、未提交记录和附件，按[升级说明](README.md)逐项核对并演练回退 | 同包升级后记录完整。换包名时逐项确认已同步数据和留在旧包的内容 |

每项记录安装包摘要、服务版本、设备、操作时间、实际结果和脱敏截图。若出现越权、丢失或重复写入，暂停发布，保留原库和待提交记录。实机验收及独立评审完成后再决定是否发布。
