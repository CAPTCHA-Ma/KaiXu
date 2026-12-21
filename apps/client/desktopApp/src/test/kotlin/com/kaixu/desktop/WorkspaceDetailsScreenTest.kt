package com.kaixu.desktop

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.*
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.saveCandidateLocation
import com.kaixu.desktop.presentation.ui.workspaces.*
import com.kaixu.domain.model.scheduling.FixedEvent
import com.kaixu.desktop.presentation.ui.workspaces.workspaceToday
import com.kaixu.domain.model.tasks.TaskPriority
import com.kaixu.domain.model.workspaces.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jetbrains.skia.Image
import org.junit.*
import org.junit.Assert.*

class WorkspaceDetailsScreenTest {
    @get:Rule val compose = createComposeRule()
    private class TestOwner : LifecycleOwner, ViewModelStoreOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        override val viewModelStore = ViewModelStore()
    }
    private val owner = TestOwner()
    private val visible = mutableStateOf(true)
    private val directory = Files.createTempDirectory("kaixu-workspace-profile").toFile()
    private val file = directory.resolve("test.db")
    private val database = openDesktopDatabase(file)
    private val sources = LocalDataSources(database)
    private val timetable = directory.resolve("课表.csv")
    private val courseName = "系统分析与设计"
    private var schoolPage: String? = null

    private fun start(viewport: Modifier = Modifier, mounted: LocalDataSources = sources) {
        val graph = AppGraph(mounted)
        compose.setContent {
            if (visible.value) CompositionLocalProvider(
                LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner,
                LocalTimetablePicker provides { timetable },
                LocalTongjiBrowser provides { schoolPage },
            ) {
                Box(viewport) {
                    DesktopApp(graph, localDataSources = mounted)
                }
            }
        }
        tag("nav-workspaces").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitForIdle()
        compose.waitUntil(8000) { compose.onAllNodes(hasText("新建工作区") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun stop() {
        if (!visible.value) return
        compose.runOnUiThread {
            visible.value = false
        }
        compose.waitForIdle()
        compose.runOnUiThread {
            owner.lifecycle.currentState = Lifecycle.State.DESTROYED
            owner.viewModelStore.clear()
        }
        compose.waitForIdle()
        database.close()
    }

    @After fun close() {
        stop()
        directory.deleteRecursively()
    }

    private fun tag(value: String) = compose.onNodeWithTag(value)
    private fun click(value: String) = compose.onNodeWithText(value).performSemanticsAction(SemanticsActions.OnClick) { it() }
    private fun input(key: String, value: String) = tag(key).performTextReplacement(value)
    private fun waitFor(key: String) {
        compose.waitUntil(8000) { compose.onAllNodesWithTag(key).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun save(form: String = "workspace-form", button: String = "workspace-form-save") {
        val saveButton = tag(button)
        if (form != "workspace-form") saveButton.performScrollTo()
        saveButton.assertIsDisplayed().performClick()
        compose.waitUntil(8000) { compose.onAllNodesWithTag(form).fetchSemanticsNodes().isEmpty() }
    }

    private fun screenshot(name: String, dialogTag: String? = null) {
        compose.waitForIdle()
        val image = (if (dialogTag != null) tag(dialogTag) else compose.onRoot()).captureToImage()
        val output = File("build/reports/workspaces/$name.png")
        output.parentFile.mkdirs()
        Image.makeFromBitmap(image.asSkiaBitmap()).use { output.writeBytes(requireNotNull(it.encodeToData()).bytes) }
    }

    @Test fun createCancelReopenValidateAndCreateLinkedProject() {
        start()
        click("新建工作区")
        input("course-code", "丢弃")
        click("取消")
        click("新建工作区")
        tag("course-code").assertTextEquals("")
        input("workspace-name", courseName)
        input("course-code", "CS310")
        input("course-teacher", "陈老师")
        input("course-term", "2026 秋季")
        input("course-classroom", "工学楼 A301")
        input("course-credits", "-1")
        tag("assessment-COURSEWORK").performClick()
        tag("workspace-editor-save").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("学分请填写", substring = true).fetchSemanticsNodes().isNotEmpty() }
        input("course-credits", "3.5")
        input("workspace-description", "平时作业 40% · 课程项目 60%")
        screenshot("course-form", "workspace-editor-modal")
        save("workspace-editor-modal", "workspace-editor-save")
        waitFor("workspace-profile")
        compose.onNodeWithText("陈老师").assertIsDisplayed()
        compose.onNodeWithText("创建关联项目").performScrollTo().performClick()
        input("workspace-name", "开序 · 桌面工作区")
        input("project-lead", "林一")
        input("project-start", "2026-09-01")
        input("project-deadline", "2026-12-24")
        input("project-deliverable", "桌面原型与验收报告")
        tag("phase-DEVELOPING").performClick()
        input("workspace-description", "完成课程资料导入、任务创建与日历联动。")
        screenshot("project-form", "workspace-editor-modal")
        save("workspace-editor-modal", "workspace-editor-save")
        waitFor("workspace-profile")
        compose.onNodeWithText("桌面原型与验收报告").assertIsDisplayed()
        val spaces = runBlocking { sources.workspaces.listWorkspaces() }
        val project = spaces.single { it.kind == WorkspaceKind.PROJECT }
        assertEquals(spaces.single { it.kind == WorkspaceKind.COURSE }.id, project.linkedCourseId)
        assertEquals(ProjectPhase.DEVELOPING, project.details.phase)
        assertNull(project.details.teacher)
        screenshot("project-profile")
        tag("workspace-back").performClick()
        screenshot("workspace-directory")
        input("workspace-search", "陈老师")
        tag("workspace-card-${project.id}").assertDoesNotExist()
        compose.onNodeWithText(courseName).assertIsDisplayed()
    }

    @Test fun workspaceTaskListShowsOnlyItsOwnTasksWithoutWeeklyPlanner() {
        val course = runBlocking {
            val space = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName)
            val tasks = AppGraph(sources).taskUseCases
            tasks.create(com.kaixu.domain.model.tasks.Task(title = "整理用例", workspaceId = space.id, estimatedMinutes = 60,
                deadlineDate = com.kaixu.desktop.presentation.ui.scheduling.dayOf(System.currentTimeMillis()).toString()))
            tasks.create(com.kaixu.domain.model.tasks.Task(title = "准备其他课程的展示", estimatedMinutes = 30,
                deadlineDate = com.kaixu.desktop.presentation.ui.scheduling.dayOf(System.currentTimeMillis()).toString()))
            space
        }
        start()
        waitFor("workspace-card-${course.id}")
        tag("workspace-card-${course.id}").performClick()
        val task = runBlocking { sources.tasks.listTasksByWorkspace(course.id).single() }
        waitFor("overview-task-${task.id}")
        tag("overview-week").assertDoesNotExist()
        compose.onNodeWithText("整周排期").assertDoesNotExist()
        compose.onNodeWithText("准备其他课程的展示").assertDoesNotExist()
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
    }

    @Test fun bothWeeklyEntriesExitWithoutWrites() {
        runBlocking { AppGraph(sources).taskUseCases.create(com.kaixu.domain.model.tasks.Task(
            title = "准备展示", estimatedMinutes = 60)) }
        start()
        screenshot("weekly-directory-entry")
        tag("workspace-week").performClick()
        waitFor("week-timeline")
        click("退出")
        waitFor("workspace-week")
        tag("nav-schedule").performSemanticsAction(SemanticsActions.OnClick) { it() }
        compose.waitUntil(8000) { compose.onAllNodesWithText("整周安排").fetchSemanticsNodes().size == 1 }
        screenshot("weekly-calendar-entry")
        click("整周安排")
        waitFor("week-timeline")
        click("退出")
        assertTrue(runBlocking { sources.workSessions.listWorkSessions().isEmpty() })
    }

    @Test fun accountProfilesShowBothEditors() {
        val account = LocalDataSources(database, SpaceContext.account("38c14f52-e1c7-4577-8963-de334f6db5b1", 1))
        start(mounted = account)
        tag("workspace-create-btn").performClick()
        waitFor("course-code")
        input("workspace-name", courseName)
        input("course-code", "CS301")
        input("course-teacher", "陈老师")
        input("course-term", "2026 秋季")
        input("course-classroom", "工学楼 A301")
        input("course-credits", "3.5")
        tag("assessment-COURSEWORK").performClick()
        screenshot("account-course", "workspace-editor-modal")
        save("workspace-editor-modal", "workspace-editor-save")
        waitFor("workspace-profile")
        compose.onNodeWithText("创建关联项目").performScrollTo().performClick()
        input("workspace-name", "开序 · 工作区原型")
        input("project-lead", "林一")
        input("project-start", "2026-09-01")
        input("project-deadline", "2026-12-24")
        input("project-deliverable", "交互原型与验收报告")
        tag("phase-DEVELOPING").performClick()
        screenshot("account-project", "workspace-editor-modal")
        save("workspace-editor-modal", "workspace-editor-save")
        waitFor("workspace-profile")
        assertEquals(2, runBlocking { account.workspaces.listWorkspaces().size })
    }

    @Test fun accountWorkspaceQueuesLinkFromInlineEditor() {
        val account = LocalDataSources(database, SpaceContext.account("38c14f52-e1c7-4577-8963-de334f6db5b1", 1))
        val project = runBlocking { account.workspaces.createWorkspace(WorkspaceKind.PROJECT, "线上资料") }
        start(mounted = account)
        tag("workspace-card-${project.id}").performClick()
        waitFor("overview-create-task")
        click("全部资料")
        waitFor("workspace-resources-back")
        tag("resource-create").performClick()
        waitFor("resource-name")
        input("resource-name", "项目文档")
        input("resource-url", "https://example.org/docs")
        tag("resource-save").performScrollTo().performClick()
        compose.waitUntil(8000) { compose.onAllNodesWithTag("resource-name").fetchSemanticsNodes().isEmpty() }
        val resource = runBlocking { account.resources.listResourcesByWorkspace(project.id).single() }
        assertEquals("https://example.org/docs", resource.url)
        waitFor("account-resource-${resource.id}")
        tag("account-resource-${resource.id}").assertHasNoClickAction()
        screenshot("account-resource-library")
        input("resource-search", "不存在")
        compose.onNodeWithText("没有符合条件的资料").assertExists()
        input("resource-search", "项目")
        tag("resource-filter-TEXT").performClick()
        tag("account-resource-${resource.id}").assertDoesNotExist()
        tag("resource-filter-LINK").performClick()
        tag("account-resource-${resource.id}").assertExists()
        tag("workspace-resources-back").performClick()
        waitFor("resource-create-summary")
        tag("resource-create-summary").performScrollTo().performClick()
        waitFor("resource-name")
        val command = runBlocking { database.syncDao().outstanding().single { it.operationType == "RESOURCE_CREATE" } }
        assertEquals(resource.id, command.entityId)
    }

    @Test fun accountWorkspaceQueuesEstimateAndEnablesEditing() {
        val account = LocalDataSources(database, SpaceContext.account("38c14f52-e1c7-4577-8963-de334f6db5b1", 1))
        val project = runBlocking { account.workspaces.createWorkspace(WorkspaceKind.PROJECT, "线上项目") }
        start(mounted = account)
        tag("workspace-card-${project.id}").performClick()
        waitFor("overview-create-task")
        tag("overview-create-task").assertIsDisplayed().performClick()
        input("task-minutes", "45")
        input("workspace-quick-task-title", "同步评审记录")
        tag("task-priority-HIGH").performClick()
        save("workspace-quick-task-modal", "workspace-quick-task-save")
        val task = runBlocking { account.tasks.listTasksByWorkspace(project.id).single() }
        assertEquals("同步评审记录", task.title)
        assertEquals(TaskPriority.HIGH, task.priority)
        assertEquals(45, task.estimatedMinutes)
        val command = runBlocking { database.syncDao().outstanding().single { it.operationType == "TASK_CREATE" } }
        assertEquals(task.id, command.entityId)
        assertEquals("45", Json.parseToJsonElement(command.payloadJson).jsonObject["estimatedMinutes"].toString())
        val plan = "overview-plan-${task.id}"
        waitFor(plan)
        tag(plan).performScrollTo().performSemanticsAction(SemanticsActions.OnClick) { it() }
        waitFor("estimate-open")
        tag("estimate-open").assertIsEnabled().assertTextContains("45")
        tag("estimate-unit-trigger").assertIsEnabled().assertTextContains("分钟")
        tag("plan-start").assertIsEnabled()
        tag("plan-end").assertIsEnabled()
        tag("plan-save").assertIsEnabled()
    }

    @Test fun courseRepeatRangeKeepsTheTermDefaultUntilTheStartExceedsIt() {
        val course = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName) }
        start()
        tag("workspace-card-${course.id}").performClick()
        waitFor("course-add")
        tag("course-add").performClick()
        input("lesson-date", "2026-09-01")
        tag("lesson-weekly-true").performClick()
        tag("lesson-until").assertTextEquals("2026-12-15")
        input("lesson-date", "2027-01-31")
        tag("lesson-until").assertTextEquals("2027-02-28")
        input("lesson-until", "2027-01-30")
        tag("workspace-form-save").performClick()
        compose.onNodeWithText("重复结束日期不能早于开始日期").assertExists()
        assertTrue(runBlocking { sources.fixedEvents.listEventsByWorkspace(course.id).isEmpty() })
        input("lesson-until", "2027-01-31")
        save()
        assertEquals("2027-01-31", runBlocking { sources.fixedEvents.listEventsByWorkspace(course.id).single().repeatUntil })
    }

    @Test fun activeCourseCreatesTaskAndWeeklyEventThenReopensFromDisk() {
        val course = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName,
            description = "平时作业 40% · 课程项目 60%", details = WorkspaceDetails(code = "CS310", teacher = "陈老师",
                credits = "3.5", term = "2026 秋季", classroom = "工学楼 A301", assessment = Assessment.COURSEWORK)) }
        start()
        tag("workspace-card-${course.id}").performClick()
        waitFor("overview-create-task")
        tag("overview-create-task").assertIsDisplayed().performClick()
        input("workspace-quick-task-title", "整理用例图与验收清单")
        tag("task-priority-HIGH").performClick()
        click("具体时刻")
        val due = "workspace-quick-task-date"
        tag("$due-calendar-toggle").performScrollTo().performClick()
        waitFor("$due-calendar-grid")
        tag("$due-cal-day-${workspaceToday().plusDays(1)}").performClick()
        compose.waitForIdle()
        tag("$due-calendar-grid").assertDoesNotExist()
        input("task-minutes", "45")
        input("workspace-quick-task-time", "17:30")
        screenshot("workspace-task", "workspace-quick-task-modal")
        save("workspace-quick-task-modal", "workspace-quick-task-save")
        val task = runBlocking { sources.tasks.listTasksByWorkspace(course.id).single() }
        waitFor("overview-task-${task.id}")
        tag("course-add").performClick()
        tag("workspace-tasks-panel").assertIsDisplayed()
        val firstLesson = workspaceToday().plusDays(1)
        val extraDay = firstLesson.plusDays(2).dayOfWeek.value
        input("lesson-date", firstLesson.toString())
        tag("lesson-weekly-true").performClick()
        tag("lesson-day-$extraDay").performScrollTo().performClick()
        screenshot("weekly-form", "workspace-form")
        save()
        waitFor("course-saved")
        val event = runBlocking { sources.fixedEvents.listEventsByWorkspace(course.id).single() }
        assertEquals(setOf(firstLesson.dayOfWeek.value, extraDay), event.repeatWeekdays)
        waitFor("overview-event-${event.id}@$firstLesson")
        tag("course-event-${event.id}@$firstLesson").assertDoesNotExist()
        compose.onNodeWithText("近 3 次").assertDoesNotExist()
        screenshot("course-profile")
        stop()
        val reopened = openDesktopDatabase(file)
        try {
            val local = LocalDataSources(reopened)
            val saved = runBlocking { local.tasks.listTasksByWorkspace(course.id).single() }
            assertEquals(task.id, saved.id)
            assertEquals(TaskPriority.HIGH, saved.priority)
            assertEquals(45, saved.estimatedMinutes)
            assertNotNull(saved.deadlineAt)
            assertEquals(event, runBlocking { local.fixedEvents.listEventsByWorkspace(course.id).single() })
            assertTrue(event.isRecurring)
        } finally {
            reopened.close()
        }
    }

    private val semester = """
        recordId,courseName,courseCode,term,teacher,classroom,title,startsAt,endsAt
        a,系统分析与设计,CS301,秋季,林老师,理科楼 A302,需求建模,2026-09-07T08:00:00+08:00,2026-09-07T09:40:00+08:00
        b,系统分析与设计,CS301,秋季,林老师,理科楼 A302,用例分析,2026-09-14T08:00:00+08:00,2026-09-14T09:40:00+08:00
        c,系统分析与设计,CS301,秋季,林老师,理科楼 A302,用例分析,2026-09-14T08:00:00+08:00,2026-09-14T09:40:00+08:00
        d,交互设计,DS201,秋季,周老师,设计楼,交互原型,2026-09-08T14:00:00+08:00,2026-09-08T15:30:00+08:00
        e,数据库原理,CS302,秋季,王老师,主楼,关系模型,2026-09-09T14:00:00+08:00,2026-09-09T15:30:00+08:00
    """.trimIndent()

    @Test fun semesterPreviewCancelSelectAndRetry() {
        timetable.writeText(semester)
        val rows = CourseTimetableCsv.parse(semester)
        runBlocking {
            sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName, details = rows.first().course.details)
            val time = rows.first().draft
            sources.fixedEvents.createEvent(FixedEvent(java.util.UUID.randomUUID().toString(), "实验室例会", time.startsAt, time.endsAt))
        }
        start()
        fun preview() {
            tag("directory-import").performClick()
            tag("import-pick").performClick()
            waitFor("lesson-a")
        }
        preview()
        tag("import-confirm").assertIsNotEnabled()
        tag("lesson-c").assertDoesNotExist()
        screenshot("semester", "import-review")
        tag("import-repeats").performClick()
        tag("lesson-c").assertIsNotEnabled()
        tag("import-back").performClick()
        assertEquals(1, runBlocking { sources.workspaces.listWorkspaces().size })
        preview()
        tag("lesson-a").performClick()
        compose.onNodeWithText("导入 3 次课").assertIsDisplayed()
        tag("lesson-b").performClick()
        tag("lesson-c").assertIsEnabled().assertIsOff()
        compose.onNodeWithText("导入 2 次课").assertIsDisplayed()
        tag("lesson-c").performClick()
        compose.onNodeWithText("导入 3 次课").assertIsDisplayed()
        tag("import-confirm").performClick()
        compose.waitUntil(8000) { compose.onAllNodesWithText("已导入 3 次课").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            val result = sources.reviewCourses(rows)
            assertEquals(3, result.courses.size)
            assertEquals(4, result.events.size)
            // Both rows for the same meeting are duplicates on re-import.
            assertEquals(4, result.check(result.group(rows), emptySet()).count { it.blocked == "重复" })
            val moved = CourseTimetableCsv.parse(semester.replace("用例分析", "课程调整"))
            assertTrue(result.check(result.group(moved), emptySet()).any { it.blocked?.startsWith("来源已变") == true })
        }
        val selectedCourse = runBlocking { sources.workspaces.listWorkspaces().single { it.name == courseName } }
        tag("import-open-${selectedCourse.id}").performClick()
        waitFor("workspace-profile")
        compose.onAllNodesWithText("CS301").onFirst().assertIsDisplayed()
    }

    @Test fun reimportFillsOnlyMissingLocationsWithoutCreatingDuplicateLessons() = runBlocking {
        fun rows(room: String) = TongjiTimetable.parse("""[{"name":"计算机网络","code":"CS101",
            "room":"$room","time":"周三 3-4节 [1-2]"}]""").rows(java.time.LocalDate.parse("2026-09-07"), "秋")
        val original = rows("")
        val first = sources.reviewCourses(original)
        sources.importCourses(first, first.group(original), emptySet(), false)
        val before = sources.fixedEvents.listEvents().sortedBy { it.startsAt }
        sources.saveCandidateLocation(before.first().id, "手动地点")
        val updated = rows("博楼 B111")
        val preview = sources.reviewCourses(updated)
        val groups = preview.group(updated)
        assertTrue(preview.check(groups, emptySet()).single { it.selected }.fillLocation)
        sources.importCourses(preview, groups, emptySet(), false)
        val after = sources.fixedEvents.listEvents().sortedBy { it.startsAt }
        assertEquals(before.map { it.id }, after.map { it.id })
        assertEquals(listOf("手动地点", "博楼 B111"), after.map { it.localNotes.location })
    }

    @Test fun confirmedLocationIsAttachedByEventIdAndDoesNotOverwriteEdits() = runBlocking {
        val event = sources.fixedEvents.createEvent(FixedEvent(java.util.UUID.randomUUID().toString(),
            "课程讨论", 1000L, 2000L, description = "先阅读材料"))
        sources.saveCandidateLocation(event.id, "博楼 B111")
        sources.saveCandidateLocation(event.id, "其他地点")
        val saved = requireNotNull(sources.fixedEvents.findEventById(event.id))
        assertEquals("博楼 B111", saved.localNotes.location)
        assertEquals("先阅读材料", saved.description)
    }

    @Test fun tongjiRequiresReviewBeforeCreatingCoursesAndMeetings() {
        schoolPage = """[
            {"name":"计算机网络","code":"CS101","teacher":"陈老师","room":"博楼 B111","time":"星期三 3-4节 [1-2]"},
            {"name":"操作系统","code":"CS102","teacher":"林老师","room":"博楼 B316","time":"星期一 5-7节 [1-4单]"},
            {"name":"课程设计","time":"另行通知"}
        ]"""
        start()
        tag("directory-import").performClick()
        waitFor("import-tongji")
        screenshot("tongji-sources", "import-review")
        tag("import-tongji").performClick()
        waitFor("tongji-term")
        input("tongji-term", "2026 秋季")
        input("tongji-monday", "2026-09-08")
        tag("tongji-preview").assertIsNotEnabled()
        tag("tongji-use-monday").performClick()
        tag("tongji-monday").assertTextEquals("2026-09-07")
        screenshot("tongji-semester", "import-review")
        tag("tongji-preview").performClick()
        waitFor("import-confirm")
        runBlocking {
            assertTrue(sources.workspaces.listWorkspaces().isEmpty())
            assertTrue(sources.fixedEvents.listEvents().isEmpty())
        }
        screenshot("tongji-review", "import-review")
        tag("import-confirm").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已导入 4 次课").fetchSemanticsNodes().isNotEmpty() }
        runBlocking {
            val courses = sources.workspaces.listWorkspaces()
            assertEquals(setOf("CS101", "CS102"), courses.map { it.details.code }.toSet())
            val meetings = sources.fixedEvents.listEvents()
            assertEquals(4, meetings.size)
            assertEquals(setOf("博楼 B111", "博楼 B316"), meetings.map { it.localNotes.location }.toSet())
            assertTrue(meetings.all { event -> courses.any { it.name == event.title && it.id == event.workspaceId &&
                it.details.classroom == event.localNotes.location } })
            val rows = TongjiTimetable.parse(schoolPage!!).rows(java.time.LocalDate.parse("2026-09-07"), "2026 秋季")
            val state = sources.reviewCourses(rows)
            assertTrue(state.check(state.group(rows), emptySet()).all { it.blocked == "重复" })
        }
    }

    @Test fun editingSemesterKeepsOmissionsAndChangingSourceClearsThem() {
        schoolPage = """[{"name":"操作系统","code":"CS100","time":"周一 1-2节 [1-2]"}]"""
        timetable.writeText(semester)
        start()
        tag("directory-import").performClick()
        tag("import-pick").performClick()
        waitFor("import-source")
        tag("import-source").performClick()
        tag("import-tongji").performClick()
        waitFor("tongji-term")
        input("tongji-term", "秋季")
        input("tongji-monday", "2026-09-07")
        tag("tongji-preview").performClick()
        waitFor("import-confirm")
        fun firstLesson(day: String) = "lesson-" + TongjiTimetable.parse(schoolPage!!)
            .rows(java.time.LocalDate.parse(day), "秋季").first().recordId
        tag(firstLesson("2026-09-07")).performClick()
        tag("import-edit-term").performClick()
        input("tongji-monday", "2026-09-14")
        tag("tongji-preview").performClick()
        waitFor("import-confirm")
        tag(firstLesson("2026-09-14")).assertIsOff()
        compose.onNodeWithText("导入 1 次课").assertIsDisplayed()
        tag("import-source").performClick()
        tag("import-pick").performClick()
        waitFor("lesson-a")
        tag("lesson-a").assertIsOn()
        assertTrue(runBlocking { sources.workspaces.listWorkspaces().isEmpty() })
    }

    @Test fun importedCourseLinksToFirstSelectedLessonAndCorrectCalendar() {
        timetable.writeText(semester)
        start()
        tag("directory-import").performClick()
        tag("import-pick").performClick()
        waitFor("lesson-a")
        tag("lesson-a").performClick()
        tag("import-confirm").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("已导入 3 次课").fetchSemanticsNodes().isNotEmpty() }
        val course = runBlocking { sources.workspaces.listWorkspaces().single { it.name == courseName } }
        tag("import-calendar-${course.id}").performSemanticsAction(SemanticsActions.OnClick) { it() }
        waitFor("schedule-filter-${course.id}")
        tag("schedule-filter-${course.id}").assertIsSelected()
        waitFor("schedule-col-header-2026-09-14")
        tag("schedule-col-header-2026-09-14").assertIsDisplayed()
    }

    @Test fun deletedSourcesRemainDeletedAndAlternativesCanBeSelected() = runBlocking {
        val local = LocalDataSources(database, SpaceContext.account("38c14f52-e1c7-4577-8963-de334f6db5b1", 1))
        val rows = CourseTimetableCsv.parse(semester.replace("c,系统分析与设计,CS301,秋季,林老师,理科楼 A302",
            "c,系统分析与设计,CS301,秋季,林老师,理科楼 B202"))
        val before = local.reviewCourses(rows)
        val groups = before.group(rows)
        assertTrue(before.check(groups, emptySet())[2].blocked!!.contains("改选"))
        val preview = before.check(groups, emptySet())
        val omitted = before.omit(preview[1], preview)
        assertFalse(before.check(groups, omitted)[2].selected)
        assertTrue(before.check(groups, omitted - "c")[2].selected)
        local.importCourses(before, groups, setOf("b", "c", "d", "e"), false)
        val id = local.fixedEvents.listEvents().single().id
        assertTrue(local.fixedEvents.deleteEventById(id))
        val next = local.reviewCourses(rows)
        val matched = next.group(rows)
        assertTrue(next.check(matched, emptySet()).first().blocked!!.contains("已删除"))
        val pending = database.syncDao().outstanding().size
        local.importCourses(next, matched, setOf("b"), false)
        assertEquals(3, local.fixedEvents.listEvents().size)
        assertNull(local.fixedEvents.findEventById(id))
        assertEquals(pending + 5, database.syncDao().outstanding().size)
    }

    @Test fun ambiguousAndArchivedCoursesNeedExplicitSelection() = runBlocking {
        val rows = CourseTimetableCsv.parse(semester)
        val first = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName,
            details = WorkspaceDetails(term = "春季"))
        val second = sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "交互设计",
            details = rows[3].course.details)
        AppGraph(sources).workspaceUseCases!!.archive(second.id)
        val current = sources.reviewCourses(rows)
        val groups = current.group(rows)
        assertNull(groups[0].target)
        assertNull(groups[1].target)
        assertTrue(groups[1].reason.contains("归档"))
        assertEquals("春季", first.details.term)
    }

    @Test fun laterCourseFailureRollsBackBothTablesAndAccountQueue() {
        val local = LocalDataSources(database, SpaceContext.account("38c14f52-e1c7-4577-8963-de334f6db5b1", 1))
        val rows = CourseTimetableCsv.parse(semester)
        runBlocking {
            val before = local.reviewCourses(rows)
            val groups = before.group(rows).toMutableList()
            groups[1] = groups[1].copy(newName = groups.first().newName)
            val result = runCatching { local.importCourses(before, groups, emptySet(), false) }
            assertTrue(result.isFailure)
            assertEquals(before, local.reviewCourses(rows))
            assertTrue(database.syncDao().outstanding().isEmpty())
            local.importCourses(before, before.group(rows), emptySet(), false)
            assertEquals(7, database.syncDao().outstanding().size)
            assertTrue(runCatching { local.importCourses(before, before.group(rows), emptySet(), false) }.isFailure)
            assertEquals(7, database.syncDao().outstanding().size)
        }
    }

    @Test fun courseEntryOpensSchoolReviewAndBackDiscardsTheWholeSemester() {
        val space = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName) }
        schoolPage = """[{"name":"另一门课","time":"周一 1-2节 [1-8]"}]"""
        start()
        tag("workspace-card-${space.id}").performClick()
        tag("course-import").performClick()
        tag("course-tongji").assertIsDisplayed().performClick()
        waitFor("tongji-term")
        tag("import-back").performClick()
        waitFor("workspace-profile")
        runBlocking {
            assertEquals(space.id, sources.workspaces.listWorkspaces().single().id)
            assertTrue(sources.fixedEvents.listEvents().isEmpty())
        }
    }

    @Test fun coursePreviewIsReadOnlyAndOnlySelectedRowsReachTheCalendar() {
        val space = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, courseName) }
        val date = workspaceToday().plusDays(1)
        timetable.writeText("recordId,title,startsAt,endsAt\n" +
            "c1,$courseName,${date}T08:00:00+08:00,${date}T09:40:00+08:00\n" +
            "c2,大学英语,${date}T14:00:00+08:00,${date}T15:40:00+08:00\n" +
            "c3,$courseName,${date.plusDays(7)}T08:00:00+08:00,${date.plusDays(7)}T09:40:00+08:00")
        start()
        tag("workspace-card-${space.id}").performClick()
        tag("course-import").performClick()
        tag("course-csv-file").performClick()
        waitFor("course-csv-row-c1")
        screenshot("course-import", "workspace-form")
        assertTrue(runBlocking { sources.fixedEvents.listEventsByWorkspace(space.id).isEmpty() })
        click("取消")
        assertTrue(runBlocking { sources.fixedEvents.listEventsByWorkspace(space.id).isEmpty() })
        tag("course-import").performClick()
        input("course-csv-text", timetable.readText())
        tag("course-csv-preview").performClick()
        waitFor("course-csv-row-c1")
        save()
        waitFor("course-saved")
        val events = runBlocking { sources.fixedEvents.listEventsByWorkspace(space.id) }
        assertEquals(listOf(courseName, courseName), events.map { it.title })
    }

    @Test fun compactViewportAndDatePickerDoNotTrapAnOpenDraft() {
        start(Modifier.size(740.dp, 460.dp))
        click("新建工作区")
        tag("workspace-kind-PROJECT").performClick()
        input("workspace-name", "小窗口测试")
        input("project-start", "不规范日期")
        tag("project-start-picker").performClick()
        click("返回")
        tag("workspace-editor-save").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("取消").performScrollTo().assertIsDisplayed().performClick()
        click("新建工作区")
        tag("workspace-name").assertTextEquals("")
        click("取消")
        assertTrue(runBlocking { sources.workspaces.listWorkspaces().isEmpty() })
    }

    @Test fun inlineProjectEditorKeepsCourseSelectionReachableInShortSplitView() {
        val course = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "交互设计") }
        val project = runBlocking { sources.workspaces.createWorkspace(WorkspaceKind.PROJECT, "原型验证") }
        start(Modifier.size(1000.dp, 500.dp))
        tag("workspace-card-${project.id}").performClick()
        waitFor("workspace-edit-btn")
        tag("workspace-edit-btn").performClick()
        tag("project-start-picker").performClick()
        compose.onNodeWithText("今天").performScrollTo().assertIsDisplayed()
        screenshot("inline-project-picker")
        compose.onNodeWithText(course.name).performScrollTo().assertIsDisplayed().performClick()
        tag("workspace-editor-save").assertIsDisplayed().performClick()
        waitFor("workspace-linked-course-chip")
        assertEquals(course.id, runBlocking { sources.workspaces.findWorkspaceById(project.id)?.linkedCourseId })
    }

    @Test fun archivedWorkspaceHidesWriteActions() {
        val space = runBlocking {
            sources.workspaces.createWorkspace(WorkspaceKind.COURSE, "归档课程").also {
                sources.workspaces.archiveWorkspace(it.id)
            }
        }
        start()
        tag("workspace-status-ARCHIVED").performClick()
        tag("workspace-card-${space.id}").performClick()
        waitFor("workspace-profile")
        tag("overview-create-task").assertDoesNotExist()
        tag("course-add").assertDoesNotExist()
        tag("course-import").assertDoesNotExist()
        tag("workspace-edit-btn").assertDoesNotExist()
        tag("workspace-restore-btn").assertIsDisplayed()
    }
}
