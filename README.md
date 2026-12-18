**LifeLens**

**Description**

LifeLens is an AI-powered mobile application that uses facial recognition to detect a user’s age and dynamically controls app access. It ensures age-appropriate usage by displaying only suitable apps while restricting others, improving digital safety and personalized user experience.

**Features**
 -> Face detection and recognition
 -> Age estimation using AI
 -> Age-based app restriction system
 -> Child safety and parental control support
 -> Dynamic app display based on user age
**Tech Stack**
 -> React.js
 -> Kotlin (Android Development)
 -> AI/ML for face and age detection
**Current implementation (Milestone 1)**
 -> Native Android app in `android/` (Kotlin, Jetpack Compose) acting as Device Owner and suspending apps through `DevicePolicyManager`
 -> FastAPI backend skeleton in `backend/`
 -> Age is estimated as an age group on the device; LifeLens does not identify people or store face templates (see `docs/adr/0004-privacy-and-on-device-inference.md`). Camera and AI work start in Milestone 3.
 -> Status, verified results and known gaps: `docs/Roadmap.md`; setup: `docs/Provisioning.md`
-> Parent PIN, data and recovery: `docs/Privacy.md`, `docs/ThreatModel.md`, `docs/RecoveryRunbook.md`
**Future Scope**
 -> Improve accuracy of age detection
 -> Add advanced parental control settings
 -> Real-time monitoring and alerts
 -> Integration with device security systems
