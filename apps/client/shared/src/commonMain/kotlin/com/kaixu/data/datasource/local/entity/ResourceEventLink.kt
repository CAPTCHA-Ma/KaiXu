package com.kaixu.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** 工作区资料引用已有记录。独立事件仅记录受管副本的 UUID 和文件名。 */
@Entity(
    tableName = "resource_event_link",
    primaryKeys = ["event_id", "file_id"],
    foreignKeys = [
        ForeignKey(FixedEventEntity::class, ["id"], ["event_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ResourceEntity::class, ["id"], ["resource_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("resource_id"), Index("file_id")],
)
data class ResourceEventLink(
    @ColumnInfo(name = "event_id") val eventId: String,
    @ColumnInfo(name = "file_id") val fileId: String,
    @ColumnInfo(name = "resource_id") val resourceId: String?,
    @ColumnInfo(name = "private_name") val privateName: String?,
)
