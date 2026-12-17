package com.robinworld.runtracker.data.repository

import com.robinworld.runtracker.data.db.PersonalRecordDao
import com.robinworld.runtracker.data.db.PersonalRecordEntity
import com.robinworld.runtracker.data.db.RunDao
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.ShoeDao
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.db.TrackPointDao
import com.robinworld.runtracker.data.db.TrackPointEntity
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

data class AnalyticsDataBundle(
    val completedRuns: List<RunEntity>,
    val personalRecords: List<PersonalRecordEntity>,
    val trackPointsByRunId: Map<Long, List<TrackPointEntity>>,
)

data class ShoePortfolioBundle(
    val shoes: List<ShoeEntity>,
    val completedRuns: List<RunEntity>,
)

@Singleton
class AnalyticsRepository @Inject constructor(
    private val runDao: RunDao,
    private val personalRecordDao: PersonalRecordDao,
    private val shoeDao: ShoeDao,
    private val trackPointDao: TrackPointDao,
) {
    fun observeCompletedRuns(): Flow<List<RunEntity>> =
        runDao.observeByStatus(RunStatus.COMPLETED)

    fun observeAllPersonalRecords(): Flow<List<PersonalRecordEntity>> =
        personalRecordDao.observeAll()

    fun observeAllShoes(): Flow<List<ShoeEntity>> =
        shoeDao.observeAll()

    fun observeTrainingLoadBundle(trackPointsSinceMs: Long): Flow<AnalyticsDataBundle> {
        val safeSinceMs = trackPointsSinceMs.coerceAtLeast(0L)
        return combine(
            observeCompletedRuns(),
            observeAllPersonalRecords(),
            trackPointDao.observeCompletedTrackPointsSince(safeSinceMs),
        ) { runs, prs, trackPoints ->
            AnalyticsDataBundle(
                completedRuns = runs,
                personalRecords = prs,
                trackPointsByRunId = trackPoints.groupBy { it.runId },
            )
        }
    }

    fun observeShoePortfolioBundle(): Flow<ShoePortfolioBundle> {
        return combine(
            observeAllShoes(),
            observeCompletedRuns(),
        ) { shoes, completedRuns ->
            ShoePortfolioBundle(
                shoes = shoes,
                completedRuns = completedRuns,
            )
        }
    }
}
