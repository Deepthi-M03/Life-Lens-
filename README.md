# LifeLens

An age-aware Android application that controls access to apps using Android's Device Owner
APIs, with on-device computer vision (age-group estimation and liveness) planned for later
milestones.

> **Status: Milestone 1 (Device Owner foundation).** LifeLens can be provisioned as Device Owner
> and can suspend/unsuspend apps through `DevicePolicyManager.setPackagesSuspended`. There is no
> AI and no parent PIN yet, so do not use this build to protect a real device.
> See [docs/Roadmap.md](docs/Roadmap.md) for what is verified and what is not.

## Repository layout

| Path | What |
|---|---|
| `android/` | Native app: Kotlin, Jetpack Compose, Hilt, Room. Modules `app`, `core/*`, `device/*`, `testtarget` |
| `backend/` | FastAPI service (Python 3.12, uv). Health endpoint only in M1 |
| `docs/` | Architecture, tech stack, roadmap, database, provisioning, ADRs (`docs/adr/`) |
| `tools/` | PowerShell scripts: provision / test / de-provision Device Owner on an emulator |
| `frontend/` | Earlier Expo UI prototype, kept as a visual reference only (not part of the build) |
| `datasets/`, `models/` | Local only, git-ignored. Never commit face images or model weights |

## Quick start (Windows)

Prerequisites: Android Studio (its bundled JBR 21 is used for Gradle), Android SDK platform 36,
an API 36 emulator image, and [uv](https://docs.astral.sh/uv/).

```powershell
# Android: unit tests + lint
cd android
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat testDebugUnitTest lintDebug

# Device Owner on an emulator (wipes that AVD's data!) and the real-OS tests
..\tools\provision-emulator.ps1 -WipeAvd Pixel_6
..\tools\run-device-owner-tests.ps1

# Backend
cd ..\backend
uv sync
uv run pytest
```

Read [docs/Provisioning.md](docs/Provisioning.md) before provisioning anything.
