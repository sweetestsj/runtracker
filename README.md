# RunTracker

Offline-first Android running tracker built with Kotlin, Jetpack Compose (Material 3), Hilt, Room, DataStore, and Fused Location Services.

## Key Features

- **GPS Run Recording & Crash Recovery:** Foreground location service with accuracy/speed filtering, auto-pause/auto-resume, pause-segment breaks (`segmentIndex`), rolling elevation hysteresis smoothing, and crash-safe Room batching.
- **Voice Audio Cues:** Distance-based or time-based TTS announcements (`KM`/`MILE`) with transient audio-focus ducking and live mid-run cadence/unit updates.
- **Splits, GAP, Pace Zones & PR Detection:** Interpolated kilometer/mile splits, Minetti grade-adjusted pace (`GAP`/`NGP`), 5-zone threshold pace distribution (`Z1`–`Z5`), rTSS, and two-pointer interpolated PR detection (`400m` to `Marathon`).
- **Home Dashboard & Trends Analytics:** Weekly goal progress, streak tracking, `4W`/`12W`/`1Y` volume bars, 16-week activity heatmap, `CTL`/`ATL`/`TSB` Performance Management Chart (`30d`/`90d`/`1Y`), 8-week stacked pace zones, and Personal Records Wall with progression history.
- **Shoes & Gear Rotation:** Default shoe assignment, mileage aggregation across completed runs, `80%`/`100%` retirement warnings, and per-shoe run history.
- **GPX 1.1 Export & Full ZIP Backup/Restore:** Single-run GPX 1.1 export (`<trkseg>` per segment) from Activity Detail and full database + settings ZIP backup/restore (`More` → `Data & Backup`) via Android Storage Access Framework (SAF).
- **Outdoor High-Contrast Light & Dark Themes:** Material 3 light and dark palettes tuned for sunlight and low-light legibility.

## Architecture

RunTracker follows a **pure core, thin shell** architecture:

- `domain/` — 100% pure Kotlin engines (`GpxSerializer`, `BackupCodec`, `RunSessionEngine`, `GpsFilter`, `ElevationSmoother`, `SplitCalculator`, `GapCalculator`, `PaceZoneCalculator`, `PersonalRecordDetector`, `RtssCalculator`, `PmcCalculator`, `ThresholdPaceEstimator`, `DashboardAnalytics`, `TrainingLoadAnalytics`, `ShoeStatsCalculator`, `RouteChartProjection`, `RunFilterEngine`, `UnitFormatter`) with zero `android.*` / `androidx.*` imports.
- `data/` — Room database (`RunEntity`, `TrackPointEntity`, `SplitEntity`, `ShoeEntity`, `PersonalRecordEntity`), DataStore `UserSettingsRepository`, and `BackupRepository` / `RunRepository` / `ShoeRepository` / `AnalyticsRepository`.
- `service/` — Foreground `RunTrackingService`, `RunTrackingController`, and `VoiceCueSpeaker`.
- `ui/` — Jetpack Compose screens, `@HiltViewModel` state holders, and Material 3 navigation shell.

See [`docs/architecture.md`](docs/architecture.md) and [`docs/TESTING.md`](docs/TESTING.md) for full details.

## Local Build & Tests

Requires JDK 21 and Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`).

```bash
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease
```

## Docker Compose Runner

Run unit tests and debug/release builds inside a reproducible JDK 21 + Android SDK 35 container with a persistent `gradle-cache` volume:

```bash
docker compose run --rm test
docker compose run --rm build-debug
docker compose run --rm build-release
docker compose run --rm check
```
