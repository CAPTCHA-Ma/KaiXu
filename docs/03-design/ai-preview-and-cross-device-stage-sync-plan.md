# AI 建议预览编辑增强 & 跨设备阶段同步与 Android 只读透出实现计划

> 承接分支：`feat/159-task-breakdown-milestones`（基础文档见 [task-breakdown-milestone-plan.md](file:///d:/Code/SAD/Project/docs/03-design/task-breakdown-milestone-plan.md)）
> 目标：在已完成桌面端「阶段拆分 + 阶段↔时段单向锚定 + AI 建议生成」的基础上，补齐以下两项高价值能力：
> 1. **功能 A（桌面端）**：AI 建议预览支持行内微调阶段名、估时、目标与增删改步骤，并支持在采纳时选择 **「追加」** 或 **「替换现有未开始阶段」**；
> 2. **功能 B（服务端 + 共享同步层 + 桌面端 + Android 端）**：打通个人工作时段与任务阶段关联（`stageIds`）的跨设备同步，并在 Android 端日程、任务、在线工作区与专注视图中提供只读透出。

---

## 0. 全局设计不变量（铁律）

在两项功能的整个实现过程中，必须严格维持以下既定架构与产品边界：

1. **绑定粒度唯一性**：客户端 UI 与服务端同步协议仅承载 **阶段（Stage）↔ 工作时段（WorkSession）** 关联；不重新引入步骤级时段绑定，也不恢复已移除的大纲模式或静态预设模板。
2. **隐私绝对隔离**：`work_session` 及其 `stageIds` 属于用户私人执行计划，**只允许** 出现在 `/work-sessions` 与 `/sync/pull?scopeKey=me` 中；变更只递增 `ME_SCOPE` 版本号，**严禁** 写入 `workspace:{id}` 范围或泄漏到任何共享项目、共享任务接口响应与成员视图中。
3. **同步回执向后兼容**：新增 `stageIds` 字段不得破坏旧客户端已持久化同步命令的 `payload_hash`（SHA-256 幂等校验），也不得在面对未升级的旧服务端快照时误删本机已有的 `work_session_milestones` 绑定。
4. **本地字段不上传**：`localNotes`、`focusTargetSeconds` 继续维持纯本地语义，不进入同步负载。

---

## 1. 功能 A：AI 建议预览行内微调 &「追加 / 替换现有未开始阶段」

### 1.1 现状与痛点

当前实现位于 [BreakdownPanel.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/BreakdownPanel.kt) 与 [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt)：

- `AiBreakdownDialog` 生成预览后，仅允许对整张阶段卡或单条步骤做勾选开关，**无法**在采纳前修改阶段名称、估时、目标描述或增删改具体步骤；
- 整张阶段卡使用了外层 `.toggleable(...)`，若直接塞入输入框会导致点击输入时误触发整卡反选；
- 点击「采纳所选」目前固定执行 `onApply(task.stages + chosenStages)`，无法在重新拆解任务时一键替换原有的未开始（`TODO`）阶段。

### 1.2 数据模型与纯函数设计

在 [BreakdownPanel.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/BreakdownPanel.kt)（或拆出独立逻辑文件 `AiBreakdownDraft.kt` 以便单元测试）中定义可编辑草稿模型与纯函数：

```kotlin
internal enum class AiStageApplyMode {
    /** 追加到现有阶段末尾（默认） */
    APPEND,
    /** 保留进行中/已完成阶段，用所选建议替换现有全部未开始（TODO）阶段 */
    REPLACE_TODO,
}

internal data class AiStepDraft(
    val id: String,
    val text: String,
    val selected: Boolean = true,
)

internal data class AiStageDraft(
    val id: String,
    val name: String,
    val goal: String,
    val estimatedMinutes: Int?,
    val selected: Boolean = true,
    val steps: List<AiStepDraft>,
)
```

#### 核心纯函数 `mergeAiSuggestedStages(...)`

```kotlin
internal fun mergeAiSuggestedStages(
    existing: List<TaskStage>,
    adopted: List<TaskStage>,
    mode: AiStageApplyMode,
): List<TaskStage>
```

合并规则：
1. **`APPEND` 模式**：直接返回 `existing + adopted`，随后按顺序规范化 `sortOrder`（`1..n`）。
2. **`REPLACE_TODO` 模式**：
   - 保留所有 `status != TaskStatus.TODO` 的阶段（即 `IN_PROGRESS` 与 `COMPLETED`），维持其原始相对顺序；
   - 收集被移除的 `TODO` 阶段 ID 集合 `removedIds`；
   - 对保留阶段的 `dependsOn` 过滤掉 `removedIds`，避免遗留悬空前置依赖；
   - 将规范化后的 `adopted` 追加在保留阶段之后，并重新按 `1..n` 分配 `sortOrder`。
3. **联动解绑机制**：沿用 `DefaultTaskRepository` 现有的 `pruneMissingTargets` 逻辑——当更新后的 `task.stages` 保存入库时，原本关联到被替换 `TODO` 阶段的 `work_session_milestones` 记录会自动清理，无需额外手工删表。

### 1.3 交互与 UI 改造方案

#### A. 预览卡片改为「行内可编辑 Porcelain 卡片」（整任务拆解态）

- **解耦点击区域**：移除整张阶段卡的 `.toggleable(...)`，仅将左侧勾选圆点 `AiCheckDot`（28dp 点击热区）绑定阶段选中状态，避免输入文字时误反选卡片。
- **卡片头部（紧凑单行）**：
  - 左侧：`AiCheckDot`（切换本阶段是否采纳）；
  - 中部：无边框/轻边框行内输入框编辑 **阶段名**（`testTag("ai-stage-name-$index")`）；
  - 右侧：复用现有 `DesktopDurationUnitInput`（或紧凑分钟/小时切换输入）行内微调 **阶段估时**（支持清空为未设置，`testTag("ai-stage-duration-$index")`），外加轻量删除按钮移除整张建议卡。
- **目标说明行（按需展开/轻输入）**：
  - 若 AI 返回了 `goal` 或用户点击「+ 目标说明」，展示单行轻输入框供微调或清空（`testTag("ai-stage-goal-$index")`）。
- **步骤清单区（支持逐条编辑、删减、补充）**：
  - 每条步骤渲染为轻量行：状态圆点 + 行内文本编辑框（`testTag("ai-stage-$stageIdx-step-$stepIdx")`）+ 右侧轻量 `×` 删除按钮（`testTag("ai-stage-$stageIdx-step-remove-$stepIdx")`）；
  - 步骤列表底部提供轻量 `+ 添加步骤` 按钮（`testTag("ai-stage-$stageIdx-step-add")`），点击后追加一条空白 `AiStepDraft` 并自动聚焦（遵循之前确定的「不常驻底部输入框，按需添加」原则）。
- **视觉降噪**：未勾选的阶段卡片整体透明度降至 `0.55f` 并收起步骤编辑区，减少长列表视觉干扰。

#### B. 单阶段细化态（`stage != null`）

- 与整任务拆解态保持一致：每条建议步骤由纯文本升级为「左侧勾选圆点 + 行内文本编辑框 + 右侧删除按钮」，底部提供 `+ 添加步骤` 按钮；
- 采纳时自动过滤空白步骤并保留已勾选的非空步骤追加到目标 `stage.steps`。

#### C. 「追加 / 替换现有未开始阶段」选择器

- **显示条件**：仅当 `stage == null` 且 `task.stages.any { it.status == TaskStatus.TODO }` 时，在底部操作栏上方展示轻量分段开关（`RecordOptionChipRow` 风格，避免悬停闪烁）：
  - `追加到现有阶段`（默认选中，`testTag("ai-apply-mode-append")`）
  - `替换未开始阶段（N 个）`（`testTag("ai-apply-mode-replace-todo")`）
- **影响面风险提示（关键易用性细节）**：
  - 在 [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt) 调用 `AiBreakdownDialog` 时，透传 `linkedSessionCountByStageId: Map<String, Int>`（可由当前已有的 `sessions` 直接聚合计算，无需新增查询）；
  - 当用户切至 `REPLACE_TODO` 时，展示一行暖色/中性提示文案：
    - 若保留了进行中/已完成阶段：`将保留 X 个进行中/已完成阶段，替换 Y 个未开始阶段。`
    - 若被替换的未开始阶段中有已关联的工作时段：`其中 Z 个未开始阶段已关联计划时段，替换后将自动解除这些时段的阶段关联。`
- **提交校验规则**：
  - 所有已勾选阶段的阶段名 `trim()` 后不可为空（为空时高亮提示并禁用采纳按钮）；
  - 已勾选阶段内的步骤在提交时自动丢弃纯空白项（或提示修改），单阶段步骤数 `≤ 100`；
  - 最终阶段总数校验：`val keptCount = if (mode == REPLACE_TODO) task.stages.count { it.status != TaskStatus.TODO } else task.stages.size`，要求 `keptCount + chosenStages.size <= 100`；
  - `REPLACE_TODO` 模式下若勾选 0 个阶段，禁止提交（防止误清空全部阶段）。

### 1.4 功能 A 涉及文件

| 文件 | 变更摘要 |
| --- | --- |
| [BreakdownPanel.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/BreakdownPanel.kt) | 新增 `AiStageDraft`/`AiStepDraft`/`AiStageApplyMode`/`mergeAiSuggestedStages`；重构预览区为行内可编辑卡片与采纳模式选择器 |
| [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt) | 向 `AiBreakdownDialog` 传入 `linkedSessionCountByStageId` |
| [BreakdownTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/BreakdownTest.kt) | 补充 `mergeAiSuggestedStages` 纯函数单测（追加、替换未开始、保留进行中/已完成、清理悬空 `dependsOn`、超 100 限额） |
| [RecordCardDetailTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/RecordCardDetailTest.kt) | 补充 UI 交互测试：预览态改阶段名/估时/删改步骤、切换「替换未开始阶段」并验证关联时段提示与最终落库结果 |

---

## 2. 功能 B：跨设备同步（`work_session.stage_ids`）与 Android 端只读透出

本功能打通 **后端持久化 → 增量/快照同步协议 → 共享同步引擎与冲突合并 → Android 端双通道只读展示** 全链路。

### 2.1 服务端改造（`Project/services/api`）

#### B1.1 数据库迁移与 ORM 模型

1. **新增 Alembic 迁移** `Project/services/api/alembic/versions/0020_work_session_stage_ids.py`（紧接 `0019_source_canvas_url.py`）：
   - 为 `work_session` 表新增列 `stage_ids`：PostgreSQL 使用 `JSONB`，SQLite/通用方言使用 `JSON`（沿用 `task.stages` 同款 `JSON().with_variant(JSONB, "postgresql")` 写法）；
   - `nullable=False`，`server_default=sa.text("'[]'")`（PostgreSQL 为 `'[]'::jsonb`），旧数据自动零停机回填为空数组 `[]`。
   - `downgrade()` 删除 `stage_ids` 列。
2. **ORM 模型** [models.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/models.py)：
   - `WorkSession` 增加：
     ```python
     stage_ids: Mapped[list[str]] = mapped_column(
         JSON().with_variant(JSONB, "postgresql"),
         nullable=False,
         default=list,
         server_default="[]",
     )
     ```

#### B1.2 Schema 契约（REST & Sync 共用）

修改 [schemas.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/schemas.py)：

- `WorkSessionCreateFields`（`extra="forbid"`）：
  - 新增 `stage_ids: list[UUID] = Field(default_factory=list, alias="stageIds", max_length=100)`；
  - 增加 `field_validator("stage_ids")`：按出现顺序去重，拒绝超限。
- `WorkSessionPatchFields`（`extra="forbid"`）：
  - 新增 `stage_ids: list[UUID] | None = Field(default=None, alias="stageIds", max_length=100)`；
  - 区分「未传该字段（保持原值）」与「显式传 `[]`（清空所有关联阶段）」，沿用 `model_fields_set` 判定；若显式传入 `null` 则校验失败（400）。
  - 更新 `check_non_empty` 校验：仅修改 `stageIds` 也视为合法更新。
- `WorkSessionResponse`：
  - 新增 `stage_ids: list[UUID] = Field(default_factory=list, alias="stageIds")`；
  - `from_model(row)` 将 `row.stage_ids or []` 转为 `list[UUID]` 输出。
- 由此自动覆盖 `/work-sessions` REST 返回值以及 `/sync/pull?scopeKey=me` 中的 `WorkSessionSnapshotItem`。

#### B1.3 业务校验、脱链与草稿排期

1. [service.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/service.py)（`SchedulingService`）：
   - 提取校验 helper `_validate_stage_ids(task: Task, stage_ids: list[UUID]) -> list[str]`：
     - 从 `task.stages or []` 收集有效阶段 ID 集合 `valid_ids`；
     - 若存在任一 `str(sid) not in valid_ids`，抛出 `400 VALIDATION_FAILED`（字段名 `stageIds`）。
   - `create_session(...)`：校验 `fields.stage_ids` 并持久化 `stage_ids=[str(sid) for sid in fields.stage_ids]`。
   - `patch_session(...)`：仅当 `"stage_ids" in fields.model_fields_set` 时校验当前 `task.stages` 并覆写 `session.stage_ids`；若只改时间/备注/锁定态，**不重复校验**旧 `stage_ids`，避免共享项目他人删阶段后阻塞本人改期。
   - `detach_task_sessions(...)`（任务删除/撤权导致时段脱链）：同时重置 `session.stage_ids = []`，确保脱链历史记录不挂悬空阶段引用。
   - 范围推进维持不变：所有 `WorkSession` 写操作只调用 `self._scopes.bump(ME_SCOPE, user_id=user_id)`。
2. [drafts.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/drafts.py)（`accept_draft`）：
   - `DraftSessionItem` 复用了 `WorkSessionCreateFields` / `create_session`，因此采纳排期草稿创建的新时段可原生携带并校验 `stageIds`；
   - `DraftChangeItem` 若后续需要支持在周规划里为已有时段追加阶段，可同步把 `"stage_ids"` 加入 `Draft.check_ids` 允许字段（可选，默认先保证新建时段透传即可）。
3. **共享任务阶段被他人删除时的跨隐私处理**：
   - `TaskService.delete_stage` / `TaskService.update` **绝不** 跨用户去修改或 bump 其他成员的 `work_session` 和 `me` scope（严格守住隐私边界）；
   - 当其他成员客户端拉取到最新 `task.stages` 后，由客户端 `SyncStore` 在本地自动清理已消失阶段的里程碑行并在下一次编辑时段时以有效阶段集合提交。

#### B1.4 同步幂等哈希兼容（关键防坑点）

修改 [commands.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/sync/commands.py) 的 `normalize_payload_model(...)`（约第 236–240 行）：

```python
if op_type == "WORK_SESSION_CREATE":
    if data.get("isLocked") is False:
        data.pop("isLocked")
    if not data.get("stageIds"):
        data.pop("stageIds", None)
```

> **原因**：历史客户端发出的 `WORK_SESSION_CREATE` 不含 `stageIds` 键。若不弹出空数组，升级服务端后重放旧 `operationId` 时 Pydantic 填充默认 `stageIds: []` 会导致重新计算的 SHA-256 `payload_hash` 与库里已存回执不一致，触发误报 `IDEMPOTENCY_CONFLICT`。弹出空 `stageIds` 后，新旧客户端空绑定命令的哈希完全一致。

---

### 2.2 客户端共享同步层与桌面端冲突合并（`shared` + `desktopApp`）

> **零本地数据库迁移成本**：Room v17 已经包含 `work_session_milestones` 表与 `WorkSessionMilestoneDao`（见 [Migration16To17Spec.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/database/migrations/Migration16To17Spec.kt)），本功能无需升级 Room 数据库版本号。

#### B2.1 本地写入与 Outbox 载荷（`AccountRecords.kt`）

修改 [AccountRecords.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountRecords.kt) 中的 `AccountSessions`：

1. 提取工具方法：
   ```kotlin
   private fun WorkSession.syncedStageIds(): List<String> =
       milestones
           .asSequence()
           .filter { it.targetType == WorkSessionMilestoneTargetType.STAGE }
           .map { it.targetId }
           .distinct()
           .toList()
   ```
2. **`createWorkSession` / `save`**：
   - `WORK_SESSION_CREATE` 载荷：当 `stageIds.isNotEmpty()` 时写入 `"stageIds": JsonArray(...)`（为空时不写，与服务端归一化规则对齐）。
3. **`updateWorkSession`**：
   - 修正变更判定条件 `changed`：将 `value.syncedStageIds() != old.syncedStageIds()` 纳入判断！这样在桌面端弹窗勾选/取消关联阶段（经由 `UpdateSessionMilestonesUseCase -> replaceSession -> AccountSessions.updateWorkSession`）时，即使起止时间与备注未动，也会自动生成 `WORK_SESSION_UPDATE` 命令入队；
   - `WORK_SESSION_UPDATE` 载荷：仅当 `value.syncedStageIds() != old.syncedStageIds()` 时写入 `"stageIds": JsonArray(...)`（清空全部绑定时显式写入空数组 `[]`）。
4. **本地 rebase 清理**：在 `AccountWrites.kt` / `SyncStore.kt` 的 `rebaseChanges` 中，若队列中的 `WORK_SESSION_CREATE` / `WORK_SESSION_UPDATE` 携带 `stageIds`，且对应 `task.stages` 在拉取后已删除其中某些阶段 ID，自动剔除失效 ID 后再重试，避免因共享项目并发删阶段陷入死冲突。

#### B2.2 快照解析与合并（`SyncProtocol.kt`、`SyncStore.kt`、`AccountSessionSync.kt`）

1. **[SyncProtocol.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/SyncProtocol.kt)**：
   - 新增投影结构：
     ```kotlin
     internal data class SessionProjection(
         val row: WorkSessionEntity,
         val stageIds: List<String>?, // null 表示旧服务端未返回该字段；非 null（含空列表）表示权威值
     )
     ```
   - 解析 `WORK_SESSION` 快照记录时：
     - 若 JSON 对象包含 `"stageIds"` 键，校验每个元素为合法 UUID 字符串并去重保序，填入 `stageIds`；
     - 若不包含 `"stageIds"` 键（兼容未升级旧服务端），`stageIds = null`；
   - 将 `Snapshot.sessions` 类型从 `List<WorkSessionEntity>` 升级为 `List<SessionProjection>`。
2. **[AccountSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountSessionSync.kt)** & **[SyncStore.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/SyncStore.kt)**：
   - 更新 `mergeSession(db, projection, old, accepting)`：
     - 当 `!keepTargets`（脱链、已删或换任务）时：保持原逻辑删除该时段全部 `work_session_milestones`；
     - 当 `keepTargets` 且 `projection.stageIds != null` 时：
       - 若 `projection.row.serverVersion!! > (old?.serverVersion ?: 0)` 或 `accepting == true` 或 `old == null`：
         - 用 `projection.stageIds`（并过滤当前 `task.stages` 中已不存在的孤儿 ID）生成 `STAGE` 类型的 `WorkSessionMilestoneEntity`（`sortOrder = index`），调用 `db.workSessionMilestoneDao().replaceForSession(row.id, entities)`；
         - 同步更新 `WorkSessionEntity.stageId = validStageIds.singleOrNull()`（保持单阶段兼容字段一致）；
       - 若 `projection.stageIds == null`（老服务端）：沿用 `old` 的既有里程碑，不做清空破坏。
   - **孤儿里程碑清理**：在 `SyncStore.merge` 完成所有 `snapshot.tasks` 更新后，若某任务的 `stagesJson` 发生缩减，对指向该任务的已同步时段清理已失效的 `STAGE` 里程碑行（与 `DefaultTaskRepository.pruneMissingTargets` 行为一致）。

#### B2.3 冲突对比与桌面端合并 UI（`WorkSessionSync.kt`、`SessionConflictDialog.kt`）

1. **[WorkSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/repository/WorkSessionSync.kt)**：
   - `enum class SessionField { TIME, NOTE, LOCK, STAGES }`；
   - `SessionVersion.differences(local)`：比较 `local.syncedStageIds()` 与 `session.syncedStageIds()`（作为集合或保序列表对比），不等则加入 `SessionField.STAGES`；
   - `SessionVersion.combine(local, fromLocal)`：若 `SessionField.STAGES in fromLocal` 保留 `local.milestones` 与 `local.stageId`，否则采用 `session.milestones` 与 `session.stageId`。
2. **[AccountSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountSessionSync.kt)**：
   - `conflicts` 缓存类型由 `Map<String, WorkSessionEntity>` 改为 `Map<String, SessionProjection>`；
   - `SessionProjection.version()` 将 `stageIds` 组装进 `SessionVersion.session.milestones`，让冲突弹窗能直接看到远端版本关联的阶段列表。
3. **[SessionConflictDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionConflictDialog.kt)**：
   - 透传当前任务的 `stages: List<TaskStage>`（用于把 `stageId` 映射为人类可读的阶段名，若远端阶段已删除则兜底显示「已移除阶段」）；
   - 当 `SessionField.STAGES in fields` 时，在 `SessionChoices` 中增设与 `NOTE` 风格一致的双选项行：展示「本机关联阶段」与「账号关联阶段」（如 `阶段：方案设计、接口联调` / `未关联阶段`），支持用户单选保留哪一端，并在二次确认预览中同步展示合并结果。

---

### 2.3 Android 端只读透出（`Project/apps/client/androidApp` + `shared/androidMain`）

核查代码后发现 Android 端存在 **两条并行数据通道**，需要分别覆盖才能保证用户无论在「今日日程」「任务」还是「在线工作区 / 专注」页都能看到一致的阶段与步骤信息：

```mermaid
flowchart LR
    API["FastAPI 服务端"] -->|"/sync/pull (me + workspace)"| Room["Android 本地 Room (AppGraph)"]
    API -->|"/workspaces & /tasks REST"| Rest["WorkspaceReads (在线直读)"]
    Room --> Day["ScheduleDayRoute.kt<br/>日程卡片 + 时段详情弹窗"]
    Room --> TaskLocal["TaskSummary.kt<br/>任务详情阶段 & 关联时段"]
    Rest --> OnlineTask["WorkspaceScreen.kt<br/>在线任务详情只读阶段"]
    Room -.->|"按 taskId/sessionId 补充只读阶段"| FocusUI["OnlineControls.kt<br/>FocusControls 专注条"]
    Rest -.->|"ReadTask.stages"| FocusUI
```

#### B3.1 通道一：本地同步库视图（日程页 + 任务页）

1. **今日日程时间轴与时段详情** — [ScheduleDayRoute.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/scheduling/ScheduleDayRoute.kt)
   - **时间轴卡片标记（`sliceMarkers`，约第 539 行）**：
     - 共享层的 `QueryCalendarWindowUseCase` 已经把关联阶段汇总到了 `slice.block.milestoneSummary`（见 [WorkSessionMilestone.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/model/scheduling/WorkSessionMilestone.kt)）；
     - 将 `slice.block.milestoneSummary` 作为柔和标签加入 `sliceMarkers(slice)`（例如显示 `阶段 · 实验验证` 或 `阶段 · 方案设计 等 2 项`），用户扫一眼日程列表即可知道每个时段要推进哪个阶段。
   - **时段详情弹窗（`SliceDetail`，约第 456 行）**：
     - 当 `block.kind == CalendarBlockKind.WORK_SESSION` 时，通过 `LaunchedEffect(block.recordId)` 调用 `graph.workSessionUseCases.getDetail(block.recordId)` 加载 `WorkSessionDetail`（包含已解析的 `resolvedMilestones` 与完整 `task.stages`）；
     - 新增只读组件 `ReadOnlySessionStagesSection`：
       - 若存在关联阶段，按 Porcelain 子卡片风格（`AndroidSubSurface`）逐个展示关联阶段：
         - 阶段标题 + 状态胶囊（待办 / 进行中 / 已完成）+ 估时 + 步骤完成度（如 `2 / 4`）；
         - 阶段目标（如有）；
         - 阶段下的步骤只读清单：已完成显示打勾图标与弱化文字，未完成显示空心圆点（明确标识为只读，不提供误触编辑控件）；
       - 若时段未关联任何阶段，不显示多余空卡片（保持界面简洁）。

2. **任务详情页** — [TaskSummary.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/tasks/TaskSummary.kt)
   - **增强阶段与步骤展示**：
     - 当前 `TaskSummary` 仅列出阶段名和步骤文本；升级为清晰的只读阶段卡片，补充显示：阶段序号圆标、状态胶囊、目标描述、估时胶囊、以及步骤进度计数（`x / y`）；
   - **工作时段列表透出关联阶段**：
     - 当前 `detail.workSessions` 仅渲染时间与备注；为每个时段展示其关联阶段摘要（通过 `workSession.resolveMilestones(detail.task).summary()` 复用共享域逻辑，零重复代码），让用户在 Android 任务页也能直接看清「哪个阶段安排在了哪个时段」。

#### B3.2 通道二：在线工作区与专注视图

1. **在线 REST 模型补齐 `stages`** — [WorkspaceReads.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/androidMain/kotlin/com/kaixu/data/datasource/remote/WorkspaceReads.kt)
   - `JsonObject.taskProjection(account)` 本身已经完整解析并校验了服务端返回的 `stages` 到 `TaskEntity.stagesJson`；
   - 给 `ReadTask` 新增 `val stages: List<TaskStage> = emptyList()` 字段，在 `readTask()` 中直接通过 `row.toDomain().stages` 填充（零额外网络请求、零新解析器）。
2. **在线任务详情只读透出** — [WorkspaceScreen.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/workspaces/WorkspaceScreen.kt)
   - 在 `Content.Task` 页面中，当 `task.stages.isNotEmpty()` 时，复用 Android 公共只读组件渲染「阶段拆解（只读）」区（展示阶段名称、状态、目标、估时与步骤清单及完成度）。
3. **专注条只读上下文** — [OnlineControls.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/workspaces/OnlineControls.kt) & [WorkspaceScreen.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/workspaces/WorkspaceScreen.kt)
   - 当 `FocusControls` 处于 `ACTIVE` / `PAUSED` 时：
     - 根据 `focus.workSessionId`（若非空）或 `focus.taskId` 从已挂载的 `AccountData.Ready` 本地同步库只读查询对应工作时段的关联阶段与步骤（若未绑定具体时段则回退显示当前任务的进行中/首个待办阶段）；
     - 在 `FocusControls` 卡片下半区提供可折叠的「当前推进阶段与步骤」只读小清单，方便用户在手机专注计时期间随时核对本段要完成哪些步骤。

---

## 3. 完整涉及文件清单

### 服务端（`Project/services/api`）
- **新增** `alembic/versions/0020_work_session_stage_ids.py` — `work_session.stage_ids` 迁移
- [models.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/models.py) — `WorkSession.stage_ids` 字段
- [schemas.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/schemas.py) — `WorkSessionCreateFields` / `WorkSessionPatchFields` / `WorkSessionResponse`
- [service.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/service.py) — 阶段归属校验、脱链清空 `stage_ids`
- [drafts.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/scheduling/drafts.py) — 草稿采纳透传 `stageIds`
- [commands.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/sync/commands.py) — `normalize_payload_model` 弹出空 `stageIds` 保持幂等哈希兼容
- `tests/` — 新增服务端迁移、校验、幂等兼容、隐私隔离与多端同步测试

### 共享层（`Project/apps/client/shared`）
- [WorkSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/repository/WorkSessionSync.kt) — `SessionField.STAGES` 及 `differences`/`combine`
- [AccountRecords.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountRecords.kt) — `AccountSessions` 输出 `stageIds` 与变更检测
- [SyncProtocol.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/SyncProtocol.kt) — `SessionProjection(row, stageIds)` 解析
- [AccountSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountSessionSync.kt) — `mergeSession` 同步写入 `work_session_milestones` 与冲突基线
- [SyncStore.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/SyncStore.kt) — 调用新 `mergeSession` 并清理已删阶段的孤儿里程碑
- [AccountWrites.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountWrites.kt) — rebase 时自动剔除已被删除的 `stageIds`
- [WorkspaceReads.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/androidMain/kotlin/com/kaixu/data/datasource/remote/WorkspaceReads.kt) — `ReadTask.stages`
- `src/jvmTest/...` — 新增双客户端阶段绑定同步、旧服务端兼容与 `SessionField.STAGES` 冲突合并测试

### 桌面端（`Project/apps/client/desktopApp`）
- [BreakdownPanel.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/BreakdownPanel.kt) — AI 建议行内编辑 & 追加/替换未开始阶段
- [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt) — 传入各阶段关联时段计数给 `AiBreakdownDialog`
- [SessionConflictDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionConflictDialog.kt) — 阶段关联冲突项展示与选择
- [BreakdownTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/BreakdownTest.kt) & [RecordCardDetailTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/RecordCardDetailTest.kt) — 新增覆盖用例

### Android 端（`Project/apps/client/androidApp`）
- [ScheduleDayRoute.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/scheduling/ScheduleDayRoute.kt) — 时间轴阶段标记 + `SliceDetail` 只读阶段与步骤清单
- [TaskSummary.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/tasks/TaskSummary.kt) — 阶段卡片增强 + 时段关联阶段摘要
- [WorkspaceScreen.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/workspaces/WorkspaceScreen.kt) & [OnlineControls.kt](file:///d:/Code/SAD/Project/apps/client/androidApp/src/main/kotlin/com/kaixu/android/presentation/ui/workspaces/OnlineControls.kt) — 在线任务详情只读阶段 + 专注条只读推进清单

---

## 4. 建议分阶段实施节奏（可拆分为 2～3 个独立 PR）

| 阶段 | 范围 | 依赖 | 风险等级 |
| --- | --- | --- | --- |
| **Phase 1（PR #1）** | 功能 A：桌面端 AI 建议行内编辑 + 追加/替换未开始阶段 | 无（纯桌面端，可直接在 #159 合并后立即开发） | 低 |
| **Phase 2（PR #2）** | 功能 B1 + B2：服务端 `0020` 迁移与 `stageIds` 协议 + `shared` 同步层与桌面端冲突合并 | 需保证新旧客户端/服务端向前向后兼容 | 中 |
| **Phase 3（PR #3）** | 功能 B3：Android 端日程、任务、在线工作区与专注条只读透出 | 依赖 Phase 2 同步落库（在线 REST `ReadTask.stages` 可独立先验） | 低 |

---

## 5. 验证与验收计划

### 5.1 自动化测试清单

1. **后端 `pytest`（`Project/services/api`）**：
   - Alembic `upgrade head` / `downgrade -1` 迁移回归（验证旧行默认 `stage_ids == []`）；
   - 创建/更新 `WorkSession` 传入合法 `stageIds`（含去重）、非法/跨任务 `stageId` 返回 `400 VALIDATION_FAILED`；
   - `WORK_SESSION_UPDATE` 不传 `stageIds` 时保留原绑定（即使共享任务已删某阶段），显式传 `[]` 时清空绑定；
   - 幂等哈希回归测试：不含 `stageIds` 的历史 `WORK_SESSION_CREATE` 与含 `stageIds: []` 的新请求生成一致 `payload_hash`；
   - 隐私隔离测试：成员 B 在共享项目任务上绑定个人时段与 `stageIds` 后，成员 A 调用 `/tasks/{id}`、`/workspaces/{id}`、`/sync/pull?scopeKey=workspace:{id}` 均不得出现任何 `work_session` 或 `stageIds` 信息；
   - 多设备同步测试：设备 1 创建/修改时段 `stageIds` → `/sync/push` → 设备 2 `/sync/pull?scopeKey=me` 完整拿到 `stageIds`。
2. **共享层测试（`:shared:jvmTest`）**：
   - 仅修改阶段绑定（不改时间/备注）也能入队 `WORK_SESSION_UPDATE` 并推送 `stageIds`；
   - 双实例同步：实例 A 绑定阶段 → 同步 → 实例 B Room `work_session_milestones` 精确一致；
   - 双端并发改同一时段的不同字段（A 改时间、B 改阶段绑定）→ 触发 `SessionField.STAGES` 冲突并在 `resolve()` 合并后保留两边修改；
   - 兼容性测试：模拟旧服务端快照不含 `stageIds` 字段，验证不误清本机已有绑定；
   - 共享任务删阶段后，验证 `SyncStore.merge` 自动清理孤儿里程碑且 `rebaseChanges` 剔除失效 ID。
3. **桌面端测试（`:desktopApp:test`）**：
   - `BreakdownTest`：`mergeAiSuggestedStages` 的 `APPEND` / `REPLACE_TODO`、保留 `IN_PROGRESS`/`COMPLETED`、清理悬空 `dependsOn`、边界限额；
   - `RecordCardDetailTest`：AI 预览弹窗行内修改阶段名/估时/删改新增步骤、切换「替换未开始阶段」并确认关联时段提醒与保存结果；
   - `SessionConflictDialog` 阶段关联冲突选择 UI 测试。
4. **Android 端编译与单测**：
   - `:androidApp:compileDebugKotlin`；
   - `:androidApp:testDebugUnitTest`（校验 `WorkspaceReads` 解析 `ReadTask.stages`、以及 Android 日程/任务只读展示辅助函数）。

### 5.2 端到端联调验收场景

1. **桌面端 AI 拆解闭环**：新建带 1 个进行中阶段 + 2 个未开始阶段（其中 1 个已关联时段）的任务 → 打开 AI 建议 → 预览中修改阶段名、调整估时、删除 1 条步骤并新增 1 条步骤 → 切换「替换未开始阶段」确认提示准确 → 采纳后原进行中阶段完好保留、未开始阶段替换为编辑后的内容、旧关联自动清理。
2. **桌面端 → Android 端跨设备只读闭环**：桌面端登录账号，在任务下创建 2 个阶段与步骤并关联到今日工作时段 → 触发同步 → 在 Android 端刷新同步后：
   - 日程页时间轴卡片直接显示关联阶段摘要；
   - 点击该时段详情弹窗，只读展示关联阶段与步骤完成勾选状态；
   - 任务页展示增强后的阶段卡片以及各时段关联的阶段名；
   - 在线工作区任务详情页可见只读阶段与步骤；开启专注时专注条可展开核对当前推进阶段步骤。
