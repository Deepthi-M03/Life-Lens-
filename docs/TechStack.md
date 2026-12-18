# Tech stack

Versions are pinned in `android/gradle/libs.versions.toml` and `backend/uv.lock`; this page explains
the choices. Every version was checked against Google Maven / Maven Central when it was chosen.

## Android

| Area | Choice | Notes |
|---|---|---|
| Language | Kotlin 2.2.10 | Provided by AGP 9's built-in Kotlin support |
| Build | AGP 9.0.1, Gradle 9.1.0 | Gradle daemon pinned to JDK 21 (`gradle/gradle-daemon-jvm.properties`) |
| SDK | compileSdk / targetSdk 36, **minSdk 29** | Android 10+ |
| UI | Jetpack Compose (BOM 2026.02.00), Material 3, Navigation Compose | |
| DI | Hilt 2.59.2 (KSP 2.3.16) | Only `:app` depends on Hilt |
| Persistence | Room 2.8.4 | Schemas exported to `core/database/schemas/` |
| OS APIs | DevicePolicyManager, PackageManager, UsageStatsManager, AppOpsManager | |
| Tests | JUnit 4, Robolectric 4.18.1, Turbine, kotlinx-coroutines-test, AndroidX Test | |

### JDK

The system `JAVA_HOME` on the development machine points at JDK 25. Gradle must run on
**Android Studio's bundled JBR 21**:

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
```

Android Studio uses its JBR automatically. `gradle-daemon-jvm.properties` makes a build started
with the wrong JDK fail fast instead of behaving subtly differently.

## Backend

| Area | Choice |
|---|---|
| Runtime | Python 3.12 (uv-managed; the system default 3.15 is too new for OpenCV/NumPy wheels) |
| Framework | FastAPI, Uvicorn, pydantic-settings |
| CV (M2+) | opencv-python-headless, NumPy |
| DB (M6+) | SQLAlchemy 2 + Alembic; SQLite for development, PostgreSQL for production |
| Quality | pytest, httpx, ruff |

## Planned (not yet added)

CameraX, ML Kit face detection, LiteRT (on-device age-group model), WorkManager.
