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
            "ORDER BY targetDistanceMeters ASC",
    )
    fun observeCurrentBests(): Flow<List<PersonalRecordEntity>>

    @Query(
        "SELECT * FROM personal_records " +
            "WHERE distanceKey = :distanceKey AND isCurrentBest = 1 LIMIT 1",
    )
    suspend fun getCurrentBest(distanceKey: String): PersonalRecordEntity?

    @Query(
        "SELECT * FROM personal_records WHERE distanceKey = :distanceKey " +
            "ORDER BY durationMs ASC, achievedAtMs ASC",
    )
    fun observeHistoryForDistance(distanceKey: String): Flow<List<PersonalRecordEntity>>

    @Query(
        "SELECT * FROM personal_records WHERE runId = :runId " +
            "ORDER BY targetDistanceMeters ASC",
    )
    suspend fun getByRunId(runId: Long): List<PersonalRecordEntity>

    @Query(
        "UPDATE personal_records SET isCurrentBest = 0 " +
            "WHERE distanceKey = :distanceKey AND isCurrentBest = 1",
    )
    suspend fun clearCurrentBest(distanceKey: String)

    @Query("DELETE FROM personal_records WHERE runId = :runId")
    suspend fun deleteByRunId(runId: Long)
}
