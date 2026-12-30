# KaiXu 任务拆解与个人时段里程碑联动修改计划

> **文档状态**：实施规划草案（对应客户端变更基线 V45 之后，预计落入 **V46+** 与 **Room v16 → v17**）  
> **核心定位**：保持「任务拆解（What）」与「个人时段（When）」**平行双轨、松耦合独立**，通过新增关联表建立可选、多对多的**里程碑目标锚定（Milestone Anchoring）**，并在此底座上依次补齐拆解体验、估时联动、排程建议、跨界面行动透出与时段结束顺延闭环。

---

## 一、 改造目标与核心设计原则

### 1.1 要解决的核心问题（基于当前代码诊断）

| 编号 | 当前痛点 | 代码现状 | 改造目标 |
| --- | --- | --- | --- |
| **G1** | 任务步骤与时段步骤双轨割裂 | `TaskStage.steps` 与 `WorkSession.localNotes.steps` 互不相通；`stageId` 仅静态展示一行灰字 | 以 `TaskStage`/`TaskStep` 为唯一进度源，通过独立关联表将步骤/阶段作为里程碑引用到时段，勾选实时回写任务本体 |
| **G2** | 拆解门槛高、缺少真正辅助能力 | `TaskRecordView.stageSuggestions` 仅为静态模板切行，未接入 `ChatCompletions`；加阶段强制进全量编辑态 | 提供原地轻量拆解、大纲速写、离线场景蓝图与真 AI 上下文拆解（含单阶段细化） |
| **G3** | 阶段语义与服务端未对齐 | 服务端 `stages.py` 已支持 `goal` 与 `dependsOn` DAG 校验，客户端 `TaskStage` 仅含 `name/minutes/status/steps` | 前后端协同补齐可选 `goal`（交付标准）与 `dependsOn`（前置依赖），保持 `TaskStageEdit` 契约兼容 |
| **G4** | 总估时、阶段估时、个人剩余估时三账脱节 | `SessionWorkload` 不感知阶段估时总和与阶段完成态 | 阶段估时汇总双向校准任务总估时与个人剩余估时 |
| **G5** | 单任务排期器对拆解失明，日程界面无行动语义 | `SessionPlanner.PlanPart` 无里程碑字段；首页 `AgendaCard` 与日历块仅显示父任务标题 | 排期器提供可选「自动建议里程碑锚点」；首页、日历与工作区七日轴透出本段目标里程碑 |
| **G6** | 时段结束缺少验收与动态重排闭环 | 专注结束仅收一句纯文本反馈；未完步骤无法顺延到下一时段 | 时段结束/完成时弹出「里程碑结算卡」，支持一键达成、顺延到下一时段或就地补排空档 |

### 1.2 核心架构约束与底线

1. **平行双轨、绝不强制捆绑**：
   - 一个任务下可以有 0..N 个阶段/步骤、0..N 个个人时段，两者默认独立，可完全不关联；
   - 关联是**可选的、多对多的里程碑锚定**（表达「期望在该时段结束前推进/完成这些步骤或阶段」）：允许 1 个时段锚定多个步骤，也允许 1 个大步骤跨多个时段推进或顺延改绑；
   - 删除/取消时段绝不删除任务步骤；增删任务步骤绝不破坏已排时段。
2. **公私边界严格隔离**：
   - `Task.stages`（共享项目下）仍属任务本体，由项目权限控制写操作；
   - `work_session_milestones`（我计划在哪个时段完成哪几步）与 `WorkSession` 一样属于**仅本人可见的私有执行计划**；若当前用户对共享任务只读，时段内仅展示里程碑进度而不越权改写任务，临时便签仍归 `localNotes`。
3. **本地优先与无损迁移**：
   - 遵循 Room 向前迁移规范（v16 → v17），保留既有 `work_sessions.stage_id` 与 `work_sessions.local_notes`，自动将旧 `stage_id` 回填到新关联表；
   - 利用 `SyncDao` 既有 `@Upsert` 语义，保证服务端同步拉取改期时**不触发 `ON DELETE CASCADE` 误删本机里程碑关联**。

