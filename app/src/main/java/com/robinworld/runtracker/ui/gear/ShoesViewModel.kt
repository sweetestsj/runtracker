package com.robinworld.runtracker.ui.gear

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.robinworld.runtracker.data.db.RunEntity
import com.robinworld.runtracker.data.db.RunStatus
import com.robinworld.runtracker.data.db.ShoeEntity
import com.robinworld.runtracker.data.prefs.DistanceUnit
import com.robinworld.runtracker.data.prefs.UserSettingsLoadState
import com.robinworld.runtracker.data.prefs.UserSettingsRepository
import com.robinworld.runtracker.data.repository.AnalyticsRepository
import com.robinworld.runtracker.data.repository.ShoeRepository
import com.robinworld.runtracker.domain.gear.ShoeInput
import com.robinworld.runtracker.domain.gear.ShoeRunInput
import com.robinworld.runtracker.domain.gear.ShoeStats
import com.robinworld.runtracker.domain.gear.ShoeStatsCalculator
import com.robinworld.runtracker.domain.gps.GeoMath
import com.robinworld.runtracker.service.Clock
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ShoesUiState(
    val settingsState: UserSettingsLoadState = UserSettingsLoadState.Loading,
    val activeShoes: List<ShoeStats> = emptyList(),
    val retiredShoes: List<ShoeStats> = emptyList(),
    val selectedShoeForRuns: ShoeStats? = null,
    val runsForSelectedShoe: List<RunEntity> = emptyList(),
    val isMutating: Boolean = false,
    val errorMessage: String? = null,
) {
    val activeUnit: DistanceUnit?
        get() = (settingsState as? UserSettingsLoadState.Ready)?.settings?.distanceUnit
}

data class AddShoeValidationResult(
    val nameError: String? = null,
    val initialDistanceError: String? = null,
    val maxDistanceError: String? = null,
    val cleanName: String = "",
    val cleanBrand: String = "",
    val initialMeters: Double = 0.0,
    val maxMeters: Double = ShoeEntity.DEFAULT_MAX_DISTANCE_METERS,
) {
    val isValid: Boolean
        get() = nameError == null && initialDistanceError == null && maxDistanceError == null
}

object AddShoeValidator {
    const val MAX_INPUT_DISTANCE = 50_000.0

    fun defaultMaxDistanceInput(unit: DistanceUnit): String = when (unit) {
        DistanceUnit.KM -> "650"
        DistanceUnit.MILE -> "400"
    }

    fun validate(
        name: String,
        brand: String,
        initialDistanceRaw: String,
        maxDistanceRaw: String,
        unit: DistanceUnit,
    ): AddShoeValidationResult {
        val cleanName = name.trim()
        val cleanBrand = brand.trim()
        val nameErr = if (cleanName.isEmpty()) "Shoe name is required" else null

        val initialTrimmed = initialDistanceRaw.trim().ifEmpty { "0" }
        val initialParsed = initialTrimmed.toDoubleOrNull()
        val initialErr = if (
            initialParsed == null ||
            !initialParsed.isFinite() ||
            initialParsed < 0.0 ||
            initialParsed > MAX_INPUT_DISTANCE
        ) {
            "Enter a number >= 0"
        } else {
            null
        }

        val maxTrimmed = maxDistanceRaw.trim()
        val maxParsed = maxTrimmed.toDoubleOrNull()
        val maxErr = if (
            maxParsed == null ||
            !maxParsed.isFinite() ||
            maxParsed <= 0.0 ||
            maxParsed > MAX_INPUT_DISTANCE
        ) {
            "Enter a number > 0"
        } else {
            null
        }

        val factor = when (unit) {
            DistanceUnit.KM -> GeoMath.METERS_PER_KM
            DistanceUnit.MILE -> GeoMath.METERS_PER_MILE
        }

        val rawInitialMeters = if (initialErr == null && initialParsed != null) {
            initialParsed * factor
        } else {
            0.0
        }
        val normalizedInitialMeters = if (rawInitialMeters == 0.0) 0.0 else rawInitialMeters

        return AddShoeValidationResult(
            nameError = nameErr,
            initialDistanceError = initialErr,
            maxDistanceError = maxErr,
            cleanName = cleanName,
            cleanBrand = cleanBrand,
            initialMeters = normalizedInitialMeters,
            maxMeters = if (maxErr == null && maxParsed != null) maxParsed * factor else ShoeEntity.DEFAULT_MAX_DISTANCE_METERS,
        )
    }
}

