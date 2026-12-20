# Architecture

> Kept in sync with every code change per `AGENTS.md`.

## Principles

- **Pure core, thin shell:** Domain logic, calculations, state machines, and parsers live in pure, deterministic, side-effect-free modules (`<1 ms`, no DOM/network/storage).
- **Instant deterministic baseline, async enhancement:** Immediate deterministic outputs first (`0 ms`, zero extra compute/API calls); treat network, LLM, or heavy compute as cancellable, non-blocking upgrades with graceful fallbacks.
- **Idempotent UI & clean layering:** Never emit redundant DOM/render writes on unchanged state; isolate visual layers cleanly, keep overlays non-blocking, and clamp layouts to the viewport.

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
- DAOs (`RunDao`, `TrackPointDao` including `observeCompletedTrackPointsSince`, `SplitDao`, `ShoeDao`, `PersonalRecordDao` including `observeByRunId`, `observeAll`, and bulk backup/restore queries `getAll`/`deleteAll`/`observeCount`) and `RunTrackerDatabase` (version 1, `exportSchema = false`).

### Repositories (`data/repository/`, `data/export/`)
- `RunRepository`: Wraps `RunDao` (`OnConflictStrategy.ABORT` on insert), `TrackPointDao`, `SplitDao`, and `PersonalRecordDao` with atomic `withTransaction` writes (`flushActiveRunBatch`, `replaceSplits`, `saveCompletedRunArtifacts`, `deleteRunById`), reactive per-run queries (`observeRunById`, `observeTrackPoints`, `observeSplits`, `observePrsForRun`, `observeCurrentBestPrs`), enforcing positive `runId` invariants, normalizing child `runId`s, and recomputing `isCurrentBest` PRs deterministically (`durationMs ASC, achievedAtMs ASC, id ASC`) when runs or PRs are deleted or replaced.
- `ShoeRepository`: Wraps `ShoeDao` (`OnConflictStrategy.ABORT` on insert) with atomic `setDefaultShoe` / `updateShoe` guards (rejecting retired shoes or nonexistent IDs without wiping existing defaults) and `observeAllShoesWithDistance` aggregating `initialDistanceMeters + SUM(completed runs)`.
- `AnalyticsRepository`: Hilt singleton combining `RunDao`, `PersonalRecordDao`, `ShoeDao`, and `TrackPointDao` reactive streams (`observeTrainingLoadBundle`, `observeShoePortfolioBundle`) for Trends and Shoes screens.
- `BackupRepository` (`data/export/`): Hilt singleton handling Android SAF `OutputStream` / `InputStream` I/O on `Dispatchers.IO`: exports single runs to GPX 1.1 XML (`exportRunGpx`), exports full ZIP archives (`manifest.json` + `backup.json`) from a transactional Room + DataStore snapshot (`exportFullBackupZip`), and validates ZIP archives with strict entry-count/size zip-bomb guards (`<= 50 MB` entry / `<= 64 MB` total) before atomically replacing all 5 Room tables and `UserSettings` (`restoreFullBackupZip`).

### Preferences (`data/prefs/`)
- `UserSettings.kt`: Pure-Kotlin settings model (`DistanceUnit`: `KM` default, `MILE`; `CueTriggerMode`: `DISTANCE` default, `TIME`, `OFF`) with exact spec defaults.
- `UserSettingsMapper.kt`: Pure, side-effect-free, zero-Android-import parser and sanitizer (`fromMap`, `sanitize`, and field clamps) that fails closed on missing, wrong-type, `NaN`/`Infinity`, or out-of-range values without throwing.
- `UserSettingsLoadState.kt` & `UserSettingsRepository.kt`: Thin DataStore shell exposing anti-flash `settingsState` (`Loading` / `Ready` / `Error`) and `settingsOrNull` streams plus `settings`, avoiding bogus defaults on `IOException`.

