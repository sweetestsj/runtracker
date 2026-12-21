# RunTracker

Offline-first Android running tracker built with Kotlin, Jetpack Compose (Material 3), Hilt, Room, DataStore, and Fused Location Services.

## Key Features

- **GPS Run Recording & Crash Recovery:** Foreground location service with accuracy/speed filtering, auto-pause/auto-resume, pause-segment breaks (`segmentIndex`), rolling elevation hysteresis smoothing, and crash-safe Room batching.
- **Voice Audio Cues:** Distance-based (with default-ON first-500m pacing ramp) or time-based TTS announcements (`KM`/`MILE`) with short pause phrasing, Male/Female voice & tone varieties, offline custom voice packs, and transient audio-focus ducking.
- **Splits, GAP, Pace Zones & PR Detection:** Interpolated kilometer/mile splits, Minetti grade-adjusted pace (`GAP`/`NGP`), 5-zone threshold pace distribution (`Z1`–`Z5`), rTSS, and two-pointer interpolated PR detection (`400m` to `Marathon`).
- **Home Dashboard & Trends Analytics:** Weekly goal progress, streak tracking, `4W`/`12W`/`1Y` volume bars, 16-week activity heatmap, `CTL`/`ATL`/`TSB` Performance Management Chart (`30d`/`90d`/`1Y`), 8-week stacked pace zones, and Personal Records Wall with progression history.
- **Shoes & Gear Rotation:** Default shoe assignment, mileage aggregation across completed runs, `80%`/`100%` retirement warnings, and per-shoe run history.
- **GPX 1.1 Export & Full ZIP Backup/Restore:** Single-run GPX 1.1 export (`<trkseg>` per segment) from Activity Detail and full database + settings ZIP backup/restore (`More` → `Data & Backup`) via Android Storage Access Framework (SAF).
- **Outdoor High-Contrast Light & Dark Themes:** Material 3 light and dark palettes tuned for sunlight and low-light legibility.
- **Companion Web Portal, APK Hub & Voice Admin (`web/`):** Zero-dependency Node 22 server providing one-tap Android APK downloads (`app-debug.apk`, `app-release-unsigned.apk`), custom offline voice pack downloads, a token-protected `/runtracker/admin` personnel & voice removal console, and a 100% client-side GPX 1.1 & `backup.json` viewer, supporting dual `/runtracker/` (Tailscale Funnel) and `/` paths.

## Architecture

RunTracker follows a **pure core, thin shell** architecture:

- `domain/` — 100% pure Kotlin engines (`GpxSerializer`, `BackupCodec`, `RunSessionEngine`, `GpsFilter`, `ElevationSmoother`, `SplitCalculator`, `GapCalculator`, `PaceZoneCalculator`, `PersonalRecordDetector`, `RtssCalculator`, `PmcCalculator`, `ThresholdPaceEstimator`, `DashboardAnalytics`, `TrainingLoadAnalytics`, `ShoeStatsCalculator`, `RouteChartProjection`, `RunFilterEngine`, `UnitFormatter`, `AudioCueScheduler`, `CuePhraseFormatter`, `VoiceProfileSelector`, `VoicePackManifest`, `VoiceClipSequencePlanner`) with zero `android.*` / `androidx.*` imports.
- `data/` — Room database (`RunEntity`, `TrackPointEntity`, `SplitEntity`, `ShoeEntity`, `PersonalRecordEntity`), DataStore `UserSettingsRepository`, `VoicePackRepository`, and `BackupRepository` / `RunRepository` / `ShoeRepository` / `AnalyticsRepository`.
- `service/` — Foreground `RunTrackingService`, `RunTrackingController`, `VoiceCueSpeaker`, and `VoiceClipPlayer`.
- `ui/` — Jetpack Compose screens, `@HiltViewModel` state holders, and Material 3 navigation shell.
- `web/` — Zero-dependency Node 22 companion portal (`web/lib/router.mjs`, `web/lib/gpxSummary.mjs`, `web/lib/adminAuth.mjs`, `web/lib/voicePacks.mjs`, `web/server.mjs`, `web/public/`).

See [`docs/architecture.md`](docs/architecture.md) and [`docs/TESTING.md`](docs/TESTING.md) for full details.

## Local Build & Tests

Requires JDK 21, Android SDK 35 (`platforms;android-35`, `build-tools;35.0.0`, plus `build-tools;34.0.0` for AGP 8.7.3), and Node 22 for web tests.

```bash
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease
node --test web/test/*.test.mjs
```

## Companion Web Portal & APK Hub (Mac mini + Tailscale Funnel)

GitHub Actions (`.github/workflows/ci.yml`) automatically runs tests, builds both `app-debug.apk` and `app-release-unsigned.apk`, and publishes them with `apk-sha.txt` to the rolling `latest` GitHub Release on every push to `main`. Mac mini hosts do **not** need local Android SDK Docker builds (avoiding Colima `linux/amd64` `aapt2` issues): just run the native multi-arch Companion Web Portal behind Tailscale Funnel at `/runtracker`, and `scripts/mac-auto-deploy.sh` automatically downloads new APKs into `./app/build/outputs/apk/` (which `web` mounts read-only at `/apks:ro`):

