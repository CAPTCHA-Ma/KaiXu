package com.kaixu.data.datasource.local.database

import com.kaixu.data.datasource.local.database.migrations.Migration16To17Spec
import com.kaixu.data.datasource.local.dao.WorkSessionMilestoneDao
import com.kaixu.data.datasource.local.entity.WorkSessionMilestoneEntity
import com.kaixu.data.datasource.local.dao.SyncDao
import com.kaixu.data.datasource.local.dao.WeeklyRoutineDao
import com.kaixu.data.datasource.local.entity.RoutineWindowEntity
import com.kaixu.data.datasource.local.entity.PersonalEstimateEntity
import com.kaixu.data.datasource.local.entity.ResourceEventLink
import com.kaixu.data.datasource.local.entity.ResourceTaskLink
import androidx.room.AutoMigration
import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.kaixu.data.datasource.local.dao.TaskDao
import com.kaixu.data.datasource.local.entity.TaskEntity
import com.kaixu.data.datasource.local.entity.FixedEventEntity
import com.kaixu.data.datasource.local.entity.WorkSessionEntity
import com.kaixu.data.datasource.local.dao.FixedEventDao
import com.kaixu.data.datasource.local.dao.WorkSessionDao
import com.kaixu.data.datasource.local.dao.WorkspaceDao
import com.kaixu.data.datasource.local.entity.WorkspaceEntity
import com.kaixu.data.datasource.local.entity.SyncOutboxEntity
import com.kaixu.data.datasource.local.entity.SyncScopeStateEntity
import com.kaixu.data.datasource.local.entity.ResourceEntity
import com.kaixu.data.datasource.local.dao.ResourceDao
import com.kaixu.data.datasource.local.dao.FocusSessionDao
import com.kaixu.data.datasource.local.dao.FocusSegmentDao
import com.kaixu.data.datasource.local.entity.FocusSessionEntity
import com.kaixu.data.datasource.local.entity.FocusSegmentEntity
import com.kaixu.data.datasource.local.database.migrations.Migration4To5Spec

@Database(
    entities = [WorkSessionMilestoneEntity::class, TaskEntity::class, FixedEventEntity::class, WorkSessionEntity::class, WorkspaceEntity::class,
        ResourceEntity::class, ResourceTaskLink::class, ResourceEventLink::class, FocusSessionEntity::class, FocusSegmentEntity::class,
        SyncOutboxEntity::class, SyncScopeStateEntity::class, PersonalEstimateEntity::class, RoutineWindowEntity::class],
    version = 17,
    autoMigrations = [
        AutoMigration(from = 16, to = 17, spec = Migration16To17Spec::class),
        AutoMigration(from = 15, to = 16),
        AutoMigration(from = 14, to = 15),
        AutoMigration(from = 13, to = 14),
        AutoMigration(from = 12, to = 13),
        AutoMigration(from = 11, to = 12),
        AutoMigration(from = 9, to = 10), AutoMigration(from = 10, to = 11),
        AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9),
        AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5, spec = Migration4To5Spec::class), AutoMigration(from = 5, to = 6)],
    exportSchema = true,
)
@ConstructedBy(KaiXuDatabaseConstructor::class)
abstract class KaiXuDatabase : RoomDatabase() {
    abstract fun weeklyRoutineDao(): WeeklyRoutineDao
    abstract fun syncDao(): SyncDao
    abstract fun taskDao(): TaskDao
    abstract fun fixedEventDao(): FixedEventDao
    abstract fun workSessionMilestoneDao(): WorkSessionMilestoneDao
    abstract fun workSessionDao(): WorkSessionDao
    abstract fun workspaceDao(): WorkspaceDao
    abstract fun resourceDao(): ResourceDao
    abstract fun focusSessionDao(): FocusSessionDao
    abstract fun focusSegmentDao(): FocusSegmentDao
}

// actual 由 Room 的 KSP 编译器为各目标生成，无需手写。
@Suppress("KotlinNoActualForExpect")
expect object KaiXuDatabaseConstructor : RoomDatabaseConstructor<KaiXuDatabase> {
    override fun initialize(): KaiXuDatabase
}
