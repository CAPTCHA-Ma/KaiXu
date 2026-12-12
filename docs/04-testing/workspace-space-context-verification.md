# 工作区账号隔离与 Room v7 验证

[PR #43](https://github.com/CAPTCHA-Ma/KaiXu/pull/43) · [#11 定稿](https://github.com/CAPTCHA-Ma/KaiXu/issues/11#issuecomment-7642285194) · [验收矩阵](../03-design/workspace-account-integration.md#7-验收矩阵)

本批对应内部 M2-首轮账号同步联调，负责人 CNnx686，GitHub Milestone 暂空。已核对 [#25](https://github.com/CAPTCHA-Ma/KaiXu/pull/25) 合并后的 [master 基线](https://github.com/CAPTCHA-Ma/KaiXu/commit/7ff174fbf0b9a1f953b1835eee69160f2ff20f7d)。身份和字段取自[冻结契约](https://github.com/CAPTCHA-Ma/KaiXu/blob/28f92fabe53c4462eb0af04bd560c14a93d567d7/contracts/openapi-first-integration.yaml)与[脱敏样例](https://github.com/CAPTCHA-Ma/KaiXu/blob/cedb15ad025adbfc101d2ff085eaf2614f0128e0/contracts/examples/workspace-sync/README.md)。

## 验证范围

使用 Windows 临时目录、合成 UUID、可注入会话事件和真实 Room 文件。为避免触碰用户数据，每个测试单独建立根目录。独立库、甲库、乙库分别位于 `local/kaixu.db`、`accounts/<甲 UUID>/kaixu.db`、`accounts/<乙 UUID>/kaixu.db`。默认生产入口没有登录控件，启动仍进入独立库。

| 场景 | 操作与断言 | 可复验入口 |
| --- | --- | --- |
| 旧库升级 | 由提交的 v6 schema 建库，写入已归档课程、关联项目和文本资料。升级后核对 ID、归档时间、关联、说明、所有者、时间戳、服务端版本及本地修订。恢复课程并解除项目关联。 | [SpaceMigrationTest](../../apps/client/shared/src/jvmTest/kotlin/com/kaixu/data/datasource/local/SpaceMigrationTest.kt) |
| 新建与升级对照 | 两个文件均由 Room 打开，核对 user_version、列、索引、外键及 foreign_key_check。同所有者同类型不能复用归档名，不同所有者可同名。PRIVATE 关联不存 ID，改说明保留投影，外键拒绝缺失课程。验证空依赖、待处理状态和超长字符串 revision。 | [v7 结构快照](../../apps/client/shared/schemas/com.kaixu.data.datasource.local.database.KaiXuDatabase/7.json) · [迁移](../../apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/database/migrations/Migration6To7.kt) |
| W11-01 | 独立库新建课程及关联项目，甲、乙首次打开为空，互相按 ID 查询无结果。退出后独立数据和引用原样恢复。同一 UUID 大小写对应同一文件。 | [DesktopSpaceTest](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/DesktopSpaceTest.kt) |
| W11-02 | 人为挂起甲的 Room 查询结果与 Flow 回调，在乙挂载后忽略取消并放行两者。只有乙能发布，甲的任务访问和工作区写入被拒。编辑弹窗打开时切到乙，核对前进、后退、详情、搜索、草稿与目录。 | [DesktopSpaceTest](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/DesktopSpaceTest.kt) · [WorkspaceScreenTest](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/WorkspaceScreenTest.kt) |
| W11-11 | 甲库预置一条 PENDING，在事务写入课程后发退出，旧源拒绝新调用。放行后同一事务继续写关联项目。独立库和乙库为空，再登录甲找回两条记录，关闭后重开三库，仅甲保留命令。 | [DesktopSpaceTest](../../apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/DesktopSpaceTest.kt) |
| 失败与关闭 | 非 UUID 和目标目录不可用时保持锁定，解除故障后重试同一账号。在甲事务执行期间请求乙，再关闭窗口，验证关闭等到事务结束、甲重开后可读且未创建乙库。宿主关闭后不接受新事件或旧源读写。 | [DesktopAppContainer](../../apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/app/DesktopAppContainer.kt) |

## 执行与结果

2026-12-11 Windows 实测通过。共享 JVM 40 套件 193 项，桌面 12 套件 72 项，均为 0 失败、0 错误、0 跳过。除上表外，普通创建、编辑、归档、恢复、关联调整、读取失败重试和旧版本升级回归均通过。[Windows 测试摘要](workspace-space-context-windows.txt) · [切换到乙后的目录截图](screenshots/workspace-space/account-switch.png)

代码提交 [1e28752271fdebb330e153bb3d7e45b448ed0378](https://github.com/CAPTCHA-Ma/KaiXu/commit/1e28752271fdebb330e153bb3d7e45b448ed0378) 的 [push](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48931853794) 和 [pull_request](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48931857326) 均通过。核对 push 的 JUnit XML，shared 193 项、desktopApp 72 项，失败、错误、跳过均为 0。最终文档提交对应的运行链接见 PR 正文。

[首次 PR 检查](https://github.com/CAPTCHA-Ma/KaiXu/actions/runs/48931386698) 在 ScheduleDatabaseTest 第 119 行创建故障触发器时触发 SQLite 错误 5。测试另开原生连接与 Room 争用写锁。任务删除和工作区重新关联两处夹具改用 Room 的 useWriterConnection，保留事务故障、回滚和重试断言。旧版文件仍按对应 schema 独立构建。

Windows 11 x64，JBR SDK 21.0.9+1-b1038.91，Gradle Wrapper 8.13。工作目录为 `apps/client`。本机已缓存依赖，`JBR_HOME` 指向 JBR SDK 根目录。限制单个 Gradle worker，桌面测试按类分 JVM 执行。临时初始化脚本只设置桌面 Test 的 `maxParallelForks = 1` 和 `forkEvery = 1`。

```powershell
$env:JAVA_HOME = $env:JBR_HOME
$env:JAVA_TOOL_OPTIONS = '-XX:ActiveProcessorCount=2'
$env:KAIXU_SCREENSHOT_DIR = "$env:TEMP\kaixu-11-space-screens"
@'
allprojects {
    tasks.withType(Test).configureEach {
        if (project.name == 'desktopApp') {
            maxParallelForks = 1
            forkEvery = 1
        }
    }
}
'@ | Set-Content -Encoding Ascii -LiteralPath "$env:TEMP\kaixu11-forks.gradle"
.\gradlew.bat --offline --daemon --max-workers=1 --init-script "$env:TEMP\kaixu11-forks.gradle" --console=plain -PdesktopOnly=true "-PjbrHome=$env:JBR_HOME" '-Dorg.gradle.jvmargs=-Xmx1100m -Dfile.encoding=UTF-8' '-Pkotlin.compiler.execution.strategy=in-process' :shared:jvmTest :desktopApp:test
git diff --check 7ff174fbf0b9a1f953b1835eee69160f2ff20f7d HEAD
```

## 第二批接入点与限项

- [会话边界](../../apps/client/shared/src/commonMain/kotlin/com/kaixu/core/session/README.md)说明如何注入服务端确认的账号 ID。尚未接入真实登录、GET /me 或远端订阅。注入流只模拟身份事件，无法代替鉴权。独立库无自动导入或上传路径。
- 后续在当前挂载的 [LocalDataSources.writeTransaction](../../apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/LocalDataSources.kt) 内接入工作区命令与 [sync_outbox](../../apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/entity/SyncEntities.kt)。范围版本保存十进制字符串，完整合并后才能推进。回调保留发起时的 DesktopSpace，通过 publishIfCurrent 发布。
- 预置命令只验证持久化与隔离。命令原子入队、KEEP/CLEAR/SET 远程语义、联网恢复、回执与同步状态 UI 留给第二批。尚未实测真实共享授权与撤权、Android 双端或完整原生窗口进程重启。
