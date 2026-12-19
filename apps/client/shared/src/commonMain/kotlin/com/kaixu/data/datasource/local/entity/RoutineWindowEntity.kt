package com.kaixu.data.datasource.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity

@Entity(tableName = "weekly_routine_windows", primaryKeys = ["owner_id", "weekday", "start_minute"])
data class RoutineWindowEntity(
    @ColumnInfo(name = "owner_id") val owner: String,
    val weekday: Int,
    @ColumnInfo(name = "start_minute") val start: Int,
    @ColumnInfo(name = "end_minute") val end: Int,
)
