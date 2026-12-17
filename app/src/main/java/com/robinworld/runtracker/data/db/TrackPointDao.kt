package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackPointDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(point: TrackPointEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(points: List<TrackPointEntity>): List<Long>

    @Query("SELECT * FROM track_points WHERE runId = :runId ORDER BY sequenceIndex ASC")
    suspend fun getByRunId(runId: Long): List<TrackPointEntity>

    @Query("SELECT * FROM track_points WHERE runId = :runId ORDER BY sequenceIndex ASC")
    fun observeByRunId(runId: Long): Flow<List<TrackPointEntity>>

    @Query("SELECT COUNT(*) FROM track_points WHERE runId = :runId")
    suspend fun countByRunId(runId: Long): Int

    @Query("DELETE FROM track_points WHERE runId = :runId")
    suspend fun deleteByRunId(runId: Long)
}
