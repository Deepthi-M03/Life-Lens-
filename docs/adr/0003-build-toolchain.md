# ADR-0003: Build toolchain

* Status: Accepted (2026-12-17)

## Context

The development machine has Gradle 9.1.0 and AGP 9.0.x cached (from earlier projects), JDK 25 as
the system `JAVA_HOME`, and Android Studio's JBR 21. Installing additional software requires
explicit approval.

## Decision

* **Gradle 9.1.0** (wrapper JAR verified against Gradle's published SHA-256; distribution checksum
  pinned in `gradle-wrapper.properties`).
* **AGP 9.0.1**, the newest line compatible with that Gradle, so no new Gradle distribution is
  downloaded. Built-in Kotlin (KGP 2.2.10); Compose compiler plugin pinned to the same version.
* **JDK 21** for the Gradle daemon (`gradle/gradle-daemon-jvm.properties`), i.e. Android Studio's JBR.
* compileSdk/targetSdk **36** (installed), minSdk **29**.
* AndroidX versions chosen to be compatible with compileSdk 36.

## Consequences

* Moving to AGP 9.5.x (current) requires a newer Gradle distribution: a deliberate, approved
  upgrade later.
* Libraries that require compileSdk 37 cannot be adopted until SDK platform 37 is installed.
