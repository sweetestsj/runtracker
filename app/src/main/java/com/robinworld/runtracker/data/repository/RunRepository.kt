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

    suspend fun deleteRunById(runId: Long) {
        if (runId <= 0L) return
        database.withTransaction {
            val affectedDistanceKeys = personalRecordDao.getDistanceKeysForRun(runId)
            runDao.deleteById(runId)
            for (distanceKey in affectedDistanceKeys) {
                recomputeBestForDistance(distanceKey)
            }
        }
    }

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

    suspend fun flushActiveRunBatch(
        run: RunEntity,
        trackPoints: List<TrackPointEntity>,
    ) {
        require(run.id > 0L) { "run.id must be positive" }
        val normalizedPoints = if (trackPoints.isEmpty()) {
            emptyList()
        } else {
            trackPoints.map { it.copy(runId = run.id) }
        }
        database.withTransaction {
            if (normalizedPoints.isNotEmpty()) {
                trackPointDao.insertAll(normalizedPoints)
            }
            runDao.update(run)
        }
    }

    suspend fun getTrackPoints(runId: Long): List<TrackPointEntity> =
        trackPointDao.getByRunId(runId)

    fun observeTrackPoints(runId: Long): Flow<List<TrackPointEntity>> =
        trackPointDao.observeByRunId(runId)

    suspend fun countTrackPoints(runId: Long): Int = trackPointDao.countByRunId(runId)

    suspend fun getSplits(runId: Long): List<SplitEntity> = splitDao.getByRunId(runId)

    fun observeSplits(runId: Long, unitType: DistanceUnit): Flow<List<SplitEntity>> =
        splitDao.observeByRunIdAndUnit(runId, unitType)

    suspend fun replaceSplits(runId: Long, splits: List<SplitEntity>) {
        require(runId > 0L) { "runId must be positive" }
        val normalizedSplits = splits.map { it.copy(runId = runId) }
        database.withTransaction {
            splitDao.deleteByRunId(runId)
            if (normalizedSplits.isNotEmpty()) {
                splitDao.insertAll(normalizedSplits)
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

    fun observePrsForRun(runId: Long): Flow<List<PersonalRecordEntity>> =
        personalRecordDao.observeByRunId(runId)

    suspend fun recordPersonalRecord(record: PersonalRecordEntity): Long {
        require(record.runId > 0L) { "record.runId must be positive" }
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
        require(run.id > 0L) { "run.id must be positive" }
        val normalizedSplits = splits.map { it.copy(runId = run.id) }
        val normalizedRecords = personalRecords.map { it.copy(runId = run.id) }
        database.withTransaction {
            runDao.update(run)
            splitDao.deleteByRunId(run.id)
            if (normalizedSplits.isNotEmpty()) {
                splitDao.insertAll(normalizedSplits)
            }
            val previousKeys = personalRecordDao.getDistanceKeysForRun(run.id)
            personalRecordDao.deleteByRunId(run.id)
            if (normalizedRecords.isNotEmpty()) {
                personalRecordDao.insertAll(normalizedRecords)
            }
            val affectedKeys = (previousKeys + normalizedRecords.map { it.distanceKey }).distinct()
            for (distanceKey in affectedKeys) {
                recomputeBestForDistance(distanceKey)
            }
        }
    }

    private suspend fun recomputeBestForDistance(distanceKey: String) {
        val fastest = personalRecordDao.getFastestForDistance(distanceKey) ?: return
        if (!fastest.isCurrentBest) {
            personalRecordDao.clearCurrentBest(distanceKey)
            personalRecordDao.markAsCurrentBest(fastest.id)
        } else {
            personalRecordDao.clearCurrentBestExcept(distanceKey, fastest.id)
        }
    }
}
