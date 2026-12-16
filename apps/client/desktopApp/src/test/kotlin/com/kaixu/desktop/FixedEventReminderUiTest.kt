package com.kaixu.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.kaixu.app.di.AppGraph
import com.kaixu.core.platform.LocalZone
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.desktop.app.DesktopApp
import com.kaixu.desktop.app.LocalResourceDirectory
import com.kaixu.desktop.presentation.ui.scheduling.LocalReminderClock
import com.kaixu.domain.model.scheduling.FixedEventDraft
import com.kaixu.domain.model.scheduling.FixedEventTarget
import com.kaixu.domain.usecase.scheduling.FixedEventSaveResult
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image
import org.junit.Rule
import org.junit.Test

class FixedEventReminderUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun alertSurvivesRefreshAndOpensTheMovedOccurrenceOnlyOnce() {
        val directory = Files.createTempDirectory("kaixu-alert-ui").toFile()
        val sources = LocalDataSources(openDesktopDatabase(directory.resolve("test.db")))
        val owner = object : LifecycleOwner, ViewModelStoreOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
        }
        val mounted = mutableStateOf(true)
        val graph = AppGraph(sources)
        val clock = EventTestClock(eventTime("2027-01-12T14:20"))
        try {
            runBlocking {
                val zone = LocalZone.of("Asia/Shanghai")
                val events = graph.fixedEventUseCases
                val start = eventTime("2027-01-11T09:00")
                val weekly = FixedEventDraft("示例课程", start, start + 3_600_000L,
                    repeatWeekdays = setOf(1), repeatUntil = "2027-01-25", reminderOffsetMinutes = 15)
                val id = (events.create(weekly, zone = zone) as FixedEventSaveResult.Saved).event.id
                val moved = eventTime("2027-01-12T14:30")
                events.update(FixedEventTarget.Occurrence(id, "2027-01-11"),
                    FixedEventDraft("示例课程 · 调课", moved, moved + 3_600_000L, reminderOffsetMinutes = 10),
                    zone = zone)
            }
            compose.setContent {
                if (mounted.value) CompositionLocalProvider(
                    LocalLifecycleOwner provides owner, LocalViewModelStoreOwner provides owner,
                    LocalResourceDirectory provides directory.resolve("copies"),
                    LocalReminderClock provides clock,
                ) {
                    DesktopApp(graph, localDataSources = sources)
                }
            }
            compose.waitUntil(30_000) { compose.onAllNodesWithTag("event-reminder").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("日程提醒 · 2027-01-12 14:30").assertIsDisplayed()
            compose.runOnIdle { graph.localRevision.notifyChanged() }
            compose.onAllNodesWithTag("event-reminder").assertCountEquals(1)
            val bitmap = compose.onNodeWithTag("event-reminder").captureToImage().asSkiaBitmap()
            val folder = File(System.getenv("KAIXU_SCREENSHOT_DIR") ?: "build/reports/fixed-events")
            folder.mkdirs()
            Image.makeFromBitmap(bitmap).use {
                folder.resolve("fixed-event-reminder.png").writeBytes(requireNotNull(it.encodeToData()).bytes)
            }
            compose.onNodeWithTag("event-reminder-open").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(30_000) { compose.onAllNodesWithTag("record-title").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("record-title").assertTextContains("示例课程 · 调课")
            compose.runOnIdle { graph.localRevision.notifyChanged() }
            compose.onNodeWithTag("event-reminder").assertDoesNotExist()
        } finally {
            compose.runOnUiThread { mounted.value = false }
            compose.waitForIdle()
            compose.runOnUiThread {
                owner.lifecycle.currentState = Lifecycle.State.DESTROYED
                owner.viewModelStore.clear()
            }
            compose.waitForIdle()
            runBlocking { sources.close() }
            directory.deleteRecursively()
        }
    }
}
