**LifeLens**

**Description**

LifeLens is an age-aware parental-control app for Android. It restricts app access with Android's own Device Owner enforcement, controlled by a parent PIN. The goal is for an on-device estimate of the user's broad age group to decide which apps are available, with the parent PIN as the fallback; that part is planned and not built yet. LifeLens does not identify people, and age estimation is not legal age verification.

**Features**
 -> Age-based app restriction enforced by Android (built: parent-controlled restrictions; age rules planned)
 -> Parent PIN, recovery code and safe removal (built)
 -> On-device face detection and age-group estimation (planned, Milestones 4-5)
 -> Dynamic app access based on age group, with time-limited unlocks (planned, Milestone 6)
 -> Status of every feature: `docs/Features.md`
**Tech Stack**
 -> Kotlin, Jetpack Compose (Android app, `android/`)
 -> FastAPI, Python 3.12 (backend, `backend/`)
 -> On-device AI/ML for face detection and age-group estimation (planned)
 -> An Expo (React Native) UI prototype is kept locally in `frontend/`; it is not part of this repository
**Current implementation (Milestones 1-2)**
 -> Native Android app in `android/` (Kotlin, Jetpack Compose) acting as Device Owner and suspending apps through `DevicePolicyManager`
 -> Parent PIN checked inside the policy layer, recovery code, and verified removal that lifts every restriction first
 -> FastAPI backend skeleton in `backend/` (`/health` only; the app has no internet access)
 -> No images or face data are ever stored or uploaded (see `docs/adr/0004-privacy-and-on-device-inference.md`). Camera and AI work start in Milestone 4.
 -> Status, verified results and known gaps: `docs/Roadmap.md`; setup: `docs/Provisioning.md`
 -> Parent PIN, data and recovery: `docs/Privacy.md`, `docs/ThreatModel.md`, `docs/RecoveryRunbook.md`
 -> Goals and flows: `docs/ProblemStatement.md`, `docs/Objectives.md`, `docs/UserFlow.md`, `docs/API.md`
**Future Scope**
 -> Improve accuracy of age detection
 -> Add advanced parental control settings
 -> Real-time monitoring and alerts
 -> Integration with device security systems