### Pure Domain Engines (`domain/`)
All modules under `domain/` are 100% pure Kotlin with zero `android.*` or `androidx.*` imports, deterministic, `<1 ms`, and fail-closed on invalid/untrusted inputs:
- `domain/analytics/`:
  - `DashboardAnalytics`: Deterministic pure-core dashboard aggregator taking `RunSummaryInput`s, `weeklyGoalMeters`, `todayEpochDay`, `zoneOffsetSeconds`, and `VolumeRange` (`W4`, `W12`, `Y1`) with zero hidden system clock/timezone state; excludes future-dated runs (`> todayEpochDay`), computes current ISO week (Mon–Sun) goal progress, running streak (yesterday grace + multi-run day deduplication), `W4`/`W12`/`Y1` volume buckets (`Locale.ROOT`), 16-week (`112`-day Mon–Sun) GitHub-style intensity (`0..4`) heatmap, and latest `CTL`/`ATL`/`TSB` form status (`Fresh`, `Optimal`, `Productive`, `Fatigued`, `Overreaching`, `No Data`) via `PmcCalculator`.
  - `TrainingLoadAnalytics`: Deterministic pure-core analytics engine taking `TrainingLoadRunInput`s, `PrWallInput`s, `thresholdPaceSecPerKm`, `todayEpochDay`, `zoneOffsetSeconds`, and `PmcRange` (`D30`, `D90`, `Y1`); computes full-warmup `PmcCalculator` series sliced to `30d`/`90d`/`1Y` + latest `PmcSummary`, 8-week (ISO Mon–Sun) Z1–Z5 pace zone distribution (via `PaceZoneCalculator` on trackpoints or summary pace/NGP fallback, normalized to `1.0` / `0.0` on empty), and the 7-distance Personal Records Wall (`400M`..`MARATHON`) with avg pace and chronological progression history while consistently excluding future-dated runs/PRs.
- `domain/export/`:
  - `GpxSerializer`: Pure GPX 1.1 XML serializer grouping points into `<trkseg>` blocks by `segmentIndex`, formatting UTC ISO-8601 timestamps and `Locale.ROOT` coordinates, omitting non-finite elevations, filtering invalid coordinates, escaping XML entities (`&`, `<`, `>`, `"`, `'`), stripping illegal XML 1.0 control characters, and generating safe ASCII filenames (`suggestedFilename`).
  - `PureJson` & `BackupCodec`: Self-contained RFC-8259 JSON encoder/recursive-descent parser (max nesting depth `64`, strict 4-hex `\uXXXX` validation) and versioned (`schemaVersion = 1`) serializer/validator for `shoes`, `runs`, `trackPoints`, `splits`, `personalRecords`, and `userSettings`; fails closed on malformed JSON, future/negative schema versions, non-finite numbers, broken FKs, `id <= 0` or duplicate IDs across all 5 tables, duplicate `(runId, sequenceIndex)`, and corrupted enums while normalizing default shoes and `isCurrentBest` PRs.
- `domain/gear/`:
  - `ShoeStatsCalculator`: Pure calculator aggregating `max(0, initialDistanceMeters) + SUM(COMPLETED positive finite runs)` per shoe, computing wear progress fraction/percentage, retirement warning levels (`NONE` `< 80%`, `APPROACHING_RETIREMENT` `80%..99.9%`, `RETIRE_RECOMMENDED` `>= 100%`, fail-closed `NONE` when `maxDistanceMeters <= 0`), and sorting active (`isDefault` first, then newest) vs retired shoes.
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
  - `UnitFormatter`: Pure `Locale.ROOT` unit-aware formatters (`KM`/`MILE`) for history cards, activity detail metrics, altitudes, elevation gain/loss, rTSS, run type & PR labels, date/time strings with timestamp clamping, and partial/full split pace computation.
  - `RunFilterEngine`: Pure deterministic filtering of runs across `searchQuery` (case-insensitive `Locale.ROOT` on `title` and `notes`), `RunType?`, `shoeId: Long?`, and `onlyWithPrs`, sorted chronologically (`startedAtMs DESC, id DESC`).
  - `RouteChartProjection`: Pure projection of `TrackPointSample` lists into pace-colored route segments (`PaceColoredSegment` preserving `segmentIndex` breaks, clamping non-finite speeds, and clamping PR highlight ranges `startPointIndex..endPointIndex`), deterministically downsampled elevation & pace series with fail-closed `sampleAtFraction(fraction)` scrub lookup, active-unit splits presentation with `SplitCalculator` fallback recomputation, and largest-remainder pace zone breakdown summing to `100%` (or `0%` on empty).
