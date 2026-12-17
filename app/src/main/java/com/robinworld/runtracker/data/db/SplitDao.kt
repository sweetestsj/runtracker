package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.robinworld.runtracker.data.prefs.DistanceUnit
import kotlinx.coroutines.flow.Flow

@Dao
interface SplitDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(splits: List<SplitEntity>): List<Long>

    @Query("SELECT * FROM splits WHERE runId = :runId ORDER BY unitType ASC, splitNumber ASC")
    suspend fun getByRunId(runId: Long): List<SplitEntity>

    @Query(
        "SELECT * FROM splits WHERE runId = :runId AND unitType = :unitType " +
            "ORDER BY splitNumber ASC",
    )
    fun observeByRunIdAndUnit(runId: Long, unitType: DistanceUnit): Flow<List<SplitEntity>>

    @Query("DELETE FROM splits WHERE runId = :runId")
    suspend fun deleteByRunId(runId: Long)

    @Query("SELECT * FROM splits ORDER BY runId ASC, unitType ASC, splitNumber ASC")
    suspend fun getAll(): List<SplitEntity>

    @Query("DELETE FROM splits")
    suspend fun deleteAll()
}
