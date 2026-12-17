package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(run: RunEntity): Long

    @Update
    suspend fun update(run: RunEntity)

    @Delete
    suspend fun delete(run: RunEntity)

    @Query("DELETE FROM runs WHERE id = :runId")
    suspend fun deleteById(runId: Long)

    @Query("SELECT * FROM runs WHERE id = :runId")
    suspend fun getById(runId: Long): RunEntity?

    @Query("SELECT * FROM runs WHERE id = :runId")
    fun observeById(runId: Long): Flow<RunEntity?>

    @Query("SELECT * FROM runs ORDER BY startedAtMs DESC, id DESC")
    fun observeAll(): Flow<List<RunEntity>>

    @Query("SELECT * FROM runs WHERE status = :status ORDER BY startedAtMs DESC, id DESC")
    fun observeByStatus(status: RunStatus): Flow<List<RunEntity>>

    @Query(
        "SELECT * FROM runs WHERE status IN ('IN_PROGRESS', 'PAUSED') " +
            "ORDER BY startedAtMs DESC, id DESC LIMIT 1",
    )
    suspend fun getActiveRun(): RunEntity?

    @Query(
        "SELECT * FROM runs WHERE status IN ('IN_PROGRESS', 'PAUSED') " +
            "ORDER BY startedAtMs DESC, id DESC LIMIT 1",
    )
    fun observeActiveRun(): Flow<RunEntity?>

    @Query(
        "SELECT * FROM runs WHERE status = 'COMPLETED' " +
            "AND startedAtMs >= :fromMs AND startedAtMs <= :toMs " +
            "ORDER BY startedAtMs DESC, id DESC",
    )
    fun observeCompletedInRange(fromMs: Long, toMs: Long): Flow<List<RunEntity>>

    @Query("SELECT * FROM runs WHERE status = 'COMPLETED' ORDER BY startedAtMs ASC, id ASC")
    suspend fun getAllCompletedAscending(): List<RunEntity>

    @Query(
        "SELECT COALESCE(SUM(distanceMeters), 0.0) FROM runs " +
            "WHERE status = 'COMPLETED' AND shoeId = :shoeId",
    )
    fun observeShoeRunDistanceMeters(shoeId: Long): Flow<Double>

    @Query("SELECT * FROM runs ORDER BY id ASC")
    suspend fun getAll(): List<RunEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAll(runs: List<RunEntity>): List<Long>

    @Query("DELETE FROM runs")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM runs")
    fun observeCount(): Flow<Int>
}