- `domain/pr/`:
  - `PersonalRecordDetector`: `O(n)` two-pointer sliding window using elapsed time with dual-endpoint linear interpolation across `400M`, `1K`, `1MI`, `5K`, `10K`, `HALF_MARATHON`, and `MARATHON`, failing closed on unsorted/corrupt tracks.
- `domain/training/`:
  - `RtssCalculator`: `IF = ngpSpeedMps / thresholdSpeedMps` and `rTSS = (movingTimeSec / 3600) * IF^2 * 100`.
  - `PmcCalculator`: Daily `CTL` (42d EMA), `ATL` (7d EMA), and `TSB = CTL_{t-1} - ATL_{t-1}` with multi-day rest gaps and same-day rTSS summation.
  - `ThresholdPaceEstimator`: Estimates `thresholdPaceSecPerKm` from current-best PRs using physiological equivalence factors (`10K` 1.00x, `5K` 1.05x, `HALF_MARATHON` 0.95x, `1MI` 1.12x, `1K` 1.16x, `MARATHON` 0.89x), preferring `10K` > `5K` > `HALF_MARATHON`, clamped to `[150.0, 720.0]` sec/km and failing closed to `null` when no qualifying PRs exist.
- `domain/tracking/`:
  - `RunSessionEngine`: Pure deterministic state machine (`IDLE`, `RECORDING`, `PAUSED`, `AUTO_PAUSED`, `FINISHED`) orchestrating `GpsFilter`, `ElevationSmoother`, `AudioCueScheduler`, auto-pause/auto-resume, manual pause/resume, 1s `onTick` progression, live `updateSettings`, `restoreFromCrash`, `RoutePoint` segment tracking, and `finish` summary generation.
  - `RunFormatters`: Pure `Locale.ROOT` formatters for clock durations, distances, paces, elevation gain, audio cue summaries, and time-of-day default run titles.

### Foreground Service, GPS & Audio (`service/`)
- `VoiceCueSpeaker.kt`: Wraps `TtsEngine` and `AudioFocusController` with lock serialization and monotonic `utteranceGen++` guards.
- `RunTrackingController.kt`: Singleton coordinator sharing `StateFlow<LiveRunUiState>` between `RunTrackingService` and `RecordViewModel`, guarded by monotonic `sessionGen++` and mutexes; observes live `UserSettings` updates including `KM`/`MILE` unit switches into `AudioCueScheduler` / `CuePhraseFormatter`.
- `RunTrackingService.kt`: `@AndroidEntryPoint` foreground location service with 1s ticker, self-stop lifecycle, and live notification updates.
- `BatteryOptimizationHelper.kt`: Safely queries/launches battery optimization exemptions with fallback intents.