@HiltViewModel
class ShoesViewModel @Inject constructor(
    analyticsRepository: AnalyticsRepository,
    private val shoeRepository: ShoeRepository,
    userSettingsRepository: UserSettingsRepository,
    private val clock: Clock,
) : ViewModel() {

    private val mutationMutex = Mutex()
    private val addInFlight = AtomicBoolean(false)
    private val selectedShoeIdState = MutableStateFlow<Long?>(null)
    private val isMutatingState = MutableStateFlow(false)
    private val errorMessageState = MutableStateFlow<String?>(null)

    val uiState: StateFlow<ShoesUiState> = combine(
        analyticsRepository.observeShoePortfolioBundle(),
        userSettingsRepository.settingsState,
        selectedShoeIdState,
        isMutatingState,
        errorMessageState,
    ) { bundle, settingsState, selectedShoeId, isMutating, errorMessage ->
        val shoeInputs = bundle.shoes.map { shoe ->
            ShoeInput(
                id = shoe.id,
                name = shoe.name,
                brand = shoe.brand,
                initialDistanceMeters = shoe.initialDistanceMeters,
                maxDistanceMeters = shoe.maxDistanceMeters,
                isDefault = shoe.isDefault,
                isRetired = shoe.isRetired,
                createdAtMs = shoe.createdAtMs,
            )
        }
        val runInputs = bundle.completedRuns.map { run ->
            ShoeRunInput(
                id = run.id,
                shoeId = run.shoeId,
                isCompleted = run.status == RunStatus.COMPLETED,
                distanceMeters = run.distanceMeters,
            )
        }
        val portfolio = ShoeStatsCalculator.computePortfolio(
            shoes = shoeInputs,
            runs = runInputs,
        )

        val selectedStats = selectedShoeId?.let { targetId ->
            portfolio.activeShoes.firstOrNull { it.shoe.id == targetId }
                ?: portfolio.retiredShoes.firstOrNull { it.shoe.id == targetId }
        }
        val runsForShoe = if (selectedStats != null) {
            bundle.completedRuns
                .filter { it.shoeId == selectedStats.shoe.id }
                .sortedWith(compareByDescending<RunEntity> { it.startedAtMs }.thenByDescending { it.id })
        } else {
            emptyList()
        }

        ShoesUiState(
            settingsState = settingsState,
            activeShoes = portfolio.activeShoes,
            retiredShoes = portfolio.retiredShoes,
            selectedShoeForRuns = selectedStats,
            runsForSelectedShoe = runsForShoe,
            isMutating = isMutating,
            errorMessage = errorMessage,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = ShoesUiState(),
    )

    fun addShoe(
        name: String,
        brand: String,
        initialDistanceRaw: String,
        maxDistanceRaw: String,
        setAsDefault: Boolean,
        onSuccess: () -> Unit = {},
    ) {
        val activeUnit = uiState.value.activeUnit ?: DistanceUnit.KM
        val validation = AddShoeValidator.validate(
            name = name,
            brand = brand,
            initialDistanceRaw = initialDistanceRaw,
            maxDistanceRaw = maxDistanceRaw,
            unit = activeUnit,
        )
        if (!validation.isValid) return
        if (!addInFlight.compareAndSet(false, true)) return

        viewModelScope.launch {
            isMutatingState.value = true
            errorMessageState.value = null
            try {
                mutationMutex.withLock {
                    shoeRepository.insertShoe(
                        ShoeEntity(
                            name = validation.cleanName,
                            brand = validation.cleanBrand,
                            initialDistanceMeters = validation.initialMeters,
                            maxDistanceMeters = validation.maxMeters,
                            isDefault = setAsDefault,
                            isRetired = false,
                            createdAtMs = clock.nowMs().coerceAtLeast(0L),
                        ),
                    )
                }
                onSuccess()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                errorMessageState.value = t.message ?: "Failed to add shoe"
            } finally {
                isMutatingState.value = false
                addInFlight.set(false)
            }
        }
    }

    fun setDefaultShoe(shoeId: Long) {
        viewModelScope.launch {
            isMutatingState.value = true
            errorMessageState.value = null
            try {
                mutationMutex.withLock {
                    shoeRepository.setDefaultShoe(shoeId)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                errorMessageState.value = t.message ?: "Failed to set default shoe"
            } finally {
                isMutatingState.value = false
            }
        }
    }

    fun toggleRetireShoe(shoeId: Long, retire: Boolean) {
        viewModelScope.launch {
            isMutatingState.value = true
            errorMessageState.value = null
            try {
                mutationMutex.withLock {
                    val existing = shoeRepository.getShoeById(shoeId) ?: return@withLock
                    shoeRepository.updateShoe(
                        existing.copy(
                            isRetired = retire,
                            isDefault = if (retire) false else existing.isDefault,
                        ),
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                errorMessageState.value = t.message ?: "Failed to update shoe status"
            } finally {
                isMutatingState.value = false
            }
        }
    }

    fun openRunsForShoe(shoeId: Long) {
        selectedShoeIdState.value = shoeId
    }

    fun closeRunsForShoe() {
        selectedShoeIdState.value = null
    }

    fun clearError() {
        errorMessageState.value = null
    }
}
