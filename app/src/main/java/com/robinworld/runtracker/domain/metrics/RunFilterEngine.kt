package com.robinworld.runtracker.domain.metrics

import com.robinworld.runtracker.data.db.RunType
import java.util.Locale

data class RunFilterCriteria(
    val searchQuery: String = "",
    val runType: RunType? = null,
    val shoeId: Long? = null,
    val onlyWithPrs: Boolean = false,
) {
    val hasActiveFilters: Boolean
        get() = searchQuery.isNotBlank() ||
            runType != null ||
            shoeId != null ||
            onlyWithPrs
}

data class RunFilterItem(
    val id: Long,
    val title: String,
    val notes: String,
    val runType: RunType,
    val shoeId: Long?,
    val startedAtMs: Long,
    val hasPr: Boolean = false,
)

object RunFilterEngine {

    fun filterAndSort(
        runs: List<RunFilterItem>,
        criteria: RunFilterCriteria,
    ): List<RunFilterItem> {
        return filterAndSortBy(
            runs = runs,
            criteria = criteria,
            idSelector = { it.id },
            titleSelector = { it.title },
            notesSelector = { it.notes },
            runTypeSelector = { it.runType },
            shoeIdSelector = { it.shoeId },
            startedAtMsSelector = { it.startedAtMs },
            hasPrSelector = { it.hasPr },
        )
    }

    inline fun <T> filterAndSortBy(
        runs: List<T>,
        criteria: RunFilterCriteria,
        crossinline idSelector: (T) -> Long,
        crossinline titleSelector: (T) -> String,
        crossinline notesSelector: (T) -> String,
        crossinline runTypeSelector: (T) -> RunType,
        crossinline shoeIdSelector: (T) -> Long?,
        crossinline startedAtMsSelector: (T) -> Long,
        crossinline hasPrSelector: (T) -> Boolean = { false },
    ): List<T> {
        if (runs.isEmpty()) return emptyList()

        val normalizedQuery = criteria.searchQuery.trim().lowercase(Locale.ROOT)
        val hasQuery = normalizedQuery.isNotEmpty()

        return runs.asSequence()
            .filter { item ->
                if (criteria.runType != null && runTypeSelector(item) != criteria.runType) {
                    return@filter false
                }
                if (criteria.shoeId != null && shoeIdSelector(item) != criteria.shoeId) {
                    return@filter false
                }
                if (criteria.onlyWithPrs && !hasPrSelector(item)) {
                    return@filter false
                }
                if (hasQuery) {
                    val titleMatches = titleSelector(item).lowercase(Locale.ROOT).contains(normalizedQuery)
                    val notesMatches = notesSelector(item).lowercase(Locale.ROOT).contains(normalizedQuery)
                    if (!titleMatches && !notesMatches) {
                        return@filter false
                    }
                }
                true
            }
            .sortedWith(
                compareByDescending<T> { startedAtMsSelector(it) }
                    .thenByDescending { idSelector(it) },
            )
            .toList()
    }
}
