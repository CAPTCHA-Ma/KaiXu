package com.kaixu.desktop

import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.LocalDataSources
import com.kaixu.data.datasource.local.database.openDesktopDatabase
import com.kaixu.data.datasource.local.sync.SyncResult
import com.kaixu.desktop.sync.DesktopApi
import com.kaixu.domain.model.workspaces.RelationAction
import com.kaixu.domain.model.workspaces.SyncState
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking

/** 仅供本目录的隔离验收脚本运行。凭据走匿名管道，账号库位于本次临时目录。 */
fun main() = runBlocking {
    val port = readln().toInt()
    val api = DesktopApi("http://127.0.0.1:$port/api/v1") { UUID.randomUUID().toString() }
    val user = api.login(readln(), readln())
    val project = readln()
    val file = File("phone-check.db")
    var db = openDesktopDatabase(file)
    var local = LocalDataSources(db, SpaceContext.account(user.account, 1))
    try {
        check(local.sync!!.synchronize(user) == SyncResult.COMPLETE)
        val original = checkNotNull(local.workspaces.findWorkspaceById(project))
        check(original.serverVersion == 2L && original.description == "已确认原稿")
        check(local.workspaces.editWorkspace(original, original.name, "已确认修订稿", RelationAction.KEEP, null))
        val operation = db.syncDao().outstanding().single().operationId
        local.close()
        db = openDesktopDatabase(file)
        local = LocalDataSources(db, SpaceContext.account(user.account, 2))
        check(db.syncDao().outstanding().single().operationId == operation)
        check(local.workspaces.findWorkspaceById(project)?.syncState == SyncState.PENDING)
        println("PENDING")
        check(readln() == "SYNC")
        check(local.sync!!.synchronize(user) == SyncResult.COMPLETE)
        val saved = checkNotNull(local.workspaces.findWorkspaceById(project))
        check(saved.serverVersion == 3L && saved.description == "已确认修订稿")
        check(db.syncDao().outstanding().isEmpty())
        println("CONFIRMED")
    } finally {
        local.close()
        user.logout()
    }
}
