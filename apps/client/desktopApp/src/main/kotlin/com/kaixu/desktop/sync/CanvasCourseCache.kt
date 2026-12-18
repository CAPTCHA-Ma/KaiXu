package com.kaixu.desktop.sync

import java.io.File
import java.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal data class CourseLabel(val name: String, val rootId: String? = null)
internal data class CourseRoot(val course: String, val id: String, val name: String, val received: Instant?)
internal fun String.courseLabel() = trim().takeIf { safeIdentifier(it) && safeSelectionText(it) }

/** Account-private picker snapshot. No candidate bodies, credentials, job details or download locations. */
internal class CanvasCourseCache(private val owner: String? = null, private val file: File? = null) {
    private data class Selection(val source: Source, val labels: Map<String, CourseLabel>)
    private val lock = Mutex()
    private var saved: Map<String, Selection>? = null

    private fun read(): Map<String, Selection> {
        if (file == null || !file.exists()) return emptyMap()
        val data = file.readPrivate(LIMIT)
        require(data.value("owner") == owner)
        return data.getValue("sources").jsonArray.associate { raw ->
            val row = raw.jsonObject
            val source = row.source()
            source.checkFeed(SourceType.CANVAS, source.config.account)
            val labels = row.getValue("labels").jsonObject.filterKeys { it in source.config.range }
                .mapValues { (_, value) ->
                    val label = value.jsonObject
                    CourseLabel(requireNotNull(label.value("name")?.courseLabel()), label.value("root"))
                }
            source.id to Selection(source, labels)
        }
    }

    private fun write(next: Map<String, Selection>, current: () -> Boolean) {
        file?.writePrivate(buildJsonObject {
            put("owner", owner)
            putJsonArray("sources") {
                for ((id, selection) in next) addJsonObject {
                    val config = selection.source.config
                    put("id", id)
                    put("sourceType", "CANVAS")
                    put("displayName", config.name)
                    put("externalAccountId", config.account)
                    put("status", "CONNECTED")
                    putJsonObject("scope") { put("courseIds", JsonArray(config.range.map(::JsonPrimitive))) }
                    putJsonObject("labels") {
                        for ((course, label) in selection.labels) putJsonObject(course) {
                            put("name", label.name)
                            label.rootId?.let { put("root", it) }
                        }
                    }
                }
            }
        }, LIMIT, current)
    }

    private suspend fun access(
        current: () -> Boolean, change: (Map<String, Selection>) -> Map<String, Selection> = { it },
    ) = lock.withLock {
        withContext(Dispatchers.IO) {
            val previous = saved ?: runCatching { read() }.getOrDefault(emptyMap())
            ensureActive()
            if (!current()) throw CancellationException()
            val next = change(previous)
            saved = next
            // Storage failure must not discard a valid online response.
            if (previous != next) try {
                write(next) { isActive && current() }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (isActive && current()) file?.delete() }
            next
        }
    }

    suspend fun offline(current: () -> Boolean) = access(current).values.map { it.source }

    suspend fun reconcile(sources: List<Source>, current: () -> Boolean) {
        access(current) { previous ->
            sources.filter { it.config.type == SourceType.CANVAS }.associate { source ->
                val labels = previous[source.id]?.takeIf { it.source.config.account == source.config.account }
                    ?.labels.orEmpty().filterKeys { it in source.config.range }
                source.id to Selection(source, labels)
            }
        }
    }

    suspend fun forget(id: String, current: () -> Boolean) {
        access(current) { it - id }
    }

    suspend fun labels(source: Source, current: () -> Boolean, update: Map<String, CourseLabel> = emptyMap()) =
        access(current) { previous ->
            val selection = previous[source.id]?.takeIf { it.source.config == source.config }
                ?: throw CancellationException()
            if (update.isEmpty()) previous else previous + (source.id to selection.copy(
                labels = selection.labels + update.filterKeys { it in source.config.range }))
        }.getValue(source.id).labels

    private companion object { const val LIMIT = 2 * 1024 * 1024 }
}
