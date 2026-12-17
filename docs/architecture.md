# Architecture

> Kept in sync with every code change per `AGENTS.md`.

## Principles

- **Pure core, thin shell:** Domain logic, calculations, state machines, and parsers live in pure, deterministic, side-effect-free modules (`<1 ms`, no DOM/network/storage).
- **Instant deterministic baseline, async enhancement:** Immediate deterministic outputs first; async/network enhancements are cancellable and guarded with monotonic generation counters (`gen++`).
- **Idempotent UI & clean layering:** Avoid redundant renders on unchanged state; isolate layers and clamp layouts to the viewport.

## Modules

### Application & DI (`com.robinworld.runtracker`)
- `RunTrackerApplication` (`@HiltAndroidApp`) and `MainActivity` (`@AndroidEntryPoint`) with edge-to-edge Material 3 UI.
- `di/DatabaseModule.kt`: Hilt singleton provider for `RunTrackerDatabase` (`runtracker.db`) and all 5 Room DAOs.
- `di/PreferencesModule.kt`: Hilt singleton provider for Jetpack `DataStore<Preferences>` (`user_settings`) configured with `ReplaceFileCorruptionHandler { emptyPreferences() }`.

### Room Persistence (`data/db/`)
Canonical storage units: distances in meters (`Double`), elevations in meters (`Double`), durations in milliseconds (`Long`), timestamps in UTC epoch milliseconds (`Long`), speeds in m/s (`Float`/`Double`).
- `DbEnums.kt`: Pure-Kotlin enums (`RunStatus`, `RunType`, `PersonalRecordDistance`) with fail-closed `fromStorage` / `fromKey` parsers.
- `DatabaseConverters.kt`: Room `@TypeConverter`s delegating to fail-closed enum parsers so corrupted raw values never throw.
- `RunEntity` (`runs`): Indexed on `shoeId`, `startedAtMs`, and `status`; `shoeId` FK references `shoes.id` with `ON DELETE SET NULL`.
- `TrackPointEntity` (`track_points`): Composite index `(runId, sequenceIndex)`; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- `SplitEntity` (`splits`): Indexed on `runId`; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- `ShoeEntity` (`shoes`): Default `initialDistanceMeters = 0.0`, `maxDistanceMeters = 650_000.0`.
- `PersonalRecordEntity` (`personal_records`): Indexed on `runId` and `distanceKey`; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- DAOs (`RunDao`, `TrackPointDao`, `SplitDao`, `ShoeDao`, `PersonalRecordDao`) and `RunTrackerDatabase` (version 1, `exportSchema = false`).

### Repositories (`data/repository/`)
- `RunRepository`: Wraps `RunDao` (`OnConflictStrategy.ABORT` on insert), `TrackPointDao`, `SplitDao`, and `PersonalRecordDao` with atomic `withTransaction` writes, enforcing positive `runId` invariants, normalizing child `runId`s in `replaceSplits` / `saveCompletedRunArtifacts`, and recomputing `isCurrentBest` PRs deterministically (`durationMs ASC, achievedAtMs ASC, id ASC`) when runs or PRs are deleted or replaced.
- `ShoeRepository`: Wraps `ShoeDao` (`OnConflictStrategy.ABORT` on insert) with atomic `setDefaultShoe` / `updateShoe` guards (rejecting retired shoes or nonexistent IDs without wiping existing defaults) and `observeAllShoesWithDistance` aggregating `initialDistanceMeters + SUM(completed runs)`.

### Preferences (`data/prefs/`)
- `UserSettings.kt`: Pure-Kotlin settings model (`DistanceUnit`: `KM` default, `MILE`; `CueTriggerMode`: `DISTANCE` default, `TIME`, `OFF`) with exact spec defaults.
- `UserSettingsMapper.kt`: Pure, side-effect-free, zero-Android-import parser and sanitizer (`fromMap`, `sanitize`, and field clamps) that fails closed on missing, wrong-type, `NaN`/`Infinity`, or out-of-range values without throwing.
- `UserSettingsLoadState.kt` & `UserSettingsRepository.kt`: Thin DataStore shell exposing anti-flash `settingsState` (`Loading` / `Ready` / `Error`) and `settingsOrNull` streams plus `settings`, avoiding bogus defaults on `IOException`.

### UI Shell (`ui/`)
- `ui/theme/`: Material 3 light/dark `RunTrackerTheme` (`Color.kt`, `Type.kt`, `Theme.kt`).
- `ui/navigation/`: 5-tab Material 3 `NavigationBar` + `NavHost` (`Home`, `Runs`, `Track`, `Trends`, `More`) with idempotent tab switching and state restoration.
- `ui/screens/`: Clean placeholder screens for the 5 top-level destinations.
