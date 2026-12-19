package com.kaixu.data.datasource.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.kaixu.data.datasource.local.entity.RoutineWindowEntity

@Dao
interface WeeklyRoutineDao {
    @Query("SELECT * FROM weekly_routine_windows WHERE owner_id = :owner ORDER BY weekday, start_minute")
    suspend fun list(owner: String): List<RoutineWindowEntity>

    @Query("DELETE FROM weekly_routine_windows WHERE owner_id = :owner")
    suspend fun clear(owner: String)

    @Insert
    suspend fun insert(rows: List<RoutineWindowEntity>)
}
