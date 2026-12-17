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
- `di/TrackingModule.kt`: Hilt singleton bindings for `TtsEngine` (`AndroidTtsEngine`), `AudioFocusController` (`AndroidAudioFocusController`), `LocationClient` (`FusedLocationClientImpl`), `RunServiceBridge` (`AndroidRunServiceBridge`), `Clock` (`SystemClock`), and `@ApplicationScope` `CoroutineScope`.

### Room Persistence (`data/db/`)
Canonical storage units: distances in meters (`Double`), elevations in meters (`Double`), durations in milliseconds (`Long`), timestamps in UTC epoch milliseconds (`Long`), speeds in m/s (`Float`/`Double`).
- `DbEnums.kt`: Pure-Kotlin enums (`RunStatus`, `RunType`, `PersonalRecordDistance`) with fail-closed `fromStorage` / `fromKey` parsers.
- `DatabaseConverters.kt`: Room `@TypeConverter`s delegating to fail-closed enum parsers so corrupted raw values never throw.
- `RunEntity` (`runs`): Indexed on `shoeId`, `startedAtMs`, and `status`; `shoeId` FK references `shoes.id` with `ON DELETE SET NULL`.
- `TrackPointEntity` (`track_points`): Unique composite index `(runId, sequenceIndex)` with `OnConflictStrategy.IGNORE` for idempotent batch retries; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- `SplitEntity` (`splits`): Indexed on `runId`; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- `ShoeEntity` (`shoes`): Default `initialDistanceMeters = 0.0`, `maxDistanceMeters = 650_000.0`.
- `PersonalRecordEntity` (`personal_records`): Indexed on `runId` and `distanceKey`; `runId` FK references `runs.id` with `ON DELETE CASCADE`.
- DAOs (`RunDao`, `TrackPointDao`, `SplitDao`, `ShoeDao`, `PersonalRecordDao`) and `RunTrackerDatabase` (version 1, `exportSchema = false`).

### Repositories (`data/repository/`)
- `RunRepository`: Wraps `RunDao` (`OnConflictStrategy.ABORT` on insert), `TrackPointDao`, `SplitDao`, and `PersonalRecordDao` with atomic `withTransaction` writes (`flushActiveRunBatch`, `replaceSplits`, `saveCompletedRunArtifacts`, `deleteRunById`), enforcing positive `runId` invariants, normalizing child `runId`s, and recomputing `isCurrentBest` PRs deterministically (`durationMs ASC, achievedAtMs ASC, id ASC`) when runs or PRs are deleted or replaced.
- `ShoeRepository`: Wraps `ShoeDao` (`OnConflictStrategy.ABORT` on insert) with atomic `setDefaultShoe` / `updateShoe` guards (rejecting retired shoes or nonexistent IDs without wiping existing defaults) and `observeAllShoesWithDistance` aggregating `initialDistanceMeters + SUM(completed runs)`.

### Preferences (`data/prefs/`)
- `UserSettings.kt`: Pure-Kotlin settings model (`DistanceUnit`: `KM` default, `MILE`; `CueTriggerMode`: `DISTANCE` default, `TIME`, `OFF`) with exact spec defaults.
- `UserSettingsMapper.kt`: Pure, side-effect-free, zero-Android-import parser and sanitizer (`fromMap`, `sanitize`, and field clamps) that fails closed on missing, wrong-type, `NaN`/`Infinity`, or out-of-range values without throwing.
- `UserSettingsLoadState.kt` & `UserSettingsRepository.kt`: Thin DataStore shell exposing anti-flash `settingsState` (`Loading` / `Ready` / `Error`) and `settingsOrNull` streams plus `settings`, avoiding bogus defaults on `IOException`.

