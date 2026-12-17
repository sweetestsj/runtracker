package com.robinworld.runtracker.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DbEnumsTest {

    @Test
    fun `RunStatus fromStorage fails closed without throwing`() {
        assertEquals(RunStatus.IN_PROGRESS, RunStatus.fromStorage("IN_PROGRESS"))
        assertEquals(RunStatus.PAUSED, RunStatus.fromStorage(" paused "))
        assertEquals(RunStatus.COMPLETED, RunStatus.fromStorage("COMPLETED"))
        assertEquals(RunStatus.COMPLETED, RunStatus.fromStorage("CORRUPT_STATUS"))
        assertEquals(RunStatus.COMPLETED, RunStatus.fromStorage(null))
    }

    @Test
    fun `RunType fromStorage fails closed without throwing`() {
        assertEquals(RunType.TEMPO, RunType.fromStorage("tempo"))
        assertEquals(RunType.RACE, RunType.fromStorage(" RACE "))
        assertEquals(RunType.EASY, RunType.fromStorage("UNKNOWN"))
        assertEquals(RunType.EASY, RunType.fromStorage(null))
    }

    @Test
    fun `PersonalRecordDistance exposes canonical keys and meters`() {
        assertEquals(7, PersonalRecordDistance.entries.size)
        assertEquals(400.0, PersonalRecordDistance.DIST_400M.targetDistanceMeters, 0.0)
        assertEquals(1_000.0, PersonalRecordDistance.DIST_1K.targetDistanceMeters, 0.0)
        assertEquals(1_609.344, PersonalRecordDistance.DIST_1MI.targetDistanceMeters, 0.0)
        assertEquals(5_000.0, PersonalRecordDistance.DIST_5K.targetDistanceMeters, 0.0)
        assertEquals(10_000.0, PersonalRecordDistance.DIST_10K.targetDistanceMeters, 0.0)
        assertEquals(21_097.5, PersonalRecordDistance.HALF_MARATHON.targetDistanceMeters, 0.0)
        assertEquals(42_195.0, PersonalRecordDistance.MARATHON.targetDistanceMeters, 0.0)

        assertEquals(PersonalRecordDistance.DIST_5K, PersonalRecordDistance.fromKey(" 5k "))
        assertNull(PersonalRecordDistance.fromKey("100M"))
        assertNull(PersonalRecordDistance.fromKey(null))
    }

    @Test
    fun `DB enum parsers use Locale ROOT under Turkish locale`() {
        val previousLocale = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
        try {
            assertEquals(RunStatus.IN_PROGRESS, RunStatus.fromStorage("in_progress"))
            assertEquals(RunType.INTERVALS, RunType.fromStorage("intervals"))
            assertEquals(PersonalRecordDistance.DIST_1MI, PersonalRecordDistance.fromKey("1mi"))
        } finally {
            java.util.Locale.setDefault(previousLocale)
        }
    }
}
