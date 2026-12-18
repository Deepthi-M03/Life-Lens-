# ADR-0004: Privacy and on-device inference

* Status: Accepted (2026-12-17)

## Context

LifeLens will analyse faces, very likely including children's. Facial images and templates are
biometric / special-category data under GDPR, COPPA, India's DPDP Act and similar laws. The
original proposal ran inference in the FastAPI backend.

## Decision

* Face detection, liveness and age-group inference run **on the device**.
* Camera frames are processed in memory and **never written to disk, logged, or uploaded**.
* No face embeddings or face templates are stored in Milestones 1–5 (numbered as planned when
  this was accepted; after the 2026-12-18 renumbering that is Milestones 1–6, up to and including
  time-limited unlock). Any later need (e.g. "is this
  the enrolled parent?") requires a new ADR covering consent, encryption (Keystore) and deletion.
* The audit log records actions and outcomes, never biometric data or per-person age estimates.
* The backend never receives images. It is used for policy sync, audit aggregation and **offline**
  model evaluation on consented, git-ignored datasets (`datasets/`).
* Enforcement never depends on the network.

## Consequences

* Model size and latency are constrained by the device (LiteRT, quantised models).
* Age estimation remains probabilistic: the design uses broad age groups with a confidence
  threshold, and falls back to the parent PIN when uncertain. It is **not** legal age verification.
