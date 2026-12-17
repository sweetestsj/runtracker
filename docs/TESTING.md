# Testing Strategy

> Kept in sync with every code change per `AGENTS.md`.

## Three-Tier Test Coverage

1. **Pure unit tests:** Fast, deterministic JVM tests covering pure domain engines, mappers, parsers, and fail-closed edge cases (`UserSettingsMapperTest`, `DbEnumsTest`, `GpsFilterTest`, `ElevationSmootherTest`, `PolylineEncoderTest`, `AudioCueSchedulerTest`, `CuePhraseFormatterTest`, `SplitCalculatorTest`, `GapCalculatorTest`, `PaceZoneCalculatorTest`, `PersonalRecordDetectorTest`, `RtssCalculatorTest`, `PmcCalculatorTest`, `DomainPurityTest`).
2. **Integration / E2E wiring tests:** End-to-end wiring between pure domain engines (`DomainPipelineIntegrationTest` simulating a 5K+ hilly run with pause/jitter across all 5 domain packages), repositories, DI modules, Room DAOs, DataStore, and Compose navigation (`RunTrackerDatabaseAndRepositoryTest`, `MainActivityHiltTest`, `RunTrackerNavShellTest`).
3. **Real-runtime tests:** Robolectric + real in-memory SQLite Room (`Room.inMemoryDatabaseBuilder`) verifying foreign keys (`CASCADE` and `SET NULL`), SQLite queries, and real `PreferenceDataStoreFactory` file persistence, corruption recovery, and `IOException` anti-flash contracts (`UserSettingsRepositoryTest`).

## CI Determinism & Regression Lock-In

- No timing- or speed-dependent assertions.
- Every bug found in QA or production must include a dedicated regression test before merge.
- `testOptions.unitTests.isIncludeAndroidResources = true` allows Robolectric real-runtime tests to execute inside `./gradlew test` on CI without an emulator.
- `DomainPurityTest` enforces zero `android.*` or `androidx.*` imports across all `domain/` Kotlin sources.
- Regression suites explicitly lock in PR recomputation on run deletion/artifact save, `OnConflictStrategy.ABORT` FK safety, `ShoeRepository` default-shoe concurrency/nonexistent-ID guards, `runId` normalization, `-0.0` normalization, `Locale.ROOT` enum parsing, and DataStore `updateSettings`/non-finite clamping.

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
