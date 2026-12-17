# Architecture

> Kept in sync with every code change per `AGENTS.md`.

## Principles

- **Pure core, thin shell:** Domain logic, calculations, state machines, and parsers live in pure, deterministic, side-effect-free modules (`<1 ms`, no DOM/network/storage).
- **Instant deterministic baseline, async enhancement:** Immediate deterministic outputs first; async/network enhancements are cancellable and guarded with monotonic generation counters (`gen++`).
- **Idempotent UI & clean layering:** Avoid redundant renders on unchanged state; isolate layers and clamp layouts to the viewport.

## Modules

_No application modules implemented yet._
