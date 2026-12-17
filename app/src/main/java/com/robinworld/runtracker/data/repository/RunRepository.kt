package com.robinworld.runtracker.data.repository

import androidx.room.withTransaction
import com.robinworld.runtracker.data.db.PersonalRecordDao
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunDao
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.RunTrackerDatabase
import com.robinworld.runtracker.data.db.SplitDao
import com.robinworld.runtracker.data.db.SplitEntity
import com.robinworld.runtracker.data.db.TrackPointDao
import com.robinworld.runtracker.data.db.TrackPointEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class RunRepository @Inject constructor(
    private val database: RunTrackerDatabase,
    private val runDao: RunDao,
    private val trackPointDao: TrackPointDao,
    private val splitDao: SplitDao,
    private val personalRecordDao: PersonalRecordDao,
) {
    suspend fun insertRun(run: RunEntity): Long = runDao.insert(run)

    suspend fun updateRun(run: RunEntity) = runDao.update(run)

    suspend fun deleteRunById(runId: Long) = runDao.deleteById(runId)

    suspend fun getRunById(runId: Long): RunEntity? = runDao.getById(runId)

    fun observeRunById(runId: Long): Flow<RunEntity?> = runDao.observeById(runId)

    fun observeAllRuns(): Flow<List<RunEntity>> = runDao.observeAll()

    fun observeRunsByStatus(status: RunStatus): Flow<List<RunEntity>> =
        runDao.observeByStatus(status)

    suspend fun getActiveRun(): RunEntity? = runDao.getActiveRun()

    fun observeActiveRun(): Flow<RunEntity?> = runDao.observeActiveRun()

    fun observeCompletedRunsInRange(fromMs: Long, toMs: Long): Flow<List<RunEntity>> =
        runDao.observeCompletedInRange(fromMs, toMs)

    suspend fun getAllCompletedRunsAscending(): List<RunEntity> =
        runDao.getAllCompletedAscending()

    fun observeShoeRunDistanceMeters(shoeId: Long): Flow<Double> =
        runDao.observeShoeRunDistanceMeters(shoeId)

    suspend fun insertTrackPoint(point: TrackPointEntity): Long = trackPointDao.insert(point)

    suspend fun insertTrackPoints(points: List<TrackPointEntity>): List<Long> =
        trackPointDao.insertAll(points)

    suspend fun getTrackPoints(runId: Long): List<TrackPointEntity> =
        trackPointDao.getByRunId(runId)

    fun observeTrackPoints(runId: Long): Flow<List<TrackPointEntity>> =
        trackPointDao.observeByRunId(runId)

    suspend fun countTrackPoints(runId: Long): Int = trackPointDao.countByRunId(runId)

    suspend fun getSplits(runId: Long): List<SplitEntity> = splitDao.getByRunId(runId)

    fun observeSplits(runId: Long, unitType: DistanceUnit): Flow<List<SplitEntity>> =
        splitDao.observeByRunIdAndUnit(runId, unitType)

    suspend fun replaceSplits(runId: Long, splits: List<SplitEntity>) {
        database.withTransaction {
            splitDao.deleteByRunId(runId)
            if (splits.isNotEmpty()) {
                splitDao.insertAll(splits)
            }
        }
    }

    fun observeCurrentBestPrs(): Flow<List<PersonalRecordEntity>> =
        personalRecordDao.observeCurrentBests()

    suspend fun getCurrentBestPr(distanceKey: String): PersonalRecordEntity? =
        personalRecordDao.getCurrentBest(distanceKey)

    fun observePrHistory(distanceKey: String): Flow<List<PersonalRecordEntity>> =
        personalRecordDao.observeHistoryForDistance(distanceKey)

    suspend fun getPrsForRun(runId: Long): List<PersonalRecordEntity> =
        personalRecordDao.getByRunId(runId)

    suspend fun recordPersonalRecord(record: PersonalRecordEntity): Long {
        return database.withTransaction {
            if (record.isCurrentBest) {
                personalRecordDao.clearCurrentBest(record.distanceKey)
            }
            personalRecordDao.insert(record)
        }
    }

    suspend fun saveCompletedRunArtifacts(
        run: RunEntity,
        splits: List<SplitEntity>,
        personalRecords: List<PersonalRecordEntity>,
    ) {
        database.withTransaction {
            runDao.update(run)
            splitDao.deleteByRunId(run.id)
            if (splits.isNotEmpty()) {
                splitDao.insertAll(splits)
            }
            personalRecordDao.deleteByRunId(run.id)
            for (record in personalRecords) {
                if (record.isCurrentBest) {
                    personalRecordDao.clearCurrentBest(record.distanceKey)
                }
                personalRecordDao.insert(record)
            }
        }
    }
}
