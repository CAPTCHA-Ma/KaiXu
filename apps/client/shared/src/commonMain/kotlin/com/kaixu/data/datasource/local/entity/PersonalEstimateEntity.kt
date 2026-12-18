package com.kaixu.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import com.kaixu.domain.model.tasks.PersonalEstimate

@Entity(tableName = "personal_estimates", primaryKeys = ["owner_id", "task_id"])
data class PersonalEstimateEntity(
    @ColumnInfo(name = "owner_id") val owner: String,
    @ColumnInfo(name = "task_id") val taskId: String,
    val minutes: Int?,
    val revision: Long,
    val state: SyncState,
    val version: Long? = null,
    val remoteMinutes: Int? = null,
    val remoteVersion: Long? = null,
) {
    fun view() = PersonalEstimate(minutes, revision, state, remoteMinutes, remoteVersion)
}
