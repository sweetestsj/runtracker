package com.robinworld.runtracker.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonalRecordDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(record: PersonalRecordEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(records: List<PersonalRecordEntity>): List<Long>

    @Query(
        "SELECT * FROM personal_records WHERE isCurrentBest = 1 " +
            "ORDER BY targetDistanceMeters ASC, id ASC",
    )
    fun observeCurrentBests(): Flow<List<PersonalRecordEntity>>

    @Query(
        "SELECT * FROM personal_records " +
            "ORDER BY targetDistanceMeters ASC, achievedAtMs ASC, id ASC",
    )
    fun observeAll(): Flow<List<PersonalRecordEntity>>

    @Query(
        "SELECT * FROM personal_records " +
            "WHERE distanceKey = :distanceKey AND isCurrentBest = 1 " +
            "ORDER BY durationMs ASC, achievedAtMs ASC, id ASC LIMIT 1",
    )
    suspend fun getCurrentBest(distanceKey: String): PersonalRecordEntity?

    @Query(
        "SELECT * FROM personal_records WHERE distanceKey = :distanceKey " +
            "ORDER BY durationMs ASC, achievedAtMs ASC, id ASC LIMIT 1",
    )
    suspend fun getFastestForDistance(distanceKey: String): PersonalRecordEntity?

    @Query(
        "SELECT * FROM personal_records WHERE distanceKey = :distanceKey " +
            "ORDER BY durationMs ASC, achievedAtMs ASC, id ASC",
    )
    fun observeHistoryForDistance(distanceKey: String): Flow<List<PersonalRecordEntity>>

    @Query(
        "SELECT * FROM personal_records WHERE runId = :runId " +
            "ORDER BY targetDistanceMeters ASC, id ASC",
    )
    suspend fun getByRunId(runId: Long): List<PersonalRecordEntity>

    @Query(
        "SELECT * FROM personal_records WHERE runId = :runId " +
            "ORDER BY targetDistanceMeters ASC, id ASC",
    )
    fun observeByRunId(runId: Long): Flow<List<PersonalRecordEntity>>

    @Query("SELECT DISTINCT distanceKey FROM personal_records WHERE runId = :runId")
    suspend fun getDistanceKeysForRun(runId: Long): List<String>

    @Query(
        "UPDATE personal_records SET isCurrentBest = 0 " +
            "WHERE distanceKey = :distanceKey AND isCurrentBest = 1",
    )
    suspend fun clearCurrentBest(distanceKey: String)

    @Query(
        "UPDATE personal_records SET isCurrentBest = 0 " +
            "WHERE distanceKey = :distanceKey AND isCurrentBest = 1 AND id != :keepId",
    )
    suspend fun clearCurrentBestExcept(distanceKey: String, keepId: Long)

    @Query("UPDATE personal_records SET isCurrentBest = 1 WHERE id = :recordId")
    suspend fun markAsCurrentBest(recordId: Long)

    @Query("DELETE FROM personal_records WHERE runId = :runId")
    suspend fun deleteByRunId(runId: Long)

    @Query("SELECT * FROM personal_records ORDER BY id ASC")
    suspend fun getAll(): List<PersonalRecordEntity>

    @Query("DELETE FROM personal_records")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM personal_records")
    fun observeCount(): Flow<Int>
}
