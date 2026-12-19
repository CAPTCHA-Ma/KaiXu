package com.kaixu.data.datasource.local

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.domain.usecase.scheduling.TimeWindow
import com.kaixu.domain.usecase.scheduling.WeeklyRoutine
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class WeeklyRoutineTest {
    @Test fun v13UpgradeReopenReplaceAndClearAreScopedToOwner() = runTest {
        val dir = Files.createTempDirectory("routine").toFile()
        try {
            val file = dir.resolve("hours.db")
            val schema = File("schemas/com.kaixu.data.datasource.local.database.KaiXuDatabase/13.json")
            val db = Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database").jsonObject
            BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                for (entity in db.getValue("entities").jsonArray.map { it.jsonObject }) {
                    val name = entity.getValue("tableName").jsonPrimitive.content
                    val definitions = listOf(entity) + entity["indices"]?.jsonArray.orEmpty().map { it.jsonObject }
                    for (item in definitions) {
                        conn.execSQL(item.getValue("createSql").jsonPrimitive.content.replace("${'$'}{TABLE_NAME}", name))
                    }
                }
                db.getValue("setupQueries").jsonArray.forEach { conn.execSQL(it.jsonPrimitive.content) }
                conn.execSQL("PRAGMA user_version = 13")
                conn.execSQL("INSERT INTO sync_scope_state VALUES ('previous','revision-123',2)")
            }
            val a = SpaceContext.account("d8381063-7a25-406f-9253-fa3a45d1279c", 1)
            val b = SpaceContext.account("20c1ae67-ef78-4e8d-8199-b8697a08fb07", 2)
            val hours = WeeklyRoutine(List(7) { day ->
                if (day >= 5) emptyList() else listOf(TimeWindow(540, 720), TimeWindow(1200, 1440))
            })
            val other = WeeklyRoutine(hours.days.reversed())
            suspend fun mount(context: SpaceContext, block: suspend LocalDataSources.() -> Unit) {
                val sources = LocalDataSources(openDesktopDatabase(file), context)
                try { sources.block() } finally { sources.close() }
            }
            mount(a) {
                assertNull(weeklyRoutine())
                saveWeeklyRoutine(hours)
            }
            mount(b) {
                assertNull(weeklyRoutine())
                saveWeeklyRoutine(other)
            }
            mount(a) {
                assertEquals(hours, weeklyRoutine())
                saveWeeklyRoutine(other)
                assertEquals(other, weeklyRoutine())
                saveWeeklyRoutine(null)
                assertNull(weeklyRoutine())
            }
            mount(b) { assertEquals(other, weeklyRoutine()) }
            mount(SpaceContext.local(3)) { assertNull(weeklyRoutine()) }
            BundledSQLiteDriver().open(file.absolutePath).use { conn ->
                conn.prepare("SELECT revision FROM sync_scope_state").use {
                    assertTrue(it.step())
                    assertEquals("revision-123", it.getText(0))
                }
                conn.prepare("SELECT COUNT(*) FROM sync_outbox").use {
                    assertTrue(it.step())
                    assertEquals(0L, it.getLong(0))
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
