package com.kaixu.data.datasource.local.entity

import androidx.room.*

@Entity(
    tableName = "work_session_milestones",
    primaryKeys = ["session_id", "target_kind", "target_id"],
    indices = [Index("session_id", "sort_order"), Index("task_id", "target_kind", "target_id")],
    foreignKeys = [
        ForeignKey(WorkSessionEntity::class, ["id"], ["session_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(TaskEntity::class, ["id"], ["task_id"], onDelete = ForeignKey.CASCADE),
    ],
)
data class WorkSessionMilestoneEntity(
    @ColumnInfo(name = "session_id") val sessionId: String,
    @ColumnInfo(name = "task_id") val taskId: String,
    @ColumnInfo(name = "target_kind") val targetKind: String,
    @ColumnInfo(name = "target_id") val targetId: String,
    @ColumnInfo(name = "sort_order", defaultValue = "0") val sortOrder: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long = currentTimeMillis(),
)
