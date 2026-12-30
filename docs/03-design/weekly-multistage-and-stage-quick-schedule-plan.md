# 周排程多阶段感知修复 & 单阶段一键就地排期执行计划

> 关联基线：`feat/159-task-breakdown-milestones`（前序计划见 [task-breakdown-milestone-plan.md](file:///d:/Code/SAD/Project/docs/03-design/task-breakdown-milestone-plan.md) 与 [ai-preview-and-cross-device-stage-sync-plan.md](file:///d:/Code/SAD/Project/docs/03-design/ai-preview-and-cross-device-stage-sync-plan.md)）
> 目标：补齐任务拆解与日程排期联动中的两处核心缺口：
> 1. **周排程器全链路支持多阶段绑定时段**（修复工时统计盲区、DAG 依赖约束漏判、草案落库未写关联表与时间轴摘要缺漏）；
> 2. **任务详情单阶段卡片增加「排期」一键就地入口**（打开排期弹窗时自动预填该阶段剩余估时、预绑定目标阶段并支持拆分继承）。

---

## 一、 问题根因诊断（基于当前代码）

### 1.1 周排程器对多阶段绑定存在四处脱节

| 位置 | 当前实现 | 导致的实际缺陷 |
| --- | --- | --- |
| [WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt#L140-L175) `stageWindows()` | 仅用 `it.stageId == stage.id` 与 `it.stageId in prior` 计算阶段已排分钟数与前置/后续时间窗口 | 当某个工作时段绑定了 **≥ 2 个阶段**时，`stageId` 为 `null`，周排程把该时段视为「未占任何阶段工时」，导致重复排期且无视 `dependsOn` 前后约束 |
| [WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt#L252-L274) `problem()` | 仅校验 `slot.stageId` 是否已完成及是否违背前置/后续顺序 | 在整周排程预览中拖动或改期一个多阶段时段时，无法检测其关联阶段已完成或违背前置阶段顺序 |
| [WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt#L378) `allocate()` | 构造新草案时段只传 `stageId = stage?.id`，未填充 `milestones` | `WeeklyPlanning.apply` 调 [RoomWorkSessionDataSource.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/data/datasource/local/RoomWorkSessionDataSource.kt#L51-L54) 的 `createWorkSessions` 时只写 `value.targets()`（源自 `milestones`），导致 **整周排程生成的新时段既没有写入 `work_session_milestones`，也没有通过 `AccountSessions` 同步 `stageIds` 到云端** |
| [WeekTimeline.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeekTimeline.kt#L43) `WeekInspector` | 仍用 `task?.stages?.find { it.id == slot.stageId }` 渲染阶段名 | 选中多阶段绑定时段时，检查器顶部丢弃阶段名称显示 |

### 1.2 单阶段排期操作路径过长

- 在 [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt#L1224-L1231) 的 `StageDecompositionCard` 中，只有当任务下已有 `planned` 时段时才显示 `关联时段` / `调整时段`；
- 当用户刚拆完阶段、任务尚未安排任何时段（或某阶段尚未排满）时，阶段卡片上没有排期入口，必须去右侧点「单段安排 / 智能排期」，手动对照阶段分钟数输入时长，再重新勾选关联该阶段；
- 此外，[SessionPlanner.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionPlanner.kt#L261-L347) 的 `add()`、`splitInto()` 与 `applyAllocation()` 在拆分单段草稿时，新增分段不会继承原分段的 `milestones`，导致把 120 分钟的单个阶段拆成两段 60 分钟时，第 2 段丢失阶段关联。

---

## 二、 详细技术改造方案

### Part 1：修复周排程器对多阶段绑定时段的全链路支持

#### 1.1 统一阶段归属提取（[WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt)）

在 `WeeklyPlan.kt` 中新增私有辅助函数，统一把 `milestones`（`MilestoneTargetKind.STAGE`）与历史单字段 `stageId` 归一化为去重保序的阶段 ID 列表：

```kotlin
private fun WorkSession.linkedStageIds(): List<String> {
    val fromMilestones = milestones
        .asSequence()
        .filter { it.kind == MilestoneTargetKind.STAGE }
        .map { it.targetId }
        .distinct()
        .toList()
    return if (fromMilestones.isNotEmpty()) fromMilestones else listOfNotNull(stageId)
}
```

#### 1.2 多阶段工时折算与 DAG 窗口计算（`stageWindows()`）

1. **阶段已排时长 `booked` 计算**：
   - 对于关联了单个阶段 $S$ 的时段：整段时长 `durationMinutes` 全部计入 $S$；
   - 对于同时关联了 $k$ 个活跃阶段（过滤掉已删除/已不在任务中的无效 ID）的多阶段时段：
     - 若这 $k$ 个阶段均设置了 `estimatedMinutes > 0`，按各阶段 `estimatedMinutes` 权重按比例分配该时段分钟数（使用最大余数法保证分摊总和精确等于时段分钟数）；
     - 若存在未设置 `estimatedMinutes` 的阶段，则在该时段涉及的 $k$ 个有效阶段之间均匀平摊（`duration / k`，余数按顺序分配）。
   - 该折算策略保证：
     - 单阶段时段与历史行为 **100% 一致**；
     - 多阶段时段的总已排工时 **不会重复叠加或漏计**，既避免过度排期，也避免只排了 30 分钟却把 2 个各 60 分钟的阶段都当成已排满。

2. **前置 / 后续时间窗口（`earliest` / `latest`）**：
   - 显式 `dependsOn` 模式：
     - `prior` 阶段的最晚结束时间：`work.filter { s -> s.linkedStageIds().any { it in prior } }.maxOfOrNull { it.endsAt } ?: first`；
     - 后继阶段的最早开始时间：`work.filter { s -> s.linkedStageIds().any { stage.id in deps[it].orEmpty() } }.minOfOrNull { it.startsAt }`；
     - 若某时段同时绑定了「某阶段及其前置阶段」（同段推进），不将同一时段自身误判为顺序冲突（窗口判断时排除仅因同段共绑造成的自锁）。
   - 顺序兜底模式（无显式 `dependsOn`）：
     - 同样以 `s.linkedStageIds()` 判断前后阶段关联，不再只看 `s.stageId`。

#### 1.3 冲突与违规校验升级（`problem(slot)`）

- 提取 `val stageIds = slot.linkedStageIds()`；
- 校验 `stageIds` 中每个阶段 ID 都存在于 `task.stages` 且非 `COMPLETED`（若有失效/已完成阶段，返回 `"阶段已变化"`）；
- 显式 `dependsOn` 模式下：
  - 对 `stageIds` 覆盖到的所有前置阶段集合 `allPriors = stageIds.flatMap { deps[it].orEmpty() }.toSet() - stageIds.toSet()` 逐一检查前置工时是否排满以及是否存在 `other.endsAt > slot.startsAt`（跳过 `other.id == slot.id`）；
  - 检查是否存在后续阶段时段 `other`（`other.id != slot.id`）满足 `other.startsAt < slot.endsAt`；
- 顺序兜底模式下：
  - 取 `minIndex = indices.min()` 与 `maxIndex = indices.max()`，对 `other.id != slot.id` 校验是否存在早于 `minIndex` 的阶段结束晚于 `slot.startsAt`，或晚于 `maxIndex` 的阶段开始早于 `slot.endsAt`。

#### 1.4 草案落库与跨端同步打通（`allocate()` & `WeeklyPlanning`）

- 在 `WeeklyPlan.allocate()`（第 378 行）构造新草案 `WorkSession` 时，同时写入规范化的 `milestones` 与兼容字段 `stageId`：
  ```kotlin
  val refs = stage?.let { listOf(MilestoneRef(MilestoneTargetKind.STAGE, it.id)) }.orEmpty()
  val slot = WorkSession(
      id = nextId(task),
      taskId = task.id,
      startsAt = chosen.start,
      endsAt = chosen.end,
      ownerUserId = input.owner,
      stageId = stage?.id,
      milestones = refs,
  )
  ```
- 检查 `WeeklyPlanning.apply()`：
  - `insertSessions(additions)` 经由 `AccountSessions.createWorkSessions` → `RoomWorkSessionDataSource.createWorkSessions` 时，现在会同时写入 `work_session_milestones` 并把 `stageIds` 写入 `WORK_SESSION_CREATE` 同步出队载荷；
  - `plan.edits` 中对既有已绑定多阶段时段做改期/解锁校验时（第 62 行），`old.copy(startsAt = next.startsAt, endsAt = next.endsAt, isLocked = next.isLocked)` 天然保留 `old.milestones`，不会误丢原有多阶段绑定。

#### 1.5 周排程时间轴检查器修复（[WeekTimeline.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeekTimeline.kt)）

- 将第 43 行：
  ```kotlin
  val stage = task?.stages?.find { it.id == slot.stageId }
  ```
  替换为共享扩展 `val stageSummary = slot.milestoneSummary(task)`，与 [WeekDiff.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeekDiff.kt) 和 [CalendarWeeklyPlannerController.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/CalendarWeeklyPlannerController.kt) 保持完全一致。

---

### Part 2：单阶段「一键就地排期」入口与拆分继承

#### 2.1 阶段卡片入口设计（[TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt)）

1. 在 `TaskRecordView` 增加状态 `var planningStage by remember(task.id) { mutableStateOf<TaskStage?>(null) }`；
2. 在 `StageDecompositionCard` 右上角按钮区（当前包含 `关联时段/调整时段`、`添加步骤`、`···`）：
   - 当 `task.status != TaskStatus.COMPLETED && stage.status != TaskStatus.COMPLETED && canSchedule` 时，展示轻量 Ghost 按钮 **`排期`**（`testTag("stage-schedule-${stage.id}")`）；
   - 文案与显隐保持极简、贴合原 Porcelain 风格：
     - 已有时段且可关联时：`排期` · `关联时段`/`调整时段` · `添加步骤` · `···`；
     - 尚无时段时：`排期` · `添加步骤` · `···`（解决此前任务无时段时阶段卡片无法直接排期的断层）；
   - 点击 `排期` 触发 `onScheduleStage(stage)` → 设置 `planningStage = stage` 并打开 `WorkSessionPlannerDialog`。
3. 在 `WorkSessionPlannerDialog` 调用处支持 `planning || planningStage != null`：
   ```kotlin
   if (planning || planningStage != null) {
       val targetStage = planningStage
       WorkSessionPlannerDialog(
           taskId = task.id,
           useCases = workSessionUseCases,
           initialStageId = targetStage?.id,
           onDismiss = {
               planning = false
               planningStage = null
           },
           onSaved = { saved ->
               planning = false
               planningStage = null
               val label = targetStage?.let { "已为阶段「${it.name}」保存 ${saved.size} 个时段" }
                   ?: "已保存 ${saved.size} 个个人时段"
               onToast(label)
           },
       )
   }
   ```

#### 2.2 排期器单阶段预填与拆分继承（[WorkSessionPlannerDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WorkSessionPlannerDialog.kt) & [SessionPlanner.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionPlanner.kt)）

1. **`WorkSessionPlannerDialog` 新增可选参数**：
   - `initialStageId: String? = null`（加入 `key(taskId, useCases, original?.id, initialStageId)`，确保切换不同阶段重新打开时独立初始化）。
2. **`SessionPlanner` 支持 `initialStageId: String? = null` 初始化策略**：
   - 预绑定集合：`val defaultMilestones = initialStageId?.let { listOf(MilestoneRef(MilestoneTargetKind.STAGE, it)) }.orEmpty()`；
   - 在 `loaded(data)` 首次初始化首个 `PlanPart` 时（当 `original == null && initialDraft == null && initialStageId != null`）：
     - 查找 `val stage = data.task.stages.firstOrNull { it.id == initialStageId }`；
     - **计算该阶段的建议排期时长**：
       - 计算该阶段已有有效预约时长 `bookedMinutes`（统计 `data.existing` 中非取消且 `COMPLETED || endsAt > data.nowMillis`、且关联了 `stage.id` 的时段时长，多阶段时段同样采用与 `WeeklyPlan` 一致的折算规则）；
       - 若 `stage.estimatedMinutes != null`：
         - `remaining = stage.estimatedMinutes - bookedMinutes`；
         - 若 `remaining > 0` 则默认取 `remaining.coerceAtLeast(15)`；若已排满则回退 `minOf(stage.estimatedMinutes, 60)` 供用户加排；
       - 若 `stage.estimatedMinutes == null`：回退 `data.durationMinutes.takeIf { it > 0 } ?: 60`。
     - **自动匹配首个空闲时段**：
       - 若该阶段配置了 `dependsOn`，优先把前置未完阶段已有时段的最晚 `endsAt` 作为推荐起始下限 `earliestStart = maxOf(data.nowMillis, priorLatestEnd)`（若之后无空档则平滑回退到 `data.nowMillis`）；
       - 调用 `data.freeTime().fitSessions(targetDuration)` 选中首个无冲突空档并生成带 `milestones = defaultMilestones` 的 `PlanPart`。
3. **拆分 / 追加分段时的阶段绑定继承**：
   - `SessionPlanner.add(data)`：新建分段默认继承 `active.milestones.ifEmpty { defaultMilestones }`；
   - `SessionPlanner.splitInto(count, data)`：拆分目标总时长在 `initialStageId != null` 且尚未手工改时长时，优先采用当前草稿总时长（即该阶段剩余时长），并且新产生的每一段自动继承 `existing?.milestones?.ifEmpty { defaultMilestones } ?: defaultMilestones`；
   - `SessionPlanner.applyAllocation(allocation, append)`：
     - 拆分当前段（`!append`）时，拆分出的全部子段都继承 `active.milestones`；
     - 补齐追加（`append`）时，若存在 `defaultMilestones`，追加分段默认带上 `defaultMilestones`。
4. **弹窗顶部轻量上下文提示**：
   - 当 `initialStageId != null` 且找到对应 `stage` 时，在 `WorkSessionPlannerDialog` 顶部副标题展示柔和胶囊或小字：`正在为阶段「${stage.name}」排期`（含该阶段估时与已排时长摘要，如 `估时 90m · 已排 30m`），同时保留用户自由修改关联阶段的完整权限。

---

## 三、 涉及文件与实施步骤

| 步骤 | 文件路径（相对 `Project/`） | 改动摘要 |
| --- | --- | --- |
| **Step 1** | [WeeklyPlan.kt](file:///d:/Code/SAD/Project/apps/client/shared/src/commonMain/kotlin/com/kaixu/domain/usecase/scheduling/WeeklyPlan.kt) | 新增 `linkedStageIds()` 与多阶段工时折算；更新 `stageWindows()`、`problem()`、`allocate()`（写入 `milestones`） |
| **Step 2** | [WeekTimeline.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WeekTimeline.kt) | `WeekInspector` 改用 `slot.milestoneSummary(task)` 透出多阶段摘要 |
| **Step 3** | [SessionPlanner.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/SessionPlanner.kt) | 支持 `initialStageId` 预填阶段剩余时长、前置依赖起算时间、预绑定 `milestones` 及 `add`/`splitInto`/`applyAllocation` 继承绑定 |
| **Step 4** | [WorkSessionPlannerDialog.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/scheduling/WorkSessionPlannerDialog.kt) | 新增 `initialStageId` 参数与顶部单阶段排期上下文提示 |
| **Step 5** | [TaskRecordView.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/main/kotlin/com/kaixu/desktop/presentation/ui/records/TaskRecordView.kt) | `StageDecompositionCard` 右上角增加 `排期` 入口并联动 `WorkSessionPlannerDialog` |
| **Step 6** | [WeeklyPlanTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/WeeklyPlanTest.kt)、[RecordCardDetailTest.kt](file:///d:/Code/SAD/Project/apps/client/desktopApp/src/test/kotlin/com/kaixu/desktop/RecordCardDetailTest.kt) 及 `shared` 测试 | 补齐周排程多阶段单测、落库/同步回归测试及单阶段一键排期 UI 交互测试 |

---

## 四、 验证与验收清单

### 4.1 自动化测试

1. **周排程与同步回归（`:shared:jvmTest` & `WeeklyPlanTest`）**：
   - 多阶段绑定时段（`stageId == null`，`milestones` 含 2 个 `STAGE`）能正确扣减对应阶段预算（含按估时权重折算与均分折算两种场景），不再重复排期；
   - 多阶段绑定时段在 `dependsOn` DAG 模式与默认顺序模式下正确参与 `earliest` / `latest` 与 `problem()` 校验；
   - `WeeklyPlan.allocate()` 生成的草案时段自动携带 `milestones`，经 `WeeklyPlanning.apply()` 落库后：`work_session_milestones` 存在对应记录，且 `AccountSessions` 出队的 `WORK_SESSION_CREATE` 载荷包含正确 `stageIds`；
   - 对既有绑定了多阶段的时段在周排程中改期并应用后，原多阶段绑定完好保留；
   - `WeekInspector` 选中多阶段时段时正确显示阶段摘要而非空白。
2. **单阶段一键排期与拆分继承（`:desktopApp:test`）**：
   - 任务无任何时段时，阶段卡片右上角可见 `排期` 按钮（已完成阶段不显示）；
   - 点击阶段卡片 `排期` 打开弹窗：自动预填该阶段剩余估时（已排 30m / 估时 90m → 预填 60m）、默认预绑定该阶段、标题区提示对应阶段名；
   - 在该弹窗内点击 `均分 2 段`、`+ 添加一段` 或 `智能拆分` 后，所有新分段均自动继承该阶段绑定；保存后返回任务详情页，该阶段卡片下方立即可见新生成的关联时段胶囊。

### 4.2 回归命令

```powershell
$env:JAVA_HOME = 'D:\jbrsdk-21.0.9'
.\gradlew.bat -PdesktopOnly=true :shared:jvmTest :desktopApp:test
```