```bash
cd ~/projects
git clone https://github.com/sweetestsj/runtracker.git
cd runtracker
docker compose up -d --build web
tailscale funnel --bg --set-path=/runtracker http://127.0.0.1:4475
tailscale funnel status
```

Default host/container port `4475` is derived deterministically from the project name (`4000 + (sha256("runtracker")[0..1] % 3000) = 4475`) to avoid local port collisions without requiring a `.env` file (still overridable via `RUNTRACKER_PORT`).

Optional local Docker Android SDK commands (for `linux/amd64` or BuildKit hosts that want to run Gradle inside Docker):

```bash
docker compose run --rm test
docker compose run --rm build-debug
docker compose run --rm build-release
docker compose run --rm check
```

### Mac mini Auto-Deploy & APK Auto-Sync (`launchd`)

Keep both the Companion Web Portal and the served APKs automatically synced with `origin/main` every 60 seconds using the idempotent macOS LaunchAgent (`com.runtracker.autodeploy`):

```bash
# Install & start (1-line command from ~/projects/runtracker)
./scripts/install-mac-autodeploy.sh

# Uninstall cleanly
./scripts/install-mac-autodeploy.sh --uninstall
```

- `scripts/mac-auto-deploy.sh` runs with a `launchd`-safe `PATH`, exits `0` silently when the repo directory or `docker info` isn't ready (e.g., right after reboot before Colima starts), guards against overlapping runs with an atomic lock directory (reclaiming stale dead-PID locks), fetches `origin/main`, fast-forward pulls only when `HEAD != origin/main`, and runs `BUILD_SHA=<short-sha> docker compose up -d --build --force-recreate` with timestamped SHA logs.
- On every tick (even when `HEAD == origin/main`, since CI publishes APKs ~2–3 minutes after `main` updates), it checks `${RUNTRACKER_APK_RELEASE_BASE_URL}/apk-sha.txt` (default `https://github.com/sweetestsj/runtracker/releases/download/latest`; set to `""` to disable) whenever `app-debug.apk` is missing or the recorded SHA in `.git/runtracker-apk-sha` doesn't match `HEAD`. Once published (or immediately to bootstrap when no local APK exists), it atomically downloads `app-debug.apk` (and best-effort `app-release-unsigned.apk`) with mode `0644` into `app/build/outputs/apk/` for zero-downtime serving, retrying silently on `404` or transient errors.
- Logs: `~/Library/Logs/runtracker-autodeploy.log`
- Plist: `~/Library/LaunchAgents/com.runtracker.autodeploy.plist` (`RunAtLoad=true`, `StartInterval=60`)
- Live deploy verification: `GET /runtracker/healthz` (and `GET /healthz`) returns `{ "status": "ok", "basePath": "/runtracker", "buildSha": "<short-sha>" }` (`dev` when `BUILD_SHA` is unset).
- On Linux/CI, use `--dry-run` or `RUNTRACKER_SKIP_LAUNCHCTL=1` to test plist generation without calling macOS `launchctl`.

## Offline Custom Voice Packs (Mac mini Generator + Voice Admin)

Generate self-hosted, pre-synthesized offline voice packs on Apple Silicon (`f5-tts` or `chatterbox` on MPS with CPU fallback, or zero-ML `dry-run` for CI/testing). Output packs are written atomically to `./voice_packs/` (mounted into the Companion Web container at `/voice_packs:rw`):

```bash
# Dry-run smoke test (Python 3.9+ stdlib only, zero ML dependencies)
python3 scripts/generate-voice-pack.py \
  --person "Alex Kim" \
  --name "Coach Alex" \
  --engine dry-run \
  --out-dir ./voice_packs

# F5-TTS local voice cloning (Apple Silicon MPS)
python3 scripts/generate-voice-pack.py \
  --person "Alex Kim" \
  --name "Coach Alex" \
  --sample /path/to/sample.wav \
  --ref-text "Exact transcript of the sample recording" \
  --engine f5-tts \
  --out-dir ./voice_packs
```

- Raw `--sample` audio files are **never** copied into `./voice_packs/` unless you explicitly pass `--store-sample` (if stored, they are tracked inside `<packId>.meta.json` and removed when deleted via Voice Admin).
- Download `.zip` packs from the **Custom Voice Packs** card on `/runtracker/` and import them in Android under `More` → `Audio Cue Settings` → **Import Voice Pack (.zip)**.
- Manage or permanently delete voices/personnel at **`/runtracker/admin`** (e.g. `https://<your-host>/runtracker/admin`). Set `RUNTRACKER_ADMIN_TOKEN` (minimum 8 chars) before running `docker compose up -d --build web`; when unset/short, all admin endpoints fail closed with `403` so public Tailscale Funnel traffic cannot view or mutate personnel data:

```bash
RUNTRACKER_ADMIN_TOKEN='your-strong-random-token' docker compose up -d --build web
```