### Pure Domain Engines (`domain/`)
All modules under `domain/` are 100% pure Kotlin with zero `android.*` or `androidx.*` imports, deterministic, `<1 ms`, and fail-closed on invalid/untrusted inputs:
- `domain/gps/`:
  - `GeoMath`: Coordinate validation (`lat in -90..90`, `lon in -180..180`) and Haversine distance in meters.
  - `GpsFilter`: Stateful GPS stream processor rejecting invalid coordinates, non-monotonic timestamps, `accuracy > 25m` (or `<= 0` / non-finite), and speed jumps `> 12.0 m/s`; suppresses stationary micro-jitter (`< max(3.0, accuracy * 0.5)`) while anchoring position; increments `segmentIndex` cleanly on `onPause()`/`onResume()` without teleport distance; computes weighted rolling pace over a 10–15s / 50–100m window; supports `restoreFromPoints` for crash recovery.
  - `ElevationSmoother`: Rolling median filter (`windowSize = 5`) + `3.0m` hysteresis threshold accumulating `elevationGainMeters` and `elevationLossMeters` while ignoring `null`/non-finite altitudes; supports `reset`/`restoreFromSamples`.
  - `PolylineEncoder`: Google Encoded Polyline Algorithm (`1e5` precision) encode/decode (fail-closed on corrupted strings) + iterative Douglas-Peucker simplification.
- `domain/audio/`:
  - `AudioCueScheduler`: Supports `DISTANCE` (every `N >= 1` meters with boundary timestamp interpolation and multi-interval GPS jump suppression), `TIME` (every `N >= 1` moving seconds with `movingTimeMs - N*1000` distance interpolation), `OFF`, mid-run live settings resynchronization, and `restore` on crash recovery.
  - `CuePhraseFormatter`: Pure TTS phrase generator respecting `DistanceUnit` (`KM`/`MILE`), singular/plural English grammar, all `cueSpeak*` toggles, and `RunEventType` event cues using `Locale.ROOT`.
- `domain/metrics/`:
  - `SplitCalculator`: Interpolated `KM` (`1000.0m`) and `MILE` (`1609.344m`) splits excluding paused/auto-paused intervals with per-split elevation and GAP.
  - `GapCalculator`: 25–50m smoothed segment grade clamped to `[-0.30, +0.30]`, Minetti/Strava metabolic cost curve (`cost(g)/cost(0)`), and 30s rolling 4th-power NGP (`ngpSpeedMps` / `ngpSecPerKm`).
  - `PaceZoneCalculator`: Threshold-speed `V_th` zones (`Z1 <76%`, `Z2 76–87%`, `Z3 87–95%`, `Z4 95–103%`, `Z5 >103%`) and time-in-zone aggregation.
- `domain/pr/`:
  - `PersonalRecordDetector`: `O(n)` two-pointer sliding window using elapsed time with dual-endpoint linear interpolation across `400M`, `1K`, `1MI`, `5K`, `10K`, `HALF_MARATHON`, and `MARATHON`, failing closed on unsorted/corrupt tracks.
- `domain/training/`:
  - `RtssCalculator`: `IF = ngpSpeedMps / thresholdSpeedMps` and `rTSS = (movingTimeSec / 3600) * IF^2 * 100`.
  - `PmcCalculator`: Daily `CTL` (42d EMA), `ATL` (7d EMA), and `TSB = CTL_{t-1} - ATL_{t-1}` with multi-day rest gaps and same-day rTSS summation.
- `domain/tracking/`:
  - `RunSessionEngine`: Pure deterministic state machine (`IDLE`, `RECORDING`, `PAUSED`, `AUTO_PAUSED`, `FINISHED`) orchestrating `GpsFilter` (including `onPause()`/`onResume()` across auto-pause and crash recovery segment breaks), `ElevationSmoother`, `AudioCueScheduler`, sustained low-speed / stationary `onTick()` auto-pause (`5s`) & auto-resume, manual pause/resume, 1s `onTick` progression, live `updateSettings`, `restoreFromCrash` (clamping `movingTimeMs <= elapsedTimeMs` and anchoring `nowMs` without absorbing crash downtime), `RoutePoint` segment tracking, and `finish` summary generation (`SplitCalculator`, `GapCalculator`, `PersonalRecordDetector`, `RtssCalculator`, `PolylineEncoder`).
  - `RunFormatters`: Pure `Locale.ROOT` formatters for clock durations, distances, paces, elevation gain, audio cue summaries, and time-of-day default run titles.

