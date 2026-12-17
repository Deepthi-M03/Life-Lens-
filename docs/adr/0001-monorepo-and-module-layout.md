# ADR-0001: Monorepo and Android module layout

* Status: Accepted (2026-12-17)

## Context

LifeLens has a native Android app, a Python backend, and documentation that must evolve
together. An earlier Expo/React Native prototype exists in `frontend/`.

## Decision

* One repository: `android/`, `backend/`, `docs/`, `tools/`. `frontend/` is kept untouched as a
  UI reference and is not built.
* Android modules: `:app`, `:core:common`, `:core:database`, `:device:policy`,
  `:device:inventory`, `:testtarget`. Feature modules are added only when they hold real code.
* Library modules are **plain Kotlin with no DI framework**. All Hilt wiring lives in
  `:app/di/AppModule`. This keeps OS wrappers testable with Robolectric and free of Hilt.
* `datasets/` and `models/` are git-ignored.

## Consequences

* Adding a dependency to a library class means adding a `@Provides` in `AppModule`.
* The native app replaces the Expo prototype; the OS-level features (Device Owner) need native
  code anyway.
