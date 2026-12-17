package com.robinworld.runtracker.domain.gear

import kotlin.math.roundToInt

enum class ShoeWearWarning {
    NONE,
    APPROACHING_RETIREMENT,
    RETIRE_RECOMMENDED,
}

data class ShoeInput(
    val id: Long,
    val name: String,
    val brand: String = "",
    val initialDistanceMeters: Double = 0.0,
    val maxDistanceMeters: Double = 650_000.0,
    val isDefault: Boolean = false,
    val isRetired: Boolean = false,
    val createdAtMs: Long = 0L,
)

data class ShoeRunInput(
    val id: Long,
    val shoeId: Long?,
    val isCompleted: Boolean,
    val distanceMeters: Double,
)

data class ShoeStats(
    val shoe: ShoeInput,
    val loggedRunDistanceMeters: Double,
    val loggedRunCount: Int,
    val totalDistanceMeters: Double,
    val maxDistanceMeters: Double,
    val wearProgressFraction: Float,
    val wearPercent: Int,
    val warningLevel: ShoeWearWarning,
)

data class ShoePortfolio(
    val activeShoes: List<ShoeStats>,
    val retiredShoes: List<ShoeStats>,
)

object ShoeStatsCalculator {
    const val APPROACHING_RETIREMENT_RATIO = 0.80
    const val RETIRE_RECOMMENDED_RATIO = 1.00

    fun computePortfolio(
        shoes: List<ShoeInput>,
        runs: List<ShoeRunInput>,
    ): ShoePortfolio {
        if (shoes.isEmpty()) {
            return ShoePortfolio(activeShoes = emptyList(), retiredShoes = emptyList())
        }

        val distanceByShoe = HashMap<Long, Double>()
        val countByShoe = HashMap<Long, Int>()

        for (run in runs) {
            if (!run.isCompleted) continue
            val shoeId = run.shoeId ?: continue
            if (!run.distanceMeters.isFinite() || run.distanceMeters <= 0.0) continue
            distanceByShoe[shoeId] = (distanceByShoe[shoeId] ?: 0.0) + run.distanceMeters
            countByShoe[shoeId] = (countByShoe[shoeId] ?: 0) + 1
        }

        val active = ArrayList<ShoeStats>()
        val retired = ArrayList<ShoeStats>()

        for (shoe in shoes) {
            val safeInitial = if (shoe.initialDistanceMeters.isFinite() && shoe.initialDistanceMeters >= 0.0) {
                shoe.initialDistanceMeters
            } else {
                0.0
            }
            val loggedDist = distanceByShoe[shoe.id] ?: 0.0
            val loggedCount = countByShoe[shoe.id] ?: 0
            val totalDist = safeInitial + loggedDist
            val safeMax = if (shoe.maxDistanceMeters.isFinite() && shoe.maxDistanceMeters > 0.0) {
                shoe.maxDistanceMeters
            } else {
                0.0
            }

            val ratio = if (safeMax > 0.0) totalDist / safeMax else 0.0
            val fraction = if (safeMax > 0.0 && ratio.isFinite()) {
                ratio.toFloat().coerceIn(0f, 1f)
            } else {
                0f
            }
            val percent = if (safeMax > 0.0 && ratio.isFinite()) {
                (ratio * 100.0).roundToInt().coerceAtLeast(0)
            } else {
                0
            }
            val warning = when {
                safeMax <= 0.0 || !ratio.isFinite() -> ShoeWearWarning.NONE
                ratio >= RETIRE_RECOMMENDED_RATIO -> ShoeWearWarning.RETIRE_RECOMMENDED
                ratio >= APPROACHING_RETIREMENT_RATIO -> ShoeWearWarning.APPROACHING_RETIREMENT
                else -> ShoeWearWarning.NONE
            }

            val stats = ShoeStats(
                shoe = shoe,
                loggedRunDistanceMeters = loggedDist,
                loggedRunCount = loggedCount,
                totalDistanceMeters = totalDist,
                maxDistanceMeters = safeMax,
                wearProgressFraction = fraction,
                wearPercent = percent,
                warningLevel = warning,
            )

            if (shoe.isRetired) {
                retired.add(stats)
            } else {
                active.add(stats)
            }
        }

        active.sortWith(
            compareByDescending<ShoeStats> { it.shoe.isDefault }
                .thenByDescending { it.shoe.createdAtMs }
                .thenByDescending { it.shoe.id },
        )
        retired.sortWith(
            compareByDescending<ShoeStats> { it.shoe.createdAtMs }
                .thenByDescending { it.shoe.id },
        )

        return ShoePortfolio(
            activeShoes = active,
            retiredShoes = retired,
        )
    }
}
