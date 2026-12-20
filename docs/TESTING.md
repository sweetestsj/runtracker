# Testing Strategy

> Kept in sync with every code change per `AGENTS.md`.

## Three-Tier Test Coverage

1. **Pure unit tests:** Fast, deterministic JVM tests covering pure domain engines, GPX/backup codecs, analytics, gear stats, validators, estimators, mappers, parsers, projection math, formatters, and fail-closed edge cases (`UserSettingsMapperTest`, `DbEnumsTest`, `GpsFilterTest`, `ElevationSmootherTest`, `PolylineEncoderTest`, `AudioCueSchedulerTest`, `CuePhraseFormatterTest`, `SplitCalculatorTest`, `GapCalculatorTest`, `PaceZoneCalculatorTest`, `PersonalRecordDetectorTest`, `RtssCalculatorTest`, `PmcCalculatorTest`, `ThresholdPaceEstimatorTest`, `DashboardAnalyticsTest`, `TrainingLoadAnalyticsTest`, `ShoeStatsCalculatorTest`, `AddShoeValidatorTest`, `GpxSerializerTest`, `BackupCodecTest`, `RunSessionEngineTest`, `RunFormattersTest`, `UnitFormatterTest`, `RunFilterEngineTest`, `RouteChartProjectionTest`, `RouteMapProjectionTest`, `DomainPurityTest`).
2. **Integration / E2E wiring tests:** End-to-end wiring between pure domain engines (`DomainPipelineIntegrationTest`), live session coordination (`RunTrackingControllerIntegrationTest` across real in-memory Room + real DataStore + `VoiceCueSpeaker` including live `DistanceUnit.MILE` audio cue sync), Dashboard, Analytics (Trends), Shoes, History, Activity Detail, and Settings/Backup ViewModels (`DashboardViewModelTest`, `AnalyticsViewModelTest`, `ShoesViewModelTest`, `HistoryViewModelTest`, `RunDetailViewModelTest`, `GeneralSettingsViewModelTest`, `DataBackupViewModelTest` across real in-memory Room + DataStore), repositories (`BackupRepositoryTest`, `RunTrackerDatabaseAndRepositoryTest`), DI modules, Room DAOs, DataStore, and Compose navigation & screens (`MainActivityHiltTest`, `RunTrackerNavShellTest`, `DashboardScreenTest`, `AnalyticsScreenTest`, `ShoesScreenTest`, `RecordScreenTest`, `AudioCueSettingsTest`, `GeneralSettingsScreenTest`, `DataBackupScreenTest`, `HistoryScreenTest`, `RunDetailScreenTest`).
3. **Real-runtime tests:** Robolectric + real in-memory SQLite Room (`Room.inMemoryDatabaseBuilder`) verifying foreign keys (`CASCADE` and `SET NULL`), SQLite queries, transactional ZIP backup/restore (`BackupRepositoryTest`), real `PreferenceDataStoreFactory` file persistence/corruption recovery (`UserSettingsRepositoryTest`, `AudioCueSettingsTest`, `GeneralSettingsViewModelTest`, `DataBackupViewModelTest`, `DashboardViewModelTest`, `AnalyticsViewModelTest`, `ShoesViewModelTest`, `HistoryViewModelTest`, `RunDetailViewModelTest`), real Android `AudioManager` focus ducking/abandon & `utteranceGen` race guards (`VoiceCueSpeakerTest`), and real Android `NotificationManager` / `PowerManager` / `ServiceController` lifecycle (`RunTrackingServiceTest`).

## CI Determinism & Regression Lock-In