### UI Shell, Dashboard, Analytics, Gear, Recorder, History, Detail & Settings (`ui/`)
- `ui/theme/`: High-contrast outdoor Material 3 light/dark `RunTrackerTheme` (`Color.kt`, `Type.kt`, `Theme.kt`, plus `values-night/themes.xml`).
- `ui/components/RouteMapCanvas.kt`: Offline Compose `Canvas` route renderers (`RouteMapProjection`, `RouteMapCanvas`, `RouteThumbnailCanvas`, and `PaceColoredRouteMapCanvas`).
- `ui/dashboard/`: `DashboardViewModel` (`@HiltViewModel`) & `DashboardScreen` (`DashboardRoute`) with anti-flash `UserSettingsLoadState`, weekly goal progress + streak badge, interactive `4W`/`12W`/`1Y` Compose `Canvas` volume bar chart, 16-week (`112`-day) activity heatmap, Fitness/Fatigue/Form PMC card (tapping opens `Trends`), up to 5 recent run cards with polyline thumbnails (tapping opens `run_detail/{runId}`), and empty state CTA to `Track`.
- `ui/analytics/`: `AnalyticsViewModel` (`@HiltViewModel`) & `AnalyticsScreen` (`AnalyticsRoute`) on the `Trends` tab with anti-flash `UserSettingsLoadState`, interactive `30d`/`90d`/`1Y` multi-line `CTL`/`ATL`/`TSB` Compose `Canvas` chart + form status badge, 8-week stacked `Z1`–`Z5` pace zone bar chart, and 7-distance Personal Records Wall with chronological PR progression dialog and tap-to-open `run_detail/{runId}`.
- `ui/gear/`: `ShoesViewModel` (`@HiltViewModel`), `AddShoeValidator`, & `ShoesScreen` (`ShoesRoute`) with active & retired shoe sections, mileage progress bars + 80%/100% retirement warnings, `Default` badge, Add Shoe dialog (with `Mutex` + `AtomicBoolean` double-tap guard), Set Default, Retire/Unretire, and per-shoe completed runs modal linking to `run_detail/{runId}`.
- `ui/history/`: `HistoryViewModel` (`@HiltViewModel`) & `HistoryScreen` (`HistoryRoute`) providing anti-flash unit formatting, chronological completed-run feed, decoded polyline thumbnails, search bar, `PRs`/`RunType`/`Shoe` filter chips (clearing deleted shoe filters automatically), PR badges, empty states, and navigation to activity detail.
- `ui/detail/`: `RunDetailViewModel` (`@HiltViewModel`), `RunDetailScreen` (`RunDetailRoute`), and `ActivityCharts` providing monotonic `loadGen++`-guarded reactive loading, pace-colored interactive route map + clickable PR segment highlight chips, summary metrics grid, synchronized touch-scrubbing elevation & pace `Canvas` charts, unit-reactive splits table with visual pace bars, `Z1`–`Z5` pace zone breakdown, edit metadata dialog, cascade delete confirmation dialog, and SAF `CreateDocument` GPX 1.1 export guarded by `exportInFlight` + `mutationMutex` via `BackupRepository`.
- `ui/record/`: `RecordScreen` & `RecordViewModel` covering Crash Recovery, Pre-Run, Active Recording, and Post-Run Save.
- `ui/settings/`:
  - `GeneralSettingsViewModel` & `GeneralSettingsScreen`: `km`/`mi` unit toggle (syncing live to all screens and voice cues), `mm:ss` threshold pace editor + `"Estimate from PRs"` powered by `ThresholdPaceEstimator`, weekly distance goal presets & decimal input, Auto-Pause toggle & speed threshold chips, Keep Screen On switch, and live Battery Optimization check/launcher — guarded by serialized `Mutex` + `editGen++` counters and `pendingUnit`.
  - `AudioCueSettingsScreen` & `AudioCueSettingsViewModel`.
  - `DataBackupScreen` (`DataBackupRoute`) & `DataBackupViewModel`: local library summary card, SAF `CreateDocument` full ZIP export, and SAF `OpenDocument` confirmation-gated transactional ZIP restore guarded by `AtomicBoolean` + `Mutex` + `opGen++`.
- `ui/navigation/`: 5-tab Material 3 `NavigationBar` + `NavHost` (`Home` -> `DashboardRoute`, `Runs` -> `HistoryRoute`, `Track` -> `RecordRoute`, `Trends` -> `AnalyticsRoute`, `More`) plus `run_detail/{runId}`, `shoes`, `general_settings`, `audio_cue_settings`, and `data_backup` sub-routes.
- `ui/screens/`: `MoreScreen` (linking to General Settings, Audio Cue Settings, Shoes & Gear, and Data & Backup).

