# RunTracker — Development Principles & Operating Disciplines

> Ported from `chessmate`. All agents and contributors working in this repository must follow these principles.

## 1. Core Engineering & Architecture Principles

- **Pure core, thin shell:** Keep domain logic, scoring, state machines, and data transforms in pure, deterministic, side-effect-free modules (no DOM, network, or storage inside) so they run in `<1 ms` and are exhaustively testable.
- **Instant deterministic baseline, async enhancement:** Deliver immediate deterministic results first (`0 ms`, zero extra compute/API calls); treat network, LLM, or heavy compute as cancellable, non-blocking upgrades with graceful fallbacks.
- **Concurrency & race safety:** Guard every async flow with monotonic generation counters (`gen++`)—including cache-hit fast paths—so stale or superseded promises can never overwrite or clear newer state.
- **Idempotent UI & clean layering:** Never emit redundant DOM/render writes on unchanged state (use signature/equality checks to prevent observer loops); isolate visual layers cleanly, keep overlays non-blocking (`pointer-events: none` where appropriate), respect `prefers-reduced-motion`, and clamp layouts to the viewport.
- **Anti-flash startup & live sync:** Guard async-loaded settings so defaults never flash before storage resolves, sync live setting/language changes across tabs with zero extra compute calls, and migrate legacy persisted values cleanly for backwards compatibility.
- **Preserve defaults & contracts:** Never change user-facing defaults or break existing behavior unless explicitly requested. Fail closed on invalid/untrusted inputs—never throw from parsers or helpers.

## 2. Testing & Quality Bar

- **Three-tier test coverage:** Every feature or fix ships with:
  1. Fast pure unit tests
  2. Integration / E2E wiring tests
  3. Real-runtime tests (do not mock away the core engine/runtime)
- **CI determinism:** Avoid fragile timing or speed-dependent assertions; tests must pass reliably across both local and CI runners.
- **Regression lock-in:** Every bug found in QA or production gets a dedicated regression test reproducing the exact failure before merging.
- **Docs in the same PR:** Keep `docs/architecture.md` and `docs/TESTING.md` updated in the same PR as the code change.

## 3. Workflow, Roles & Model Routing

- **GitHub as shared state:** Track work in GitHub Issues (`status:ready` → `status:in-progress` → `status:in-review` → `status:done`). Never push directly to `main`; use small, focused feature branches (`issue-<n>-<slug>`) and non-draft PRs with `Closes #<n>`.
- **Role separation + Adversarial QA:** Separate **Dev**, **Reviewer**, **Adversarial QA**, and **Merger**.
  - **Adversarial QA** actively probes edge cases, symmetry, concurrency/cache races, and real-runtime behavior—not just happy paths.
  - Both **Reviewer** (`reviewer:approved`) and **QA** (`qa:approved`) must explicitly approve on the PR before merge.
- **Gemini-only model routing (cost/quota hygiene):**
  - **`pro`** for Dev and Adversarial QA on core logic, algorithms, state machines, and concurrency-sensitive PRs.
  - **`flash`** for Reviewer (all PRs), Merger, and pure UI/polish PRs (batch small related UI tweaks into 1 PR with a combined Review+QA pass).

## 4. Merge Governance (Human-on-the-Loop by Default)

- **Default (Human-on-the-loop):** The `merger` subagent (`flash`) automatically squash-merges each PR and deletes its branch **only** after verifying all 5 gates:
  1. PR is `OPEN` and non-draft
  2. Both `reviewer:approved` AND `qa:approved` labels are present
  3. Zero `:changes` labels (`reviewer:changes`, `qa:changes`)
  4. PR is mergeable (no conflicts)
  5. All required CI checks are green
  After merge, close/label linked issues `status:done` and sync local `main`.
- **Opt-in Human-in-the-loop:** If the user says `"hold for review"` or `"don't auto-merge"`, skip `merger` and present the approved, green-CI PR for the user to merge.

## 5. Auto-Deploy + Auto-Merge + Live-Verification Discipline

- **Local verification first:** Verify every change locally (`node --test web/test/*.test.mjs`, `docker compose config -q`, and `./gradlew test` / `assembleDebug` when applicable) before opening or updating a PR.
- **PR & Auto-Merge:** Push to a focused feature branch (`issue-<n>-<slug>`), open a non-draft PR with `Closes #<n>`, and auto-merge only after all 5 gates in Section 4 pass (including green CI).
- **Mandatory Live-Site Verification after every merge:** After every merge to `main`, poll the live RunTracker URL every **60 seconds** for up to **30 minutes**, verifying:
  1. HTTP `200` on both the health endpoint (`/runtracker/healthz`) and homepage (`/runtracker/`).
  2. Change-specific proof — e.g., `/runtracker/healthz` returns the expected deployed `buildSha` matching the merged commit short SHA (plus any new route/content checks relevant to the PR).
- **Fail-and-fix loop:** If live-site verification fails or times out, diagnose the root cause (e.g., inspect `~/Library/Logs/runtracker-autodeploy.log`, container status, or build errors), push a fix PR through the same flow, and report completion **only once live verification passes**.

## 6. Communication

- Keep updates concise and concrete (issue/PR links, commit SHAs, test counts, real findings).
- **End EVERY message with a very concise `Action needed from you:` line with links where applicable.**