- No timing- or speed-dependent assertions.
- Every bug found in QA or production must include a dedicated regression test before merge.
- `testOptions.unitTests.isIncludeAndroidResources = true` allows Robolectric real-runtime tests to execute inside `./gradlew test` on CI without an emulator.
- `DomainPurityTest` enforces zero `android.*`, `androidx.*`, or `org.json.*` imports across all `domain/` Kotlin sources.
- Current Android suite baseline: **205 tests across 52 test suites** (`0` failures, `0` errors, `0` skipped).
- Current Companion Web Portal & tooling baseline (`node --test web/test/*.test.mjs`): **23 tests across 5 test suites** (`0` failures, `0` skipped):
  - Pure unit tests (`web/test/router.test.mjs`, `web/test/gpxSummary.test.mjs`): `normalizeBasePath`, dual prefixed `/runtracker/...` and Tailscale-Funnel-stripped `/...` route resolution, `308` redirect (including `/runtracker?foo=1`), path traversal/`/../etc/passwd`/`..%2f`/`%252e%252e`/`/runtracker//`/null-byte/non-allowlist rejection, linear `O(N)` GPX 1.1 scanning on `30,000`-tag ReDoS inputs, empty `lat=""`/`lon=""` rejection, empty `<trkseg>` & non-finite `<ele>` guards, `<img onerror>` plain-text preservation, `1e20` timestamp `toIsoOrNull` safety, `3m` elevation hysteresis, `backup.json` parsing/summary, and pure-module/no-`innerHTML` checks.
  - Real-runtime HTTP server integration tests (`web/test/server.integration.test.mjs`): ephemeral port `0` `createServer` verifying `308` redirect, dual-prefix static/API/`healthz` routes (including default `'dev'`, custom, `BUILD_SHA` env, and fail-closed sanitized `buildSha` rejecting punctuation-only inputs like `.`, `..`, `---`, `+++`, `._+-`), APK `application/vnd.android.package-archive` streaming (`GET` and `HEAD`), `HEAD /` empty body, missing APK dir resilience, symlink escape rejection inside `apkDir`, `404` traversal guards, `405` method rejection (`POST`/`DELETE`/`PUT`), and security/CSP headers.
  - Docker configuration regression tests (`web/test/dockerConfig.test.mjs`): verifies `Dockerfile` pins `FROM --platform=linux/amd64` and preinstalls both `build-tools;34.0.0` and `build-tools;35.0.0`, verifies `docker-compose.yml` pins `platform: linux/amd64` and shared `image: runtracker-android-sdk:latest` on `test`/`build-debug`/`build-release`/`check` while keeping `web` and `web/Dockerfile` native multi-arch, and verifies the default Companion Web port `4475` matches the deterministic project-name hash (`4000 + (sha256("runtracker")[0..1] % 3000) = 4475`) across `web/server.mjs` (`DEFAULT_PORT`), `docker-compose.yml` (`127.0.0.1:${RUNTRACKER_PORT:-4475}:4475` / `PORT: 4475`), and `web/Dockerfile`.
  - Mac mini auto-deploy tooling tests (`web/test/autodeploy.test.mjs`): verifies executable bit (`+x`) and `bash -n` syntax on `scripts/mac-auto-deploy.sh` and `scripts/install-mac-autodeploy.sh`; graceful silent `exit 0` on missing/non-git repo or unavailable `docker info` (`DOCKER_HOST`); strict branch rejection (`""`, `--prune`, `--all`, `-foo`, `a..b`, ref-injection variants even without Docker); active PID, `PID 1` (`EPERM`/`ps -p`), and fresh empty-PID lock protection; concurrent stale-lock reclamation serialized by `.reclaim` mutex (plus active-`.reclaim` blocking and aged-empty-`.reclaim` crash recovery) asserting exactly one `docker compose up` entry with zero overlap; end-to-end bare-origin fetch/silent-unchanged/stale-dead-PID & aged-empty-PID atomic reclamation/relative `RUNTRACKER_LOCK_DIR` cleanup/`git merge --ff-only`/failed `docker compose up` retry via `.git/runtracker-autodeploy-sha`/exported `BUILD_SHA`; idempotent `com.runtracker.autodeploy.plist` generation (`RunAtLoad=true`, `StartInterval=60`, `runtracker-autodeploy.log`, `PATH`, `RUNTRACKER_REPO_DIR`, `&` XML escaping under Bash 5.2+ `patsub_replacement`, `--dry-run`/`RUNTRACKER_SKIP_LAUNCHCTL=1`, `--help`, `--uninstall`, missing-`launchctl` pre-check without stray plist, `CDPATH` safety, unknown-flag rejection); and `docker-compose.yml` `127.0.0.1:${RUNTRACKER_PORT:-4475}:4475` binding + `BUILD_SHA` pass-through.
