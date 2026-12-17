# Testing Strategy

> Kept in sync with every code change per `AGENTS.md`.

## Three-Tier Test Coverage

1. **Pure unit tests:** Fast, deterministic tests covering domain logic, parsers, state machines, and edge cases.
2. **Integration / E2E wiring tests:** End-to-end wiring between pure core, storage/sync, and UI layers.
3. **Real-runtime tests:** Tests exercising the real runtime/engine without mocking away core behavior.

## CI Determinism & Regression Lock-In

- No timing- or speed-dependent assertions.
- Every bug found in QA or production must include a dedicated regression test before merge.

## Running Tests

_Test runner not yet configured._
