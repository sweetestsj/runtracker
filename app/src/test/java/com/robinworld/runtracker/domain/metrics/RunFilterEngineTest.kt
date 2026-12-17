package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.db.RunType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunFilterEngineTest {

    private val sampleRuns = listOf(
        RunFilterItem(
            id = 1L,
            title = "Morning Easy",
            notes = "Felt relaxed along the river",
            runType = RunType.EASY,
            shoeId = 10L,
            startedAtMs = 1_000L,
            hasPr = false,
        ),
        RunFilterItem(
            id = 2L,
            title = "Track Intervals",
            notes = "Fast 400m repeats on track",
            runType = RunType.INTERVALS,
            shoeId = 20L,
            startedAtMs = 3_000L,
            hasPr = true,
        ),
        RunFilterItem(
            id = 3L,
            title = "Tempo Bridge Loop",
            notes = "Strong negative split finish",
            runType = RunType.TEMPO,
            shoeId = 10L,
            startedAtMs = 2_000L,
            hasPr = true,
        ),
        RunFilterItem(
            id = 4L,
            title = "Evening Recovery",
            notes = "",
            runType = RunType.RECOVERY,
            shoeId = null,
            startedAtMs = 3_000L,
            hasPr = false,
        ),
    )

    @Test
    fun `unfiltered runs sort chronologically by startedAtMs DESC then id DESC`() {
        val result = RunFilterEngine.filterAndSort(sampleRuns, RunFilterCriteria())
        assertEquals(listOf(4L, 2L, 3L, 1L), result.map { it.id })
        assertFalse(RunFilterCriteria().hasActiveFilters)
    }

    @Test
    fun `search query matches title and notes case-insensitively with Locale ROOT and whitespace trim`() {
        val byTitle = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(searchQuery = "  TEMPO "),
        )
        assertEquals(listOf(3L), byTitle.map { it.id })

        val byNotes = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(searchQuery = "RIVER"),
        )
        assertEquals(listOf(1L), byNotes.map { it.id })

        val blankQuery = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(searchQuery = "   "),
        )
        assertEquals(4, blankQuery.size)
        assertFalse(RunFilterCriteria(searchQuery = "   ").hasActiveFilters)
    }

    @Test
    fun `runType shoeId and onlyWithPrs filters compose cleanly`() {
        val typeFiltered = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(runType = RunType.EASY),
        )
        assertEquals(listOf(1L), typeFiltered.map { it.id })

        val shoeFiltered = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(shoeId = 10L),
        )
        assertEquals(listOf(3L, 1L), shoeFiltered.map { it.id })

        val prFiltered = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(onlyWithPrs = true),
        )
        assertEquals(listOf(2L, 3L), prFiltered.map { it.id })

        val combined = RunFilterEngine.filterAndSort(
            sampleRuns,
            RunFilterCriteria(
                searchQuery = "split",
                runType = RunType.TEMPO,
                shoeId = 10L,
                onlyWithPrs = true,
            ),
        )
        assertEquals(listOf(3L), combined.map { it.id })
        assertTrue(RunFilterCriteria(onlyWithPrs = true).hasActiveFilters)
    }

    @Test
    fun `empty input and no-match filter return empty list without throwing`() {
        assertTrue(RunFilterEngine.filterAndSort(emptyList(), RunFilterCriteria("abc")).isEmpty())
        assertTrue(
            RunFilterEngine.filterAndSort(
                sampleRuns,
                RunFilterCriteria(searchQuery = "nonexistent-keyword"),
            ).isEmpty(),
        )
    }
}
