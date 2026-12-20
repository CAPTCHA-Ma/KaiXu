package com.kaixu.android.data

import com.kaixu.app.di.AppGraph
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.sync.SyncRemote
import java.net.URLEncoder
import kotlinx.serialization.json.*

internal class AccountOverview(val sources: LocalDataSources) {
    val graph = AppGraph(sources)
}

/** 与桌面共用 Room 快照合并逻辑，鉴权和令牌轮换由当前登录会话负责。 */
internal class AndroidSyncRemote(private val api: AccountApi) : SyncRemote {
    override suspend fun verify() = api.call("/me").text("id").also {
        if (it == api.user) api.rememberVerified()
    }

    override suspend fun scopes(known: List<String>) = api.call("/sync/scopes", buildJsonObject {
        put("knownScopeKeys", JsonArray(known.map(::JsonPrimitive)))
    })

    override suspend fun pull(key: String, revision: String, limit: Int, cursor: String?): JsonObject {
        fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
        val query = "scopeKey=${encode(key)}&revision=$revision&limit=$limit&includeRecurring=true" +
            (cursor?.let { "&cursor=${encode(it)}" } ?: "")
        return api.call("/sync/pull?$query")
    }

    override suspend fun receipt(operationId: String) = api.call("/sync/operations/$operationId")
    override suspend fun workspace(id: String) = api.call("/workspaces/$id")
    override suspend fun push(operations: List<JsonObject>) = api.call("/sync/push", buildJsonObject {
        put("operations", JsonArray(operations))
    })
}
