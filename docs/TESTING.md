# Testing Strategy

> Kept in sync with every code change per `AGENTS.md`.

## Three-Tier Test Coverage

1. **Pure unit tests:** Fast, deterministic JVM tests covering pure domain engines, mappers, parsers, projection math, formatters, and fail-closed edge cases (`UserSettingsMapperTest`, `DbEnumsTest`, `GpsFilterTest`, `ElevationSmootherTest`, `PolylineEncoderTest`, `AudioCueSchedulerTest`, `CuePhraseFormatterTest`, `SplitCalculatorTest`, `GapCalculatorTest`, `PaceZoneCalculatorTest`, `PersonalRecordDetectorTest`, `RtssCalculatorTest`, `PmcCalculatorTest`, `RunSessionEngineTest`, `RunFormattersTest`, `UnitFormatterTest`, `RunFilterEngineTest`, `RouteChartProjectionTest`, `RouteMapProjectionTest`, `DomainPurityTest`).
2. **Integration / E2E wiring tests:** End-to-end wiring between pure domain engines (`DomainPipelineIntegrationTest`), live session coordination (`RunTrackingControllerIntegrationTest` across real in-memory Room + real DataStore + `VoiceCueSpeaker`), History & Activity Detail ViewModels (`HistoryViewModelTest`, `RunDetailViewModelTest` across real in-memory Room + DataStore), repositories, DI modules, Room DAOs, DataStore, and Compose navigation & screens (`RunTrackerDatabaseAndRepositoryTest`, `MainActivityHiltTest`, `RunTrackerNavShellTest`, `RecordScreenTest`, `AudioCueSettingsTest`, `HistoryScreenTest`, `RunDetailScreenTest`).
3. **Real-runtime tests:** Robolectric + real in-memory SQLite Room (`Room.inMemoryDatabaseBuilder`) verifying foreign keys (`CASCADE` and `SET NULL`), SQLite queries, real `PreferenceDataStoreFactory` file persistence/corruption recovery (`UserSettingsRepositoryTest`, `AudioCueSettingsTest`, `HistoryViewModelTest`, `RunDetailViewModelTest`), real Android `AudioManager` focus ducking/abandon & `utteranceGen` race guards (`VoiceCueSpeakerTest`), and real Android `NotificationManager` / `PowerManager` / `ServiceController` lifecycle (`RunTrackingServiceTest`).

## CI Determinism & Regression Lock-In

- No timing- or speed-dependent assertions.
- Every bug found in QA or production must include a dedicated regression test before merge.
- `testOptions.unitTests.isIncludeAndroidResources = true` allows Robolectric real-runtime tests to execute inside `./gradlew test` on CI without an emulator.
- `DomainPurityTest` enforces zero `android.*` or `androidx.*` imports across all `domain/` Kotlin sources.
- Current suite baseline: **147 tests across 34 test suites** (`0` failures, `0` errors, `0` skipped).
- Regression suites explicitly lock in:
  - PR recomputation on run deletion/artifact save, `OnConflictStrategy.ABORT` FK safety, `ShoeRepository` default-shoe concurrency/nonexistent-ID guards, `runId` normalization, `-0.0` normalization, `Locale.ROOT` enum parsing, DataStore `updateSettings`/non-finite clamping.
  - `IN_PROGRESS` crash recovery clamping `movingTimeMs <= elapsedTimeMs`, anchoring `nowMs` without downtime inflation on Resume or Finish & Save, persisting `RunStatus.PAUSED` on recovered finish, and enforcing `segmentIndex` break on crash.
  - Auto-Pause `GpsFilter` pause/resume isolation (zero retroactive `movingTimeMs` inflation or rolling-pace poisoning), stationary `onTick()` auto-pause when GPS stops emitting, no-reported-speed auto-resume, and stale pre-start GPS fix rejection on rapid `Start -> Finish -> Discard -> Start`.
  - `RouteMapProjection` (`project` and `projectPaceSegments`) `segmentIndex` break isolation and `NaN`/non-finite viewport/padding/zoom/pan guards.
  - `RouteChartProjection` & `RunFilterEngine` & `UnitFormatter`: `Locale.ROOT` search/filter/sort (`startedAtMs DESC, id DESC`), PR range clamping & fail-closed disjoint/inverted ranges, deterministic chart downsampling, `sampleAtFraction` fail-closed bounds/`NaN`/empty checks, active-unit split recomputation via `SplitCalculator`, and largest-remainder pace zone percentages summing to `100%` (`0%` on empty).
  - `HistoryViewModel` & `RunDetailViewModel`: anti-flash `UserSettingsLoadState.Loading` gating, monotonic `loadGen++` stale-load protection, invalid/missing `runId` fail-closed `NotFound` state, live `KM` <-> `MILE` switching, metadata editing, and cascade deletion promoting next-fastest `isCurrentBest` PRs and updating shoe mileage without `"Run not found"` flicker.
  - Atomic `RunRepository.flushActiveRunBatch` Room transaction rollback, `TrackPointEntity` unique `(runId, sequenceIndex)` + `OnConflictStrategy.IGNORE` retry idempotency, and `RunTrackingController` flush error resilience without killing service loops.
  - `VoiceCueSpeaker` lock serialization across `speak`/`setMuted`/`shutdown`/`onDone`/`onError`, focus-denial resilience, mid-utterance `shutdown()` focus cleanup, and `AndroidTtsEngine` init-failure cleanup with zero focus leak.
  - `AudioCueScheduler.restore()` (`DISTANCE`/`TIME`) + `Long` overflow guards, `AudioCueSettingsViewModel` rapid multi-digit custom cadence persistence + negative/empty/overflow validation, `AudioCueQuickPickerDialog` stale error reset, `LiveRunUiState.hasExplicitShoeSelection` `"No shoe"` preservation across ViewModel recreation, and `RunTrackingService` active recording + `IDLE` pause/resume self-stop lifecycle.

## Running Tests

Run all unit, integration, and Robolectric real-runtime tests:

```bash
./gradlew test
```

Run full CI verification (tests + debug APK build):

```bash
./gradlew test assembleDebug
```

GitHub Actions (`.github/workflows/ci.yml`) runs `./gradlew test assembleDebug --stacktrace` on every `pull_request` and `push` to `main` using JDK 21 and explicit Android SDK 35 packages.