- Regression suites explicitly lock in:
  - `GpxSerializer`, `BackupCodec`, `BackupRepository`, `DataBackupViewModel`, & `DataBackupScreen`: GPX 1.1 DOM validity, multi-segment & non-contiguous `<trkseg>` breaks (`0, 2, 5` skipping invalid middle segments), empty/all-invalid tracks (`0 <trkseg>`), XML entity & `]]>` escaping (`& < > " '` -> `]]&gt;`), XML 1.0 control-char stripping with valid surrogate pairs (`\uD83C\uDFC3`), invalid/non-finite coordinate & elevation omission, blank title & `Long.MIN_VALUE`/`Long.MAX_VALUE` timestamp clamping, safe ASCII filenames, full v1 JSON backup round-trip, malformed/truncated/deeply-nested JSON, invalid `\uXXXX` hex escapes (`\u12`, `\u12XZ`, `\u+041`, `\u-001`), unescaped control chars, unquoted `NaN`/`±Infinity` literals, duplicate JSON keys, `-0.0` normalization across all entities & settings, negative/future `schemaVersion` rejection, broken FKs & duplicate/`id = 0` child rows across all 5 tables, corrupted enum fallback, ZIP export -> wipe -> transactional Room+DataStore restore with post-restore auto-ID continuation, zip-bomb (`>50 MB` single entry, `>64 MB` cumulative multi-entry, `>64` entries), path traversal (`../backup.json`), duplicate `backup.json` entry, corrupted `backup.json` inside valid ZIP, `exportRunGpx(0/-1)` fail-closed DB/settings preservation, `CountDownLatch`-verified concurrent export/restore guard, and explicit restore confirmation dialog.
  - `TrainingLoadAnalytics`, `ShoeStatsCalculator`, & `AddShoeValidator`: `>365d` warmup & `1`-run / `30d`/`90d`/`1Y` PMC slices, consistent exclusion of future-dated runs and `achievedAtMs > todayEpochDay` PRs (even when `runs` omits `runId`), 8-week ISO Mon–Sun pace zone distribution (with `isMoving = false` fallback to summary pace and invalid `thresholdPaceSecPerKm` recovery), 7-distance PR wall with normalized single-`Best` tie-breaking across duplicate `isCurrentBest` rows and future-only-`isCurrentBest` fallback, shoe initial + `COMPLETED` positive mileage excluding `PAUSED`/`IN_PROGRESS`/negative/`±Infinity` runs, exact `80.0%` & `100.0%` retirement warnings, `NaN`/`<= 0` `maxDistance` fail-closed guards, and `-0`/`-0.0` -> `+0.0` normalization in `AddShoeValidator` (`""`, `"   "`, `"-5"`, `"-0"`, `"-0.0"`, `"0"`, `"-10"`, `"NaN"`, `"1e309"`, `"50001"`, `KM`/`MILE`).
  - `AnalyticsViewModel` & `ShoesViewModel`: anti-flash `UserSettingsLoadState.Loading` gating, `UTC-10` / `UTC+12` 8-week lookback and today/future boundary trackpoint accuracy, live `KM` <-> `MILE` unit updates, PR history modal state, `AddShoe` `AtomicBoolean` + `Mutex` double-tap prevention, `setDefaultShoe`, `Unretire` preserving `isDefault = false`, and `View Runs` modal resilience on concurrent shoe retire/delete.
  - `DashboardAnalytics` & `ThresholdPaceEstimator`: ISO Mon–Sun week isolation & Sunday/Monday rollover, consistent exclusion of future-dated runs (`> todayEpochDay`) across all aggregates, uncapped percentage vs clamped progress bar, zero/`NaN`/negative weekly goal fail-closed guards, yesterday-grace streaks & multi-run day deduplication, `W4`/`W12`/`Y1` volume buckets including Feb 2024 leap-year and Jan 2026 boundaries, 112-day Monday-aligned heatmap levels (with zero-activity = 0 & outlier scaling), zone-offset calendar shifts, `PMC` `FormStatus` boundaries, and PR-priority threshold estimation (`10K` > `5K` > `HALF_MARATHON` > `1MI` > `1K` > `MARATHON`, excluding `400M` and non-best/negative rows) with `[150.0, 720.0]` sec/km clamping.
  - `DashboardViewModel` & `GeneralSettingsViewModel`: anti-flash `UserSettingsLoadState.Loading` gating, live `KM` <-> `MILE` reformatting (`5:00` -> `7:39` / `30` -> `18.6`) & `KM -> MILE -> KM` zero-drift round-trip, immediate post-toggle input using `pendingUnit`, serialized `Mutex` + `editGen++` rapid typing guards on ASCII-digit `mm:ss` threshold pace and decimal weekly goal (rejecting `"4:+5"`, `"4:60"`, `"0:00"`, `"NaN"`, `"Infinity"`, `"1e309"`, `"-10"`), PR-based threshold pace estimation persisting to DataStore, live `DistanceUnit.MILE` audio cue sync, and `IN_PROGRESS` run exclusion on Dashboard.
  - PR recomputation on run deletion/artifact save, `OnConflictStrategy.ABORT` FK safety, `ShoeRepository` default-shoe concurrency/nonexistent-ID guards, `runId` normalization, `-0.0` normalization, `Locale.ROOT` enum parsing, DataStore `updateSettings`/non-finite clamping.
  - `IN_PROGRESS` crash recovery clamping `movingTimeMs <= elapsedTimeMs`, anchoring `nowMs` without downtime inflation on Resume or Finish & Save, persisting `RunStatus.PAUSED` on recovered finish, and enforcing `segmentIndex` break on crash.
  - Auto-Pause `GpsFilter` pause/resume isolation (zero retroactive `movingTimeMs` inflation or rolling-pace poisoning), stationary `onTick()` auto-pause when GPS stops emitting, no-reported-speed auto-resume, and stale pre-start GPS fix rejection on rapid `Start -> Finish -> Discard -> Start`.
  - `RouteMapProjection` (`project` and `projectPaceSegments`) `segmentIndex` break isolation and `NaN`/non-finite viewport/padding/zoom/pan guards.
  - `RouteChartProjection` & `RunFilterEngine` & `UnitFormatter`: `Locale.ROOT` search/filter/sort (`startedAtMs DESC, id DESC`), `59.6s -> 60s` rounding rollover (`"5:00"` / `"01:00"`) & negative-pace fail-closed formatting, `0`/`1`/`2`-point & stationary/non-finite tracks, PR range clamping across `segmentIndex` breaks, deterministic chart downsampling & `sampleAtFraction` fail-closed bounds/`NaN`/empty/flat/zero-span checks, active-unit split recomputation via `SplitCalculator`, and largest-remainder pace zone percentages summing to `100%` (`0%` on empty) even on invalid `thresholdPaceSecPerKm`.
  - `HistoryViewModel` & `RunDetailViewModel`: anti-flash `UserSettingsLoadState.Loading` gating, automatic clearing of deleted `shoeId` filters, monotonic `loadGen++` stale-load & `deleteRun()`/`updateMetadata()` vs `loadRun()` race safety, delete-failure resilience without stranding UI on `Loading`, invalid/missing `runId` fail-closed `NotFound` state, live `KM` <-> `MILE` switching, blank title fallback, retired shoe preservation/deselection, reactive `shoeName` clearing on shoe delete, cascade deletion promoting next-fastest `isCurrentBest` PRs without `"Run not found"` flicker, and SAF GPX 1.1 export.
  - Atomic `RunRepository.flushActiveRunBatch` Room transaction rollback, `TrackPointEntity` unique `(runId, sequenceIndex)` + `OnConflictStrategy.IGNORE` retry idempotency, and `RunTrackingController` flush error resilience without killing service loops.
  - `VoiceCueSpeaker` lock serialization across `speak`/`setMuted`/`shutdown`/`onDone`/`onError`, focus-denial resilience, mid-utterance `shutdown()` focus cleanup, and `AndroidTtsEngine` init-failure cleanup with zero focus leak.
  - `AudioCueScheduler.restore()` (`DISTANCE`/`TIME`) + `Long` overflow guards, `AudioCueSettingsViewModel` rapid multi-digit custom cadence persistence + negative/empty/overflow validation, `AudioCueQuickPickerDialog` stale error reset, `LiveRunUiState.hasExplicitShoeSelection` `"No shoe"` preservation across ViewModel recreation, and `RunTrackingService` active recording + `IDLE` pause/resume self-stop lifecycle.

