package com.kaixu.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "resource_task_link",
    primaryKeys = ["task_id", "resource_id"],
    foreignKeys = [
        ForeignKey(TaskEntity::class, ["id"], ["task_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ResourceEntity::class, ["id"], ["resource_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("resource_id")],
)
data class ResourceTaskLink(
    @ColumnInfo(name = "task_id") val taskId: String,
    @ColumnInfo(name = "resource_id") val resourceId: String,
)
