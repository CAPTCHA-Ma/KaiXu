package com.kaixu.desktop.presentation.viewmodel.sources

import com.kaixu.data.datasource.local.sync.SyncProblem
import com.kaixu.desktop.sync.*
import java.io.IOException
import kotlinx.coroutines.CancellationException

/** Discovery lists connected accounts before the workspace has selected any courses. */
internal class FeedSourcePicker(private val repository: SourceRepository) {
    var offline = false
        private set

    suspend fun connected(): List<Source> = repository.guarded {
        require(repository.secureSources)
        offline = false
        try {
            loadSources().also { repository.courseCache.reconcile(it, repository.isCurrent) }
        } catch (error: Exception) {
            if (error !is IOException && (error !is SyncProblem || error.status !in 500..599)) throw error
            offline = true
            repository.courseCache.offline(repository.isCurrent).ifEmpty { throw error }
        }
    }

    private suspend fun loadSources(): List<Source> {
        val result = mutableListOf<Source>()
        val seen = mutableSetOf<String?>()
        var cursor: String? = null
        do {
            check(seen.add(cursor))
            val page = repository.sources(cursor)
            result += page.items.filter { source ->
                !source.hasOtherScope && !source.isTest &&
                    source.config.valid(false, discovering = true) && when (source.config.type) {
                        SourceType.CANVAS -> source.status in setOf("CONNECTED", "ERROR") && source.hasCredential != false
                        SourceType.WECHAT -> source.status == "CONNECTED" && !source.running
                        else -> false
                    }
            }
            cursor = page.next
        } while (cursor != null)
        return result.distinctBy { it.id }
    }

    /** Candidate pages are UUID-ordered. A successful observation also handles A → B → A reuse. */
    private suspend fun roots(source: Source): Map<String, CourseRoot> {
        val observed = source.observation?.candidateIds.orEmpty()
        val newest = compareBy<CourseRoot>({ it.id in observed }, { it.received })
        val selected = mutableMapOf<String, CourseRoot>()
        val seen = mutableSetOf<String?>()
        var cursor: String? = null
        do {
            check(seen.add(cursor) && seen.size <= 500)
            val page = repository.courseRoots(source, cursor)
            require(page.items.size <= 100)
            for (root in page.items.filterNotNull()) {
                val old = selected[root.course]
                if (old == null || newest.compare(root, old) > 0) selected[root.course] = root
            }
            cursor = page.next
        } while (cursor != null && !source.config.range.all { selected[it]?.id in observed })
        return selected
    }

    suspend fun courseNames(source: Source, refresh: Boolean, show: (Map<String, String>) -> Unit) = repository.guarded {
        source.checkFeed(SourceType.CANVAS, source.config.account)
        val cache = repository.courseCache
        val current = repository.isCurrent
        var labels = cache.labels(source, current)
        fun display() = show(labels.mapValues { it.value.name })
        display()
        if (offline) return@guarded
        if (!refresh) {
            val stored = try {
                roots(source)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { emptyMap() }
            // An unchanged root must not undo a more recent explicit /courses refresh.
            val updates = stored.filter { (id, root) -> labels[id]?.rootId != root.id }
                .mapValues { CourseLabel(it.value.name, it.value.id) }
            labels = cache.labels(source, current, updates)
            display()
            if (labels.keys.containsAll(source.config.range) || source.lastErrorCode == "SOURCE_AUTH_FAILED")
                return@guarded
        }
        val live = repository.courses(source).mapNotNull { row ->
            if (row.id !in source.config.range) return@mapNotNull null
            row.name.courseLabel()?.let { row.id to CourseLabel(it, labels[row.id]?.rootId) }
        }.toMap()
        labels = cache.labels(source, current, live)
        display()
    }
}
