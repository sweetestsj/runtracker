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
- **Companion Web Portal & APK Hub (`web/`):** Zero-dependency Node 22 server providing one-tap Android APK downloads (`app-debug.apk`, `app-release-unsigned.apk`) and a 100% client-side GPX 1.1 & `backup.json` route/metrics viewer, supporting dual `/runtracker/` (Tailscale Funnel) and `/` paths.

## Architecture

RunTracker follows a **pure core, thin shell** architecture:

- `domain/` — 100% pure Kotlin engines (`GpxSerializer`, `BackupCodec`, `RunSessionEngine`, `GpsFilter`, `ElevationSmoother`, `SplitCalculator`, `GapCalculator`, `PaceZoneCalculator`, `PersonalRecordDetector`, `RtssCalculator`, `PmcCalculator`, `ThresholdPaceEstimator`, `DashboardAnalytics`, `TrainingLoadAnalytics`, `ShoeStatsCalculator`, `RouteChartProjection`, `RunFilterEngine`, `UnitFormatter`) with zero `android.*` / `androidx.*` imports.
- `data/` — Room database (`RunEntity`, `TrackPointEntity`, `SplitEntity`, `ShoeEntity`, `PersonalRecordEntity`), DataStore `UserSettingsRepository`, and `BackupRepository` / `RunRepository` / `ShoeRepository` / `AnalyticsRepository`.
- `service/` — Foreground `RunTrackingService`, `RunTrackingController`, and `VoiceCueSpeaker`.
- `ui/` — Jetpack Compose screens, `@HiltViewModel` state holders, and Material 3 navigation shell.
- `web/` — Zero-dependency Node 22 companion portal (`web/lib/router.mjs`, `web/lib/gpxSummary.mjs`, `web/server.mjs`, `web/public/`).

See [`docs/architecture.md`](docs/architecture.md) and [`docs/TESTING.md`](docs/TESTING.md) for full details.

## Local Build & Tests

Requires JDK 21, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`, plus `build-tools;34.0.0` for AGP 8.7.3), and Node 22 for web tests.

```bash
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease
node --test web/test/*.test.mjs
```

## Docker Compose Runner & Companion Web Portal (Mac mini + Tailscale Funnel)

Run unit tests and build Android APKs inside a reproducible `linux/amd64` JDK 21 + Android SDK 35 container (`runtracker-android-sdk:latest` with `build-tools;34.0.0` + `build-tools;35.0.0` and persistent `gradle-cache` volume—pinned to `linux/amd64` so AGP 8.7.3's `x86_64`-only `aapt2` works on Apple Silicon hosts), then serve the native multi-arch Companion Web Portal & APK Hub behind Tailscale Funnel at `/runtracker`:

```bash
cd ~/projects
git clone https://github.com/sweetestsj/runtracker.git
cd runtracker
docker compose run --rm build-debug
docker compose up -d --build
tailscale funnel --bg --set-path=/runtracker http://127.0.0.1:4475
tailscale funnel status
```

Default host/container port `4475` is derived deterministically from the project name (`4000 + (sha256("runtracker")[0..1] % 3000) = 4475`) to avoid local port collisions without requiring a `.env` file (still overridable via `RUNTRACKER_PORT`).

Additional Docker Compose commands:

```bash
docker compose run --rm test
docker compose run --rm build-release
docker compose run --rm check
```

### Mac mini Auto-Deploy (`launchd`)

Keep the Companion Web Portal automatically synced with `origin/main` every 60 seconds using the idempotent macOS LaunchAgent (`com.runtracker.autodeploy`):

```bash
# Install & start (1-line command from ~/projects/runtracker)
./scripts/install-mac-autodeploy.sh

# Uninstall cleanly
./scripts/install-mac-autodeploy.sh --uninstall
```

- `scripts/mac-auto-deploy.sh` runs with a `launchd`-safe `PATH`, exits `0` silently when the repo directory or `docker info` isn't ready (e.g., right after reboot before Colima starts), guards against overlapping runs with an atomic lock directory (reclaiming stale dead-PID locks), fetches `origin/main`, fast-forward pulls only when `HEAD != origin/main`, and runs `BUILD_SHA=<short-sha> docker compose up -d --build --force-recreate` with timestamped SHA logs.
- Logs: `~/Library/Logs/runtracker-autodeploy.log`
- Plist: `~/Library/LaunchAgents/com.runtracker.autodeploy.plist` (`RunAtLoad=true`, `StartInterval=60`)
- Live deploy verification: `GET /runtracker/healthz` (and `GET /healthz`) returns `{ "status": "ok", "basePath": "/runtracker", "buildSha": "<short-sha>" }` (`dev` when `BUILD_SHA` is unset).
- On Linux/CI, use `--dry-run` or `RUNTRACKER_SKIP_LAUNCHCTL=1` to test plist generation without calling macOS `launchctl`.