---

## 二、 分阶段详细修改计划

```mermaid
flowchart TD
    P1["Phase 1: 数据层打通 (Room v16->v17 关联表 + 领域模型 + 跨表用例)"]
    P2["Phase 2: 拆解能力与估时联动 (原地拆解 + 大纲/模板/真AI + 估时校准)"]
    P3["Phase 3: 日程与执行双轨融合 (任务左右栏联动 + 时段工作台 + 排程器 + 首页/日历透出)"]
    P4["Phase 4: 动态重规划闭环 (专注/时段结束里程碑结算 + 一键顺延与补排)"]

    P1 --> P2
    P1 --> P3
    P2 --> P3
    P3 --> P4
```

---

### Phase 1：打通 `tasks` 与 `work_sessions` 数据关联（核心底座）

#### 1.1 数据库设计：新增关联表 `work_session_milestones`（Room v16 → v17）

参照项目已有 `resource_task_link`（[ResourceTaskLink.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/entity/ResourceTaskLink.kt)）的设计范式，新增独立关联表，避免把结构化多对多引用塞进无索引的 `local_notes` JSON。

- **新增实体**：`apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/entity/WorkSessionMilestoneEntity.kt`
  - 表名：`work_session_milestones`
  - 列定义：
    | 列名 | 类型 | 约束 | 说明 |
    | --- | --- | --- | --- |
    | `session_id` | `TEXT` | PK, FK → `work_sessions(id)` `ON DELETE CASCADE` | 关联个人工作时段 |
    | `task_id` | `TEXT` | NOT NULL, FK → `tasks(id)` `ON DELETE CASCADE` | 冗余任务 ID，保证同任务作用域与按任务高速反查 |
    | `target_kind` | `TEXT` | PK (`'STAGE'` \| `'STEP'`) | 锚定粒度：整个阶段或具体细分步骤 |
    | `target_id` | `TEXT` | PK | 对应 `TaskStage.id` 或 `TaskStep.id` |
    | `sort_order` | `INTEGER` | NOT NULL DEFAULT 0 | 时段内展示顺序 |
    | `created_at` | `INTEGER` | NOT NULL | 锚定时间戳（UTC 毫秒） |
  - 索引：
    - `Index(value = ["session_id", "sort_order"])`（时段侧正查、首页/日历批量拉取）
    - `Index(value = ["task_id", "target_kind", "target_id"])`（任务侧反查某步骤锚定到了哪几个时段）
- **数据库版本升级**：[KaiXuDatabase.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/database/KaiXuDatabase.kt)
  - `entities` 注册 `WorkSessionMilestoneEntity::class`；
  - `version` 从 `16` 升至 `17`；
  - 新增 `AutoMigration(from = 16, to = 17, spec = Migration16To17Spec::class)`；
  - 新增 `Migration16To17Spec.kt`：在 `onPostMigrate(connection)` 中执行一次性无损回填：
    ```sql
    INSERT OR IGNORE INTO work_session_milestones (session_id, task_id, target_kind, target_id, sort_order, created_at)
    SELECT id, task_id, 'STAGE', stage_id, 0, updated_at
    FROM work_sessions
    WHERE task_id IS NOT NULL AND stage_id IS NOT NULL AND deleted_at IS NULL
    ```
  - 编译并提交新结构快照 `apps/client/shared/schemas/com.kaixu.data.datasource.local.database.KaiXuDatabase/17.json`。

#### 1.2 DAO 与数据一致性清理（杜绝悬空引用）

