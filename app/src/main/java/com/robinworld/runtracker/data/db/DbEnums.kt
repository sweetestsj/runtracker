package com.robinworld.runtracker.data.db

import java.util.Locale

enum class RunStatus {
    IN_PROGRESS,
    PAUSED,
    COMPLETED;

    companion object {
        fun fromStorage(raw: String?): RunStatus {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return COMPLETED
            return entries.firstOrNull { it.name == normalized } ?: COMPLETED
        }
    }
}

enum class RunType {
    EASY,
    LONG,
    TEMPO,
    INTERVALS,
    RACE,
    TRAIL,
    RECOVERY;

    companion object {
        fun fromStorage(raw: String?): RunType {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return EASY
            return entries.firstOrNull { it.name == normalized } ?: EASY
        }
    }
}

enum class PersonalRecordDistance(
    val key: String,
    val targetDistanceMeters: Double,
) {
    DIST_400M("400M", 400.0),
    DIST_1K("1K", 1_000.0),
    DIST_1MI("1MI", 1_609.344),
    DIST_5K("5K", 5_000.0),
    DIST_10K("10K", 10_000.0),
    HALF_MARATHON("HALF_MARATHON", 21_097.5),
    MARATHON("MARATHON", 42_195.0);

    companion object {
        fun fromKey(raw: String?): PersonalRecordDistance? {
            val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
            return entries.firstOrNull { it.key == normalized }
        }
    }
}
