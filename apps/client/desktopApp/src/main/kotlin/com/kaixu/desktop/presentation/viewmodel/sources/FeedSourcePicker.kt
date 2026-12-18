package com.kaixu.desktop.presentation.viewmodel.sources

import com.kaixu.desktop.sync.Source
import com.kaixu.desktop.sync.SourceRepository
import com.kaixu.desktop.sync.SourceType

/** Discovery never rewrites the single-group source used by the explicit import path. */
internal class FeedSourcePicker(private val repository: SourceRepository) {
    suspend fun connected(): List<Source> {
        require(repository.secureSources)
        val result = mutableListOf<Source>()
        val seen = mutableSetOf<String?>()
        var cursor: String? = null
        do {
            check(seen.add(cursor))
            val page = repository.sources(cursor)
            result += page.items.filter { source ->
                source.status == "CONNECTED" && !source.hasOtherScope && !source.isTest &&
                    source.config.valid(false) && when (source.config.type) {
                        SourceType.CANVAS -> source.hasCredential != false
                        SourceType.WECHAT -> !source.running
                        else -> false
                    }
            }
            cursor = page.next
        } while (cursor != null)
        return result.distinctBy { it.id }
    }

    suspend fun courseNames(source: Source): Map<String, String> =
        repository.courses(source).filter { it.id in source.config.range }.associate { it.id to it.name }
}