- **新增 DAO**：`WorkSessionMilestoneDao.kt`（注册至 `KaiXuDatabase`）
  - `listBySession(sessionId: String): List<WorkSessionMilestoneEntity>`
  - `listBySessions(sessionIds: List<String>): List<WorkSessionMilestoneEntity>`（用于首页瀑布流与周视图批量聚合，避免 N+1）
  - `listByTask(taskId: String): List<WorkSessionMilestoneEntity>`
  - `replaceForSession(sessionId: String, taskId: String, items: List<WorkSessionMilestoneEntity>)`（`@Transaction` 先删后插）
  - `deleteBySession(sessionId: String)` / `deleteByTask(taskId: String)`
  - `deleteMissingTargets(taskId: String, validStageIds: Set<String>, validStepIds: Set<String>)`（步骤/阶段被编辑删除时精准清理悬空引用）
  - `rebindTargets(fromSessionId: String, toSessionId: String, taskId: String, targetKeys: List<...>)`（时段结束一键顺延未完里程碑至下一时段）
- **关键生命周期钩子修改**：
  1. [TaskDao.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/dao/TaskDao.kt#L58-L67)：`deleteById`（软删除任务）在 `detachSessions` 同事务内调用 `deleteMilestonesByTask(id)`。
  2. [WorkSessionDao.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/dao/WorkSessionDao.kt#L78-L84)：`deleteById`（软删除时段）同事务内调用 `deleteMilestonesBySession(id)`。
  3. [AccountSessionSync.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountSessionSync.kt#L126-L147)：`mergeSession` 中，因 `SyncDao.merge` 使用 `@Upsert`，正常改期自动保留本机里程碑；仅当 `detached.taskId == null || row.deletedAt != null` 时显式清理该 `session_id` 的里程碑记录。
  4. [DefaultTaskRepository.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/repository/DefaultTaskRepository.kt)：任务更新 `stages` 时，在同事务内校验并清理已不存在的 `stage_id` / `step_id` 里程碑引用，同时同步刷新共享 `localRevision`。

#### 1.3 领域模型与用例层改造

- **新增领域模型**（`shared/.../domain/model/scheduling/WorkSessionMilestone.kt`）：
  ```kotlin
  enum class MilestoneTargetKind { STAGE, STEP }

  data class MilestoneRef(
      val kind: MilestoneTargetKind,
      val targetId: String,
  )

  data class ResolvedMilestone(
      val ref: MilestoneRef,
      val title: String,
      val stageId: String,
      val stageName: String,
      val done: Boolean,
      val estimatedMinutes: Int? = null,
      val completedSteps: Int = 0,
      val totalSteps: Int = 0,
  )
  ```
- **扩展既有模型**：
  - [WorkSession.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/model/scheduling/WorkSession.kt)：新增 `val milestones: List<MilestoneRef> = emptyList()`（与历史 `stageId` 互为兼容投影：若里程碑中包含唯一阶段引用可镜像写入 `stageId`，避免旧测试回归）。
  - [WorkSessionModels.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/model/scheduling/WorkSessionModels.kt)：
    - `WorkSessionDraft`、`WorkSessionEditDraft` 增加 `milestones: List<MilestoneRef>? = null`；
    - `WorkSessionDetail` 与 `TaskWorkSessionItem` 增加 `resolvedMilestones: List<ResolvedMilestone> = emptyList()`；
    - `TaskWorkSessionsSnapshot` 增加 `milestoneAnchors: Map<MilestoneRef, List<WorkSession>>`（供任务详情左栏 O(1) 显示每个步骤/阶段锚定到了哪些时段）。
- **新增 / 增强核心业务用例**：
  1. `UpdateSessionMilestonesUseCase`：仅更新某时段的里程碑锚定集合（轻量写操作，不触发日程时间冲突复核，直接校验 `targetId` 均属于该时段的 `taskId`）。
  2. `ToggleMilestoneStepFromSessionUseCase`：在工作时段内勾选/取消勾选某个关联的 `TaskStep`——在同一本地事务中校验任务可写权限、更新父任务对应 `TaskStage.steps`，并返回 `StageCompletionSuggestion`（若该阶段所有步骤已全勾选且阶段尚未 `COMPLETED`，提示 UI 询问用户是否将阶段标为完成）。
  3. `RolloverSessionMilestonesUseCase`：时段结束时，将本时段尚未完成的里程碑锚点原子迁移至指定目标时段（或随新建补排时段一同绑定）。

---

### Phase 2：任务拆解体验升级与估时三账联动

#### 2.1 阶段模型语义补齐与后端契约兼容

> [!WARNING]
> **同步契约防踩坑点**：检查发现 [AccountWrites.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/sync/AccountWrites.kt#L241) 直接把 `TaskEntity.stagesJson` 放入 `TASK_CREATE` / `TASK_UPDATE` 的 `stages` 字段，而服务端 [schemas.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/tasks/schemas.py#L108-L115) 中的 `TaskStageEdit` 开启了 `extra="forbid"`，当前仅允许 `id / name / estimatedMinutes / status / steps`。

- **服务端小幅补齐**（[schemas.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/tasks/schemas.py#L108-L115) & `tasks/service.py`）：
  - 在 `TaskStageEdit` 中增加可选字段（带默认值，完全向后兼容旧客户端）：
    - `goal: str | None = Field(default=None, max_length=240)`（阶段交付标准）
    - `depends_on: list[UUID] = Field(default_factory=list, alias="dependsOn")`（前置阶段 ID，保存时复用已有 [stages.py](file:///d:/Code/SAD/Project/services/api/src/kaixu_api/modules/tasks/stages.py#L21-L107) 的 `validate_stages_dag` 校验无环）
  - `TaskResponse.from_model` 透出非空的 `goal` 与 `dependsOn`。
- **客户端领域与序列化补齐**（[Task.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/model/tasks/Task.kt#L28-L36)、[TaskStages.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/mapper/TaskStages.kt)）：
  - `TaskStage` 新增 `val goal: String? = null`、`val dependsOn: List<String> = emptyList()`；
  - `encodeTaskStages` 仅在 `goal != null` 或 `dependsOn.isNotEmpty()` 时写入对应 JSON 键，最大化保持与旧服务端/旧样本兼容；并在客户端 `TaskInput` 中补充与服务端一致的轻量环检测。

#### 2.2 任务详情页原地轻量拆解与三种低门槛拆解工具

改造 [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt#L838-L1025) 的 `TaskStagesDecompositionSection`，让拆解无需切入笨重的全量任务编辑表单：

1. **原地轻量操作**：
   - 在浏览态直接提供 `+ 添加阶段`、阶段行内展开编辑 `goal`/估时/前置依赖、`+ 添加步骤` 内联输入框（回车连续录多步）及上移/下移调整顺序，单次动作直接调用 `TaskUseCases.updateFromDraft` 落库。
2. **大纲速写模式（`OutlineBreakdownDialog`）**：
   - 顶格行解析为阶段（自动识别末尾 `30m` / `1.5h` 作为估时），缩进 2 空格或以 `- ` / `* ` 开头解析为该阶段下的微步骤；实时右侧预览结构树与总时长，点击「应用到任务」写入。
3. **离线场景拆解蓝图（`BreakdownTemplates.kt`）**：
   - 内置 4 套可编辑模板（*课程论文/报告*、*编程实验/开发*、*考试复习*、*小组汇报*），按任务现有预估总时长（若有）按比例预填各阶段建议分钟数，**完全不依赖 AI 也能快速起手**。
4. **真 AI 上下文拆解助手（替换 `stageSuggestions` 假逻辑）**：
   - 复用 [ChatExtraction.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/sync/ChatExtraction.kt#L90-L120) 的本地直连 OpenAI 兼容 HTTP 与 DPAPI 凭据配置，新建 `desktopApp/.../sync/TaskBreakdownAi.kt`；
   - 严格落实隐私前置确认：调用前在弹窗中展示将发送的内容（任务标题、说明、截止日期、用户显式勾选的关联资料摘要、以及单段偏好专注时长，**严禁包含任何私人时段与聊天记录**）；
   - 支持**整任务拆解**与**单阶段「细化步骤（卡壳再拆）」**；若未开启 AI 或请求超时/失败，平滑降级为离线蓝图或人工大纲，不阻塞流程。

#### 2.3 估时三账双向校准（消除「拆完还要重填预估」断层）

- 在 `TaskStagesDecompositionSection` 头部与 `TaskSessionsListPanel` 顶部增加实时汇总与偏差提示：
  - 计算 `stageTotalMinutes = stages.sumOf { it.estimatedMinutes ?: 0 }` 与 `remainingStageMinutes = stages.filter { it.status != COMPLETED }.sumOf { it.estimatedMinutes ?: 0 }`；
  - 当任务尚未设置 `estimatedMinutes`（但 `stageTotalMinutes > 0`），或两者不一致时，显示轻量提示胶囊：**`各阶段合计 X 分钟 · 同步为任务总预估`**（一键回写 `estimatedMinutes`）；
  - 当阶段被标为完成且用户曾设置过个人剩余估时时，弹出轻量提示条询问是否将 `PersonalEstimate` 同步扣减至 `remainingStageMinutes`。
- 在 [SessionWorkload.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/SessionWorkload.kt) 中保留显式优先规则（`personalMinutes > estimatedMinutes`），不隐式篡改用户手工填写的预估值，仅提供一键校准建议与空预估兜底提示。

---

### Phase 3：全客户端「平行双轨 + 里程碑锚定」深度融合

#### 3.1 任务详情页（[TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt)）左右双轨交互联动

- **左栏（拆解清单）**：
  - 每个阶段与微步骤右侧展示已锚定的时段胶囊（例如 `拟于 11/05 20:30`；若已过时但步骤未勾，以警示色标注 `原定 11/05 已过`）；
  - 鼠标悬停在某步骤的锚定胶囊上，**高亮右侧对应的 `TaskSessionRowCard`**（反之悬停右侧时段卡片，高亮左侧被它锚定的阶段/步骤）；
  - 每个阶段/步骤悬停露出快捷按钮 `锚定到时段`，点开轻量下拉菜单直接勾选该任务下现有的 1 个或多个 `PLANNED` 个人时段完成绑定/解绑。
- **右栏（个人时段列表）**：
  - `TaskSessionRowCard` 增加里程碑摘要行（如 `里程碑 1/3 · 完成数据库 DDL 等 3 步`）；
  - `TaskScheduleNewSessionPanel`（单段安排面板）将原单一 `RecordStageSelector` 升级为 `MilestonePickerSection`，支持多选锚定本时段目标阶段或具体步骤。

#### 3.2 工作时段专注工作台（[WorkSessionRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/WorkSessionRecordView.kt)）重构步骤区

- 厘清原有 `localNotes.steps` 与任务步骤的职责，左栏拆分为清晰的上下两块：
  1. **「本段里程碑目标」**（置顶，优先展示）：
     - 渲染 `detail.resolvedMilestones`，若锚定的是某 `STAGE`，默认可展开展示该阶段下的未完成 `TaskStep`；
     - 勾选任一步骤直接调用 `ToggleMilestoneStepFromSessionUseCase` **实时回写父任务进度**（仅读权限任务显示只读状态与提示）；
     - 区块右上角提供 `管理目标` 按钮，随时调整本时段锚定的任务步骤/阶段，无需退回任务页。
  2. **「本段临时清单」**（原 `localNotes.steps`，无内容时浏览态自动收起）：
     - 保留 V45 的本机持久化能力，专门服务于“临时加一条本段备忘”或“共享任务只读时的个人私密小步骤”。

#### 3.3 单任务排期与日历整周排程升级（可选里程碑建议）

- **单任务排期（[SessionPlanner.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionPlanner.kt) & [WorkSessionPlannerDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WorkSessionPlannerDialog.kt)）**：
  - `PlanPart` 新增 `val milestones: List<MilestoneRef> = emptyList()`，并在 `draft(taskId)` 透传至 `WorkSessionDraft`；
  - 保持现有的自由增删与均分拆分能力不受干扰；当任务存在未完成阶段/步骤时，在排期面板增加可选快捷动作**「按拆解自动分配里程碑」**：
    - 根据各分段时长与任务未完成阶段/步骤的顺序及估时占比，自动将阶段/步骤锚定到对应的分段上（例如第 1 段挂阶段 1，第 2–3 段末尾挂阶段 2 交付里程碑）；
    - 每张分段卡片下方显示所挂里程碑胶囊，支持点击快速增删/挪动锚点，确认保存时与 `work_sessions` 同事务写入 `work_session_milestones`。
- **日历整周排程（[WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt) & [CalendarWeeklyPlannerDrawer.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/CalendarWeeklyPlannerDrawer.kt)）**：
  - 升级 `WeeklyPlan.nextStage()`：当任务阶段配置了 `dependsOn` 时，按 DAG 拓扑前置约束计算最早可排窗口（所有前置阶段排满或完成后解锁，无依赖的并行阶段可灵活填空档）；
  - `WeeklyPlanning.apply` 落库新时段时，同步把排程分配的阶段引用写入 `work_session_milestones`；
  - `CalendarWeeklyPlannerDrawer` 待排任务行对「未估时」或「估时 ≥ 120 分钟但尚无阶段拆解」的任务显示轻量操作标签 `去拆解`，引导先细化再一键重算。

#### 3.4 首页、日历与工作区视图的「行动级透出」

- **首页三日毛玻璃瀑布流**（[QueryHomeAgendaUseCase.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/QueryHomeAgendaUseCase.kt) & [AgendaCard.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/home/AgendaCard.kt)）：
  - `AgendaEntry` 新增可选字段 `val milestoneSummary: String? = null`；
  - `QueryHomeAgendaUseCase.loadFeed` 对窗口内所有 `WORK_SESSION` 执行一次批量 `listBySessions` 查询，拼接首条未完成里程碑摘要（如 `目标：编写 schema.sql（1/3）`）；
  - `AgendaCard` 元信息行优雅展示该目标摘要，让用户打开首页就知道当下这 60 分钟从哪一步切入。
- **日历网格与工作区执行视图**：
  - [WeeklyGridBlock.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeeklyGridBlock.kt)、[WeekDiff.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeekDiff.kt) 与 [ExecutionDetails.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/workspaces/ExecutionDetails.kt) 在时间块/列表行副标题透出锚定的里程碑名称。

---

### Phase 4：时段结束「里程碑结算与平滑顺延」闭环

改造 [WorkSessionRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/WorkSessionRecordView.kt#L531-L554) 的 `SessionFinishFocusPanel` 与 [SessionManagementDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionManagementDialog.kt) 的 `COMPLETE` 确认面板：

1. **有里程碑时自动展示「目标核对区」**：
   - 列出本时段锚定的所有步骤/阶段及当前勾选状态，用户可当场补勾刚刚完成项（无需先关弹窗再去勾）。
2. **三种结构化收尾流向**：
   - **全部完成**：展示绿色达成提示；若关联阶段下所有步骤已完且阶段未标完成，提供一键勾选「同时将阶段『XXX』标为已完成」；若该阶段后续还关联了未来闲置时段，提示可保留或前往调整。
   - **仍有未完里程碑**：
     - 若该任务后续已有 `PLANNED` 个人时段：展示推荐按钮**「将未完 X 项顺延至下一时段（MM/dd HH:mm）」**（单事务调用 `RolloverSessionMilestonesUseCase` + 完成本时段）；
     - 若后续无已排时段：就地调用 `SuggestWorkSessionSlotsUseCase` 给出未来 7 天内最近 3 个无冲突空档胶囊（时长默认参考剩余步骤/阶段估时），用户点选一个空档即可**完成本时段 + 新建续做时段 + 自动接管未完里程碑**。
   - **遇到卡点**：提供折叠输入「记录阻塞原因」，一键写入 `Task.blockedNote`（`WeeklyPlan` 现有逻辑会自动暂停该任务后续盲目排期）。

---

## 三、 涉及文件改动总清单

| 层级 | 文件路径（相对 `Project/`） | 改动类型 | 改动摘要 |
| --- | --- | --- | --- |
| **Shared · DB** | `apps/client/shared/.../entity/WorkSessionMilestoneEntity.kt` | 新增 | `work_session_milestones` 关联表实体（复合主键、外键、双索引） |
| **Shared · DB** | `apps/client/shared/.../dao/WorkSessionMilestoneDao.kt` | 新增 | 正反查、批量查、替换、悬空清理、顺延重绑 |
| **Shared · DB** | `apps/client/shared/.../database/migrations/Migration16To17Spec.kt` | 新增 | Room v16→v17 `AutoMigrationSpec` 与旧 `stage_id` 无损回填 |
| **Shared · DB** | `apps/client/shared/.../database/KaiXuDatabase.kt` | 修改 | 升级 `version = 17`，注册 Entity、DAO 与 AutoMigration |
| **Shared · DB** | `apps/client/shared/schemas/.../17.json` | 新增 | KSP 导出的 Room v17 结构快照 |
| **Shared · DB/Sync** | `apps/client/shared/.../dao/TaskDao.kt`、`WorkSessionDao.kt`、`AccountSessionSync.kt` | 修改 | 软删任务/时段与同步脱链时的原子里程碑清理 |
| **Shared · Domain** | `apps/client/shared/.../domain/model/scheduling/WorkSessionMilestone.kt` | 新增 | `MilestoneTargetKind`、`MilestoneRef`、`ResolvedMilestone` |
| **Shared · Domain** | `apps/client/shared/.../domain/model/tasks/Task.kt`、`data/mapper/TaskStages.kt` | 修改 | `TaskStage` 补齐 `goal` 与 `dependsOn` |
| **Shared · Domain** | `apps/client/shared/.../domain/model/scheduling/WorkSession.kt`、`WorkSessionModels.kt` | 修改 | 透传 `milestones` 与 `resolvedMilestones` / `milestoneAnchors` |
| **Shared · UseCase** | `apps/client/shared/.../domain/usecase/scheduling/WorkSessionMilestoneUseCases.kt` | 新增 | `UpdateSessionMilestones`、`ToggleMilestoneStepFromSession`、`RolloverSessionMilestones` |
| **Shared · UseCase** | `apps/client/shared/.../domain/usecase/scheduling/WeeklyPlan.kt`、`QueryHomeAgendaUseCase.kt`、`WriteWorkSessionUseCases.kt`、`QueryWorkSessionUseCases.kt` | 修改 | DAG 依赖排程、批量加载里程碑摘要、读写事务整合里程碑 |
| **Desktop · AI/Templates** | `apps/client/desktopApp/.../sync/TaskBreakdownAi.kt`、`.../records/BreakdownTemplates.kt` | 新增 | 真 AI 上下文拆解客户端（复用 `ChatCompletions` 配置）与离线场景蓝图 |
| **Desktop · UI** | `apps/client/desktopApp/.../records/TaskRecordView.kt`、`RecordInlineFields.kt` | 修改 | 原地拆解、大纲速写、估时校准、左右栏里程碑双向锚定与悬停联动 |
| **Desktop · UI** | `apps/client/desktopApp/.../records/WorkSessionRecordView.kt`、`RecordDetailViewModel.kt` | 修改 | 时段「本段里程碑目标」同步勾选 + 专注结束里程碑结算与顺延 |
| **Desktop · UI** | `apps/client/desktopApp/.../scheduling/SessionPlanner.kt`、`WorkSessionPlannerDialog.kt`、`SessionManagementDialog.kt`、`CalendarWeeklyPlannerDrawer.kt`、`WeeklyGridBlock.kt`、`WeekDiff.kt` | 修改 | 可选按拆解分配里程碑、巨石任务拆解引导、时段完成结算卡与块级透出 |
| **Desktop · UI** | `apps/client/desktopApp/.../home/AgendaCard.kt`、`workspaces/ExecutionDetails.kt` | 修改 | 首页毛玻璃卡片与工作区七日轴展示本段里程碑摘要 |
| **Backend · API** | `services/api/src/kaixu_api/modules/tasks/schemas.py`、`service.py` | 修改 | `TaskStageEdit` 放开可选 `goal` / `dependsOn` 并接入 `validate_stages_dag` |
| **Docs** | `CHANGELOG.md` | 修改 | 交付 PR 时按规范追加 **V46** 变更与迁移记录 |

---

## 四、 验证与测试计划

### 4.1 共享层自动化测试（`:shared:jvmTest`）

1. **数据库升级与回填验证（`Migration16To17Test`）**：
   - 使用 `16.json` 构造含 `stage_id != null`、`stage_id == null` 与已软删时段的旧库，升级到 v17 后核验 `work_session_milestones` 精确回填活跃记录、原 `local_notes` 与 `focus_target_seconds` 零丢失。
2. **双表一致性与边界测试（`WorkSessionMilestoneDatabaseTest`）**：
   - 平行独立：任务无阶段可建时段，有步骤可不建时段；
   - 多对多：1 时段锚定 3 步、1 阶段被 2 个时段引用；
   - 级联与防悬空：软删任务清理关联且时段脱链；软删时段清理关联但步骤保留；编辑任务删步骤后自动清理悬空关联但时段保留；
   - 账号同步保活：`AccountSessionSync.mergeSession` 拉取远端改期（`@Upsert`）后，本机 `work_session_milestones` 完整保留；仅当任务在远端删除致脱链时自动清理。
3. **领域与排程测试（`WorkSessionMilestoneUseCaseTest` & `WeeklyPlanTest`）**：
   - 时段内勾选步骤原子更新任务 `TaskStage.steps` 并递增共享 `revision`；全部步骤完成后正确返回阶段完成建议；
   - 共享只读任务下拒绝从时段跨表修改任务步骤；
   - 顺延用例 `RolloverSessionMilestonesUseCase` 正确将未完步骤从已完成时段移交到下一 `PLANNED` 时段，保留已勾完步骤的历史锚定；
   - `WeeklyPlan` 阶段 DAG 依赖测试（串行阻塞、并行穿插、环依赖拒绝）。

### 4.2 桌面端与后端验证

- **桌面端 Compose UI 回归测试（`:desktopApp:test`）**：
  - 任务详情左右栏锚定创建/解除、原地拆解与大纲速写、估时汇总一键同步；
  - 时段详情页勾选里程碑步骤后返回任务详情核验进度一致；
  - 专注结束/时段完成弹窗的「顺延至下一时段」与「就地一键补排空档」全链路；
  - 首页瀑布流卡片展示里程碑摘要；
  - 未配置 AI / AI 超时降级到离线模板不阻塞。
- **后端回归（`pytest`）**：
  - `TaskStageEdit` 接受含/不含 `goal` 与 `dependsOn` 的新旧载荷，循环依赖返回 `400 VALIDATION_FAILED`。
- **端到端命令基线**：
  - 客户端：`gradlew.bat -PdesktopOnly=true :shared:jvmTest :desktopApp:test`
  - 服务端：`pytest`（`services/api`）

---

## 五、 推荐实施节奏（可按 PR 拆分交付）

| 批次 | 交付内容 | 独立验收标准 |
| --- | --- | --- |
| **PR 1（底座与关联）** | Phase 1 全量（Room v16→v17 + `WorkSessionMilestoneDao` + 领域模型与三项核心用例 + 迁移与一致性测试） | 两表关联完全打通，所有旧测试零回归，新迁移与同步保活测试全绿 |
| **PR 2（任务↔时段闭环）** | Phase 3.1 + 3.2 + 3.4 + Phase 4（任务左右栏锚定联动、时段内同步勾步骤、首页/日历透出、时段结束里程碑结算与顺延补排） | 用户已能完整体验「平行拆步 + 锚定到时段 + 专注时勾选回写 + 未完一键顺延」闭环 |
| **PR 3（拆解提效与排程升级）** | Phase 2 + Phase 3.3（`goal`/`dependsOn` 前后端补齐、原地拆解 + 大纲速写 + 离线模板 + 真 AI 拆解、估时校准、单任务/周排程可选里程碑建议） | 解决不会拆、不会估时、单任务排期无视拆解等全部体验缺口 |