### Foreground Service, GPS & Audio (`service/`)
- `VoiceCueSpeaker.kt`: Wraps `TtsEngine` (`AndroidTtsEngine` over Android `TextToSpeech`, cleaning up failed init instances so subsequent `speak()` calls fail closed without leaking audio focus) and `AudioFocusController` (`AndroidAudioFocusController` using `AudioFocusRequest` with `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`, `CONTENT_TYPE_SPEECH`). Serializes speak/mute/shutdown/completion state transitions under `lock` with monotonic `utteranceGen++` guards so stale callbacks or overlapping calls never leak or drop focus for newer utterances.
- `RunTrackingController.kt`: Singleton coordinator sharing `StateFlow<LiveRunUiState>` (including `hasExplicitShoeSelection`) between `RunTrackingService` and `RecordViewModel`. Uses monotonic `sessionGen++` and `Mutex` guards (`sessionMutex` / `flushMutex`) to prevent stale Room/GPS callbacks or concurrent flush/delete races; executes transactional Room flushes (`flushActiveRunBatch`) inside `try/catch` (preserving buffered points for idempotent retry without crashing service loops); detects new PRs and supports crash recovery (`Resume`, `Finish & Save`, `Discard`).
- `RunTrackingService.kt`: `@AndroidEntryPoint` foreground service (`foregroundServiceType="location"`, `exported="false"`) collecting `LocationClient` (`FusedLocationProviderClient` with `PRIORITY_HIGH_ACCURACY`, `1500ms` interval, `2f` min distance), running a resilient 1-second ticker, self-stopping on `IDLE`/`FINISHED` actions, and maintaining the low-importance `run_tracking_channel` notification with live Duration, Distance, Pace (`km`/`mi`) and Pause/Resume `PendingIntent` actions.
- `BatteryOptimizationHelper.kt`: Safely queries `PowerManager.isIgnoringBatteryOptimizations` and resolves/launches battery optimization settings with fallback intents.

### UI Shell & Recorder (`ui/`)
- `ui/theme/`: Material 3 light/dark `RunTrackerTheme` (`Color.kt`, `Type.kt`, `Theme.kt`).
- `ui/components/RouteMapCanvas.kt`: Offline interactive Compose `Canvas` route renderer (`RouteMapProjection`) preserving `RoutePoint.segmentIndex` breaks as separate `Path`s, guarding `NaN`/non-finite viewport and gesture inputs, with auto-fit bounds, start/current markers, grid backdrop, pan/zoom + recenter, and light/dark theme support.
- `ui/record/`: `RecordScreen` & `RecordViewModel` covering Crash Recovery dialog (permission-gated Resume, Finish & Save, Discard), Pre-Run (permissions, battery optimization card, GPS lock badge, live map preview, tappable Audio Cue quick-picker dialog, Auto-Pause & Shoe controls preserving explicit `"No shoe"`, Start), Active Recording (high-contrast metrics, Auto-Paused/Paused badge, live segmented polyline map, Mute/Unmute, Pause/Resume/Finish, `keepScreenOnWhileRecording`), and Post-Run Save (route preview, stats, New PRs banner, title/type/shoe/notes, atomic Save & Discard).
- `ui/settings/`: `AudioCueSettingsScreen` & `AudioCueSettingsViewModel` providing master toggle, trigger mode selector (`Every N meters` / `Every N seconds` / `Off`), presets + serialized/race-safe validated integer custom input (`>= 1`), spoken-field checkboxes, speech rate slider (`0.75x–1.5x`), and live `"Test Cue"` preview via `VoiceCueSpeaker`.
- `ui/navigation/`: 5-tab Material 3 `NavigationBar` + `NavHost` (`Home`, `Runs`, `Track`, `Trends`, `More`) plus `audio_cue_settings` route accessible from both `More` and `Track`.
- `ui/screens/`: `MoreScreen` (linking to Audio Cue Settings) and clean placeholder screens for `Home`, `Runs`, and `Trends`.
