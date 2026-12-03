package com.kaixu.desktop.preview

import com.kaixu.core.platform.CalendarDate
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.defaultDesktopDatabaseFile
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.domain.model.scheduling.WorkSession
import com.kaixu.domain.model.scheduling.WorkSessionStatus
import com.kaixu.domain.model.tasks.Task
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.tasks.TaskStatus
import com.kaixu.domain.model.workspaces.WorkspaceKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking

private const val ShowcaseMinute = 60_000L
private val ShowcaseZone = LocalZone.of("Asia/Shanghai")

/**
 * 写入一套完整的桌面端本地示例数据（工作区、重复课程、共享例会、重叠日程、个人工作时段与多维度任务），
 * 覆盖上周、本周与下周，便于直接验收首页、统一日历工作台、工作区滚轮筛选与任务组合筛选。
 */
internal suspend fun seedDesktopCalendarShowcase(sources: LocalDataSources, now: Long) {
    val today = ShowcaseZone.localDateOf(now)
    val monday = CalendarDate.weekStartMonday(today)
    val prevMonday = CalendarDate.plusDays(monday, -7)
    val repeatUntil = CalendarDate.plusDays(monday, 27)
    val yesterday = CalendarDate.plusDays(today, -1)
    val tomorrow = CalendarDate.plusDays(today, 1)

    fun id(key: String) = UUID.nameUUIDFromBytes("kaixu-calendar-showcase:$key".toByteArray()).toString()
    fun at(date: String, hour: Int, minute: Int = 0): Long =
        ShowcaseZone.atLocalDateTimeMillis(date, (hour * 60L + minute) * ShowcaseMinute)

    // 7 个工作区（含 1 个关联项目与 1 个归档课程），同时验证工作区胶囊超宽滚轮滑动与渐隐遮罩。
    val se = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "软件工程", "软件系统分析、架构与协作工程")
    val db = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "数据库系统原理", "关系代数、事务隔离与索引优化")
    val algo = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "算法与数据结构", "图论、动态规划与复杂度分析")
    val net = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "计算机网络", "协议栈、拥塞控制与抓包实验")
    val os = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "操作系统", "进程调度、虚拟内存与文件系统")
    val kaixu = sources.workspaces.createWorkspace(
        WorkspaceKind.PROJECT,
        "KaiXu 课程项目",
        "桌面端统一日历与任务工作台研发",
        linkedCourseId = se.id,
    )
    val dm = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "离散数学", "上学期已归档课程")

    sources.writeTransaction {
        // 每周重复课程（跨 4 周，验证左右切周）
        val events = listOf(
            FixedEvent(
                id = id("evt-se-class"),
                title = "软件工程导论 · A201",
                startsAt = at(prevMonday, 8, 30),
                endsAt = at(prevMonday, 10, 5),
                description = "系统架构与状态建模案例",
                workspaceId = se.id,
                repeatWeekdays = setOf(1, 3),
                repeatUntil = repeatUntil,
                reminderOffsetMinutes = 15,
            ),
            FixedEvent(
                id = id("evt-db-class"),
                title = "数据库系统原理 · B305",
                startsAt = at(CalendarDate.plusDays(prevMonday, 1), 10, 15),
                endsAt = at(CalendarDate.plusDays(prevMonday, 1), 11, 50),
                description = "B+ 树索引与执行计划调优",
                workspaceId = db.id,
                repeatWeekdays = setOf(2, 4),
                repeatUntil = repeatUntil,
                reminderOffsetMinutes = 15,
            ),
            FixedEvent(
                id = id("evt-algo-class"),
                title = "算法与数据结构 · C102",
                startsAt = at(prevMonday, 14, 0),
                endsAt = at(prevMonday, 15, 35),
                description = "动态规划状态压缩与例题",
                workspaceId = algo.id,
                repeatWeekdays = setOf(1, 4),
                repeatUntil = repeatUntil,
            ),
            FixedEvent(
                id = id("evt-net-class"),
                title = "计算机网络 · A108",
                startsAt = at(CalendarDate.plusDays(prevMonday, 2), 14, 0),
                endsAt = at(CalendarDate.plusDays(prevMonday, 2), 15, 35),
                description = "TCP 拥塞控制与流量管理",
                workspaceId = net.id,
                repeatWeekdays = setOf(3, 5),
                repeatUntil = repeatUntil,
            ),
            FixedEvent(
                id = id("evt-os-lab"),
                title = "操作系统实验 · 机房 402",
                startsAt = at(CalendarDate.plusDays(prevMonday, 4), 9, 0),
                endsAt = at(CalendarDate.plusDays(prevMonday, 4), 11, 0),
                description = "多级反馈队列调度实验",
                workspaceId = os.id,
                repeatWeekdays = setOf(5),
                repeatUntil = repeatUntil,
            ),
            // 本周单次固定事件与重叠示例
            FixedEvent(
                id = id("evt-db-lab"),
                title = "数据库实验 4 机房答辩",
                startsAt = at(CalendarDate.plusDays(monday, 2), 16, 0),
                endsAt = at(CalendarDate.plusDays(monday, 2), 17, 15),
                description = "携带实验报告与索引压测脚本",
                workspaceId = db.id,
            ),
            FixedEvent(
                id = id("evt-design-talk"),
                title = "学术讲座：桌面交互设计",
                startsAt = at(CalendarDate.plusDays(monday, 3), 15, 0),
                endsAt = at(CalendarDate.plusDays(monday, 3), 16, 30),
                description = "图书馆报告厅 · 独立安排",
                workspaceId = null,
            ),
            FixedEvent(
                id = id("evt-dm-archived"),
                title = "离散数学历史归档复习",
                startsAt = at(CalendarDate.plusDays(monday, 1), 16, 0),
                endsAt = at(CalendarDate.plusDays(monday, 1), 17, 0),
                description = "归档工作区只读历史记录",
                workspaceId = dm.id,
            ),
            // 下周单次事件
            FixedEvent(
                id = id("evt-next-week-demo"),
                title = "课程项目联调演示",
                startsAt = at(CalendarDate.plusDays(monday, 8), 14, 0),
                endsAt = at(CalendarDate.plusDays(monday, 8), 15, 30),
                description = "演示合并后的日历与任务工作台",
                workspaceId = kaixu.id,
            ),
            // 共享事件（与他人成员协作，含周二重叠场景）
            FixedEvent(
                id = id("evt-shared-weekly"),
                title = "KaiXu 项目周例会",
                startsAt = at(CalendarDate.plusDays(monday, 1), 10, 30),
                endsAt = at(CalendarDate.plusDays(monday, 1), 12, 0),
                description = "同步桌面端 UI 细节评审结论",
                workspaceId = kaixu.id,
                createdBy = "teammate-chen",
            ),
            FixedEvent(
                id = id("evt-shared-qa"),
                title = "测试用例与验收对齐",
                startsAt = at(CalendarDate.plusDays(monday, 4), 16, 0),
                endsAt = at(CalendarDate.plusDays(monday, 4), 17, 15),
                description = "确认 Issue #38 验收清单",
                workspaceId = kaixu.id,
                createdBy = "teammate-chen",
            ),
            FixedEvent(
                id = id("evt-shared-next"),
                title = "下周迭代里程碑评审",
                startsAt = at(CalendarDate.plusDays(monday, 10), 10, 0),
                endsAt = at(CalendarDate.plusDays(monday, 10), 11, 30),
                description = "评审平铺视图与真实写操作接入",
                workspaceId = kaixu.id,
                createdBy = "teammate-chen",
            ),
        )
        for (event in events) {
            sources.fixedEvents.createEvent(event)
        }

        // 任务清单：10 条未完成 + 4 条已完成，覆盖各类截止日期、工作区与排期状态
        val tUiPolish = Task(
            id = id("task-ui-polish"),
            title = "完善日历工作台交互细节",
            description = "固定顶栏三段锚位、左右按周切换与任务筛选下拉菜单",
            workspaceId = kaixu.id,
            status = TaskStatus.IN_PROGRESS,
            priority = TaskPriority.HIGH,
            deadlineAt = at(today, 18, 0),
            estimatedMinutes = 60,
        )
        val tDbReport = Task(
            id = id("task-db-report"),
            title = "提交数据库实验 4 报告",
            description = "补齐 B+ 树索引与查询计划对比截图",
            workspaceId = db.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.HIGH,
            deadlineDate = today,
            estimatedMinutes = 90,
        )
        val tSeInterview = Task(
            id = id("task-se-interview"),
            title = "整理软件工程用户访谈纪要",
            description = "提炼 5 位同学对日程与任务合屏的高频诉求",
            workspaceId = se.id,
            status = TaskStatus.IN_PROGRESS,
            priority = TaskPriority.HIGH,
            deadlineAt = at(CalendarDate.plusDays(today, 2), 20, 0),
            estimatedMinutes = 45,
        )
        val tNetOverdue = Task(
            id = id("task-net-overdue"),
            title = "补交计网 Wireshark 抓包分析",
            description = "补充三次握手与丢包重传时序说明",
            workspaceId = net.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.HIGH,
            deadlineDate = CalendarDate.plusDays(today, -2),
            estimatedMinutes = 60,
        )
        val tAlgoReview = Task(
            id = id("task-algo-review"),
            title = "复习动态规划与最短路专题",
            description = "整理状态转移模板与 4 道课堂习题",
            workspaceId = algo.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.NORMAL,
            deadlineDate = CalendarDate.plusDays(today, 3),
            estimatedMinutes = 90,
        )
        val tOsNotes = Task(
            id = id("task-os-notes"),
            title = "编写操作系统进程调度实验笔记",
            description = "对比时间片轮转与多级反馈队列等待时长",
            workspaceId = os.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.NORMAL,
            deadlineDate = CalendarDate.plusDays(today, 5),
            estimatedMinutes = 60,
        )
        val tStreamPlan = Task(
            id = id("task-stream-plan"),
            title = "梳理平铺视图滚动与大面板编辑方案",
            description = "确认按日连续下滑跨日与全幅详情页过渡",
            workspaceId = kaixu.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.NORMAL,
            deadlineAt = at(CalendarDate.plusDays(today, 4), 21, 0),
            estimatedMinutes = 45,
        )
        val tStandaloneElective = Task(
            id = id("task-standalone-elective"),
            title = "整理下学期选修课参考清单",
            description = "关注人机交互与分布式系统课程时间",
            workspaceId = null,
            status = TaskStatus.TODO,
            priority = TaskPriority.LOW,
            estimatedMinutes = 30,
        )
        val tStandaloneBackup = Task(
            id = id("task-standalone-backup"),
            title = "归档个人论文与实验资料",
            description = "同步到移动硬盘并整理目录标签",
            workspaceId = null,
            status = TaskStatus.TODO,
            priority = TaskPriority.LOW,
            estimatedMinutes = 30,
        )
        val tSeCoverage = Task(
            id = id("task-se-coverage"),
            title = "核对小组分工与集成测试覆盖率",
            description = "准备下周课程阶段性检查文档",
            workspaceId = se.id,
            status = TaskStatus.TODO,
            priority = TaskPriority.NORMAL,
            deadlineDate = CalendarDate.plusDays(today, 9),
            estimatedMinutes = 45,
        )
        val tDoneHome = Task(
            id = id("task-done-home"),
            title = "确认首页毛玻璃卡片视觉规范",
            description = "已完成三日锚点与底部快速捕获胶囊验收",
            workspaceId = kaixu.id,
            status = TaskStatus.COMPLETED,
            priority = TaskPriority.NORMAL,
            deadlineDate = yesterday,
            completedAt = at(yesterday, 17, 30),
            estimatedMinutes = 45,
        )
        val tDoneDbEr = Task(
            id = id("task-done-db-er"),
            title = "完成数据库 ER 图与第三范式检查",
            description = "已通过助教预审",
            workspaceId = db.id,
            status = TaskStatus.COMPLETED,
            priority = TaskPriority.HIGH,
            deadlineDate = yesterday,
            completedAt = at(yesterday, 20, 15),
            estimatedMinutes = 60,
        )
        val tDoneAlgoHw = Task(
            id = id("task-done-algo-hw"),
            title = "提交算法第三次课后作业",
            workspaceId = algo.id,
            status = TaskStatus.COMPLETED,
            priority = TaskPriority.NORMAL,
            deadlineDate = CalendarDate.plusDays(today, -2),
            completedAt = at(CalendarDate.plusDays(today, -2), 18, 0),
        )
        val tDoneStandalone = Task(
            id = id("task-done-standalone"),
            title = "更新本学期课程表与教学周备忘",
            workspaceId = null,
            status = TaskStatus.COMPLETED,
            priority = TaskPriority.LOW,
            completedAt = at(CalendarDate.plusDays(today, -3), 16, 0),
        )

        val allTasks = listOf(
            tUiPolish, tDbReport, tSeInterview, tNetOverdue, tAlgoReview,
            tOsNotes, tStreamPlan, tStandaloneElective, tStandaloneBackup, tSeCoverage,
            tDoneHome, tDoneDbEr, tDoneAlgoHw, tDoneStandalone,
        )
        for (task in allTasks) {
            sources.tasks.createTask(task)
        }

        // 个人工作时段（仅我）：覆盖当前进行中、今日晚间、明日、周中、周末、昨日已完成与下周
        val dayStart = ShowcaseZone.startOfDayMillis(today)
        val dayEnd = ShowcaseZone.startOfNextDayMillis(today)
        val liveStart = (now - 20 * ShowcaseMinute).coerceIn(dayStart + 8 * 60 * ShowcaseMinute, dayEnd - 90 * ShowcaseMinute)
        val liveEnd = liveStart + 60 * ShowcaseMinute

        val sessions = listOf(
            WorkSession(
                id = id("ses-live-ui"),
                taskId = tUiPolish.id,
                startsAt = liveStart,
                endsAt = liveEnd,
                ownerUserId = LOCAL_ACTOR_ID,
                note = "聚焦调优日历顶栏与右侧任务筛选器",
                status = WorkSessionStatus.PLANNED,
            ),
            WorkSession(
                id = id("ses-today-db"),
                taskId = tDbReport.id,
                startsAt = at(today, 19, 0),
                endsAt = at(today, 20, 30),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "整理实验截图并导出 PDF",
                status = WorkSessionStatus.PLANNED,
            ),
            WorkSession(
                id = id("ses-tomorrow-se"),
                taskId = tSeInterview.id,
                startsAt = at(tomorrow, 19, 30),
                endsAt = at(tomorrow, 20, 45),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "汇总访谈记录与痛点清单",
                status = WorkSessionStatus.PLANNED,
            ),
            WorkSession(
                id = id("ses-thu-algo"),
                taskId = tAlgoReview.id,
                startsAt = at(CalendarDate.plusDays(monday, 3), 19, 0),
                endsAt = at(CalendarDate.plusDays(monday, 3), 20, 30),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "刷 3 道区间 DP 题目",
                status = WorkSessionStatus.PLANNED,
            ),
            WorkSession(
                id = id("ses-sat-algo"),
                taskId = tAlgoReview.id,
                startsAt = at(CalendarDate.plusDays(monday, 5), 10, 0),
                endsAt = at(CalendarDate.plusDays(monday, 5), 11, 30),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "梳理最短路与拓扑排序总结",
                status = WorkSessionStatus.PLANNED,
            ),
            WorkSession(
                id = id("ses-yesterday-done"),
                taskId = tDoneDbEr.id,
                startsAt = at(yesterday, 19, 0),
                endsAt = at(yesterday, 20, 15),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "已完成范式校核",
                status = WorkSessionStatus.COMPLETED,
            ),
            WorkSession(
                id = id("ses-next-week-stream"),
                taskId = tStreamPlan.id,
                startsAt = at(CalendarDate.plusDays(monday, 7), 19, 0),
                endsAt = at(CalendarDate.plusDays(monday, 7), 20, 15),
                ownerUserId = LOCAL_ACTOR_ID,
                note = "整理平铺模式交互草图",
                status = WorkSessionStatus.PLANNED,
            ),
        )
        for (session in sessions) {
            sources.workSessions.createWorkSession(session)
        }
    }

    // 最后归档离散数学课程，确保历史日程/只读归档状态完整可用。
    sources.workspaces.archiveWorkspace(dm.id)
}

/**
 * 清空并重置本地桌面数据库，写入一整套干净连贯的正式示例数据。
 * 显式运行：.\gradlew.bat -PdesktopOnly=true :desktopApp:seedCalendarShowcase
 */
fun main(args: Array<String>) = runBlocking {
    val file = args.firstOrNull()?.let(::File) ?: defaultDesktopDatabaseFile()
    val siblings = listOf(
        file,
        File("${file.path}-wal"),
        File("${file.path}-shm"),
    )
    for (candidate in siblings) {
        if (candidate.exists()) {
            check(candidate.delete()) {
                "无法清除现有数据库文件 ${candidate.absolutePath}，请先关闭正在运行的 KaiXu 桌面应用后重试。"
            }
        }
    }
    val database = openDesktopDatabase(file)
    try {
        seedDesktopCalendarShowcase(LocalDataSources(database), System.currentTimeMillis())
        println("已清空旧数据并向本地库写入完整示例数据：${file.absolutePath}")
    } finally {
        database.close()
    }
}