### Companion Web Portal & APK Hub (`web/`)
Zero external npm dependencies; follows the same **pure core, thin shell** split:
- `web/lib/router.mjs`: Pure route matcher (`normalizeBasePath`, `isSafeApkId`, `resolveRoute`) normalizing `BASE_PATH` (default `/runtracker`), redirecting bare `/runtracker` -> `/runtracker/` (`308`), resolving both prefixed (`/runtracker/...`) and Tailscale-Funnel-stripped (`/...`) paths cleanly, and failing closed on path traversal (`..`, `%2e`, `\`, null bytes) or non-allowlisted asset/APK IDs.
- `web/lib/gpxSummary.mjs`: Pure ES module shared by tests and browser UI (`parseGpx`, `parseBackupJson`, `haversineMeters`, `computeElevationGain`, `normalizePolylineSegments`, unit formatters) for client-side GPX 1.1 and `backup.json` inspection with zero DOM/network side effects or HTML injection.
- `web/server.mjs`: Thin Node 22 built-in HTTP shell (`DEFAULT_PORT = 4475`, `createServer`, `scanApks`) serving `/healthz` (returning `{ status: 'ok', basePath, buildSha }` from sanitized `BUILD_SHA` env requiring `[A-Za-z0-9]` and failing closed to `'dev'`), `/api/apks`, `/apk/<id>` (`application/vnd.android.package-archive`, `realpath`-contained), and static assets under `web/public/` with `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, and `Referrer-Policy: no-referrer`.
- `web/public/` (`index.html`, `styles.css`, `app.js`): Mobile-first, high-contrast light/dark companion UI using strictly relative `./` URLs, `prefers-reduced-motion`, `textContent` / SVG DOM construction (zero `innerHTML`), `gen++` async race guards, and instant client-side `km`/`mi` unit switching.
- `web/Dockerfile`, `Dockerfile`, & `docker-compose.yml`: Non-root native multi-arch `node:22-alpine` `web` service bound to `127.0.0.1:${RUNTRACKER_PORT:-4475}:4475` (default port `4475` derived deterministically via `4000 + (sha256("runtracker")[0..1] % 3000) = 4475` so no `.env` file is needed), passing `BUILD_SHA: ${BUILD_SHA:-dev}` and mounting `./app/build/outputs/apk:/apks:ro`, while Gradle runner services (`test`, `build-debug`, `build-release`, `check`) sit under `profiles: ["tools"]`, share `image: runtracker-android-sdk:latest`, and pin `platform: linux/amd64` (matching `Dockerfile`'s `FROM --platform=linux/amd64 eclipse-temurin:21-jdk-jammy` with `build-tools;34.0.0` and `build-tools;35.0.0`) so AGP 8.7.3's `x86_64`-only `aapt2` runs reliably on Apple Silicon (`arm64`) hosts.

### Mac mini Auto-Deploy Tooling (`scripts/`)
- `scripts/mac-auto-deploy.sh`: `launchd`-safe Bash 3.2+-compatible deployer (`PATH` includes `/opt/homebrew/bin:/usr/local/bin`), strict branch validation (`${RUNTRACKER_BRANCH-main}` with empty/option-like/ref-injection rejection and `--` refspec fetch), absolute path resolution before `cd --`, silent `exit 0` when repo dir or `docker info` isn't ready, atomic PID-tracked lock directory (`pid.$$` -> `pid` rename, `EPERM`/`ps -p` alive check, sibling `${LOCK_DIR}.reclaim` mutex serializing stale-lock check + atomic `mv`/`rm -rf` reclamation + re-acquire + PID write, with aged `.reclaim` crash recovery), `git merge --ff-only`, last-deployed SHA state file (`.git/runtracker-autodeploy-sha`, overridable via `RUNTRACKER_STATE_FILE`) ensuring failed `docker compose up` runs retry automatically on the next tick, and `BUILD_SHA=<short-sha> docker compose up -d --build --force-recreate` with UTC ISO-8601 SHA logs.
- `scripts/install-mac-autodeploy.sh`: Idempotent macOS LaunchAgent installer (Bash 3.2+ `set -u` safe, `CDPATH=` guarded) checking `launchctl` availability before writing `~/Library/LaunchAgents/com.runtracker.autodeploy.plist` (`RunAtLoad=true`, `StartInterval=60`, stdout/stderr to `~/Library/Logs/runtracker-autodeploy.log`, XML-escaped paths with Bash 5.2+ `patsub_replacement` safety, atomic temp-file swap) via `launchctl bootout` + `bootstrap`, with `--uninstall` (plus `domain/label` `bootout` fallback), `--dry-run`, and `RUNTRACKER_SKIP_LAUNCHCTL=1` support.