## Running Tests & Builds

Run all unit, integration, and Robolectric real-runtime tests:

```bash
./gradlew test
```

Run all Companion Web Portal pure unit & HTTP integration tests:

```bash
node --test web/test/*.test.mjs
```

Run full CI verification (web tests + Android tests + debug & release APKs):

```bash
node --test web/test/*.test.mjs && ./gradlew test assembleDebug assembleRelease
```

Or via Docker Compose (`Dockerfile` + `docker-compose.yml`, pinning Android SDK tool services to `platform: linux/amd64` for Apple Silicon `aapt2` compatibility while keeping `web` native multi-arch, with persistent `gradle-cache` volume):

```bash
docker compose run --rm test
docker compose run --rm build-debug
docker compose run --rm build-release
docker compose run --rm check
docker compose up -d --build web
docker compose config -q
```

Install or test the Mac mini auto-deploy LaunchAgent:

```bash
./scripts/install-mac-autodeploy.sh --dry-run
./scripts/install-mac-autodeploy.sh
./scripts/install-mac-autodeploy.sh --uninstall
```

GitHub Actions (`.github/workflows/ci.yml`) runs `node --test web/test/*.test.mjs` and `./gradlew test assembleDebug assembleRelease --stacktrace` on every `pull_request` and `push` to `main` using Node 22, JDK 21, and explicit Android SDK 35 packages.
