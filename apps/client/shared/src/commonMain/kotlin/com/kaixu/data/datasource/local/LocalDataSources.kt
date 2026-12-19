package com.kaixu.data.datasource.local

import com.kaixu.data.datasource.local.sync.*
import androidx.room.immediateTransaction
import androidx.room.useWriterConnection
import com.kaixu.core.session.SpaceContext
import com.kaixu.data.datasource.local.entity.LOCAL_ACTOR_ID
import com.kaixu.data.datasource.TaskDataSource
import com.kaixu.data.datasource.FixedEventDataSource
import com.kaixu.data.datasource.WorkSessionDataSource
import com.kaixu.data.datasource.WorkspaceDataSource
import com.kaixu.data.datasource.ResourceDataSource
import com.kaixu.data.datasource.FocusDataSource
import com.kaixu.data.datasource.local.database.KaiXuDatabase
import com.kaixu.domain.repository.LocalTransaction
import com.kaixu.data.datasource.local.entity.RoutineWindowEntity
import com.kaixu.domain.usecase.scheduling.TimeWindow
import com.kaixu.domain.usecase.scheduling.WeeklyRoutine

/** 本地数据源共享数据库；实例的打开和关闭由宿主管理。 */
class LocalDataSources(
    private val database: KaiXuDatabase,
    val context: SpaceContext = SpaceContext.local(0),
) {
    private val access = SpaceAccess()
    val actorId = context.accountId ?: LOCAL_ACTOR_ID
    val sync = context.accountId?.let { AccountSync(this, database) }
    suspend fun deletedEventIds(): Set<String> = access.write {
        database.fixedEventDao().deletedIds(actorId).toSet()
    }
    val workspaces: WorkspaceDataSource = RoomWorkspaceDataSource(database.workspaceDao(), actorId, access).let { source ->
        sync?.let { AccountWorkspaces(this, database, it, source) } ?: source
    }
    val tasks: TaskDataSource = RoomTaskDataSource(database.taskDao(), access, actorId).let { source ->
        PersonalEstimates(this, database, sync?.let { AccountTasks(this, database, it, source) } ?: source)
    }
    val resources: ResourceDataSource = RoomResourceDataSource(database.resourceDao(), access).let { source ->
        sync?.let { AccountResources(this, database, it, source) } ?: source
    }
    val fixedEvents: FixedEventDataSource = RoomFixedEventDataSource(database.fixedEventDao(), access).let { source ->
        sync?.let { AccountEvents(this, database, it, source) } ?: source
    }
    val workSessions: WorkSessionDataSource = RoomWorkSessionDataSource(database.workSessionDao(), access).let { source ->
        sync?.let { AccountSessions(this, database, it, source) } ?: source
    }
    val focus: FocusDataSource = RoomFocusDataSource(database.focusSessionDao(), database.focusSegmentDao(), access)

    val transaction: LocalTransaction = object : LocalTransaction {
        override suspend fun <T> run(block: suspend () -> T): T = writeTransaction(block)
    }

    suspend fun <T> writeTransaction(block: suspend () -> T): T = access.write {
        database.useWriterConnection { it.immediateTransaction { block() } }
    }

    /** 副本移动与引用检查共用写锁，失败时回滚软删除。 */
    suspend fun deleteLocalFile(id: String, revision: Long, name: String, stage: () -> Unit) = writeTransaction {
        check(context.accountId == null)
        database.resourceDao().deleteResource(id, revision, name)
        stage()
    }

    suspend fun isLocalFileDeleted(id: String): Boolean? = access.read {
        check(context.accountId == null)
        database.resourceDao().fileDeleted(id)
    }

    /** Device-local preference, scoped to the mounted owner. No rows means no saved routine. */
    suspend fun weeklyRoutine(): WeeklyRoutine? = access.read {
        val rows = database.weeklyRoutineDao().list(actorId)
        if (rows.isEmpty()) return@read null
        check(rows.all { it.weekday in 1..7 })
        WeeklyRoutine((1..7).map { day ->
            rows.filter { it.weekday == day }.map { TimeWindow(it.start, it.end) }
        })
    }

    suspend fun saveWeeklyRoutine(routine: WeeklyRoutine?) = writeTransaction {
        val dao = database.weeklyRoutineDao()
        dao.clear(actorId)
        if (routine != null) dao.insert(routine.days.flatMapIndexed { index, windows ->
            windows.map { RoutineWindowEntity(actorId, index + 1, it.from, it.until) }
        })
    }

    fun invalidate() = access.invalidate()

    suspend fun close() {
        invalidate()
        access.awaitIdle()
        sync?.clearResourceAccess()
        database.close()
    }
}
