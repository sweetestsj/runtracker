package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackPointDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(point: TrackPointEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(points: List<TrackPointEntity>): List<Long>

    @Query("SELECT * FROM track_points WHERE runId = :runId ORDER BY sequenceIndex ASC")
    suspend fun getByRunId(runId: Long): List<TrackPointEntity>

    @Query("SELECT * FROM track_points WHERE runId = :runId ORDER BY sequenceIndex ASC")
    fun observeByRunId(runId: Long): Flow<List<TrackPointEntity>>

    @Query(
        """
        SELECT tp.* FROM track_points tp
        INNER JOIN runs r ON r.id = tp.runId
        WHERE r.status = 'COMPLETED' AND r.startedAtMs >= :fromMs
        ORDER BY tp.runId ASC, tp.sequenceIndex ASC
        """,
    )
    fun observeCompletedTrackPointsSince(fromMs: Long): Flow<List<TrackPointEntity>>

    @Query("SELECT COUNT(*) FROM track_points WHERE runId = :runId")
    suspend fun countByRunId(runId: Long): Int

    @Query("DELETE FROM track_points WHERE runId = :runId")
    suspend fun deleteByRunId(runId: Long)

    @Query("SELECT * FROM track_points ORDER BY runId ASC, sequenceIndex ASC")
    suspend fun getAll(): List<TrackPointEntity>

    @Query("DELETE FROM track_points")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM track_points")
    fun observeCount(): Flow<Int>
}
