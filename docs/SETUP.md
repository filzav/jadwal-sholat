# Developer Setup & Testing Guide

## Prerequisites

- **JDK 21** (Kotlin toolchain targets JVM 21; Gradle 9.0.0 wrapper requires JDK 17+ to launch)
- **Android Studio 2025.1+** (build `251`–`262.*`), optional if you let Gradle download `platformVersion` automatically
- **Git**

---

## 1. Clone & Configure Local IDE (Optional)

```bash
git clone https://github.com/filzav/jadwal-sholat.git
cd jadwal-sholat
```

By default, Gradle downloads the fallback Android Studio version defined by `platformVersion` in `gradle.properties`. To build faster against your local Android Studio installation, create a `local.properties` file in the project root (already ignored by Git):

**Windows (`local.properties`):**
```properties
localIdePath=C:\\Program Files\\Android\\Android Studio
```

**macOS (`local.properties`):**
```properties
localIdePath=/Applications/Android Studio.app/Contents
```

**Linux (`local.properties`):**
```properties
localIdePath=/opt/android-studio
```

You can also pass it per command via `-PlocalIdePath=...` without creating `local.properties`.

---

## 2. Build, Run & Package Commands

### macOS / Linux

```bash
# Run all unit, integration, and platform E2E tests
./gradlew test

# Launch a sandbox Android Studio instance with the plugin installed
./gradlew runIde

# Build an installable plugin archive (build/distributions/jadwal-shalat-*.zip)
./gradlew buildPlugin
```

### Windows (PowerShell)

If `java` is not on your `PATH`, point `JAVA_HOME` to a JDK 21 installation or Android Studio's bundled JBR:

```powershell
# Example using Android Studio's bundled JBR or a local JDK 21
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"

# Run full test suite
.\gradlew.bat test "-PlocalIdePath=C:\Program Files\Android\Android Studio"

# Build installable plugin zip
.\gradlew.bat buildPlugin "-PlocalIdePath=C:\Program Files\Android\Android Studio"

# Launch sandbox IDE
.\gradlew.bat runIde "-PlocalIdePath=C:\Program Files\Android\Android Studio"
```

---

## 3. Installing the Built Plugin

1. Run `buildPlugin`.
2. Open Android Studio → **Settings** (`Ctrl+Alt+S` / `Cmd+,`) → **Plugins**.
3. Click the gear icon (**⚙️**) → **Install Plugin from Disk…**.
4. Select `build/distributions/jadwal-shalat-1.0.2.zip` and restart Android Studio.

---

## 4. Test Suite Overview

The project includes **49 automated tests** across 6 suites covering pure domain logic, concurrency, embedded HTTP integration, and real IntelliJ Platform E2E checks:

| Test Suite | Type | What It Verifies |
| :--- | :--- | :--- |
| `PrayerTimeUtilsTest` (18) | Unit | Countdown/compact formatting, offset triggers, sleep minute capping, WIB/WITA/WIT province mapping, schedule validation & fingerprint, out-of-range Hijri safety, progress calculation |
| `MyQuranClientTest` (6) | Unit | `cityId`/`isoDate` validation, path traversal rejection, HTTPS redirect allowlist, bounded stream limit, payload parsing |
| `JadwalShalatSettingsAndCacheTest` (5) | Unit + Concurrency | Defensive `getState()` copies, `loadState()` sanitization, partial city updates, multi-thread stress safety, `JadwalShalatCache` |
| `PrayerNotifierAndBundleTest` (3) | Unit | Severity mapping (`WARNING` vs `INFORMATION`), balloon HTML escaping, `ChoiceFormat` singular/plural bundle messages |
| `PrayerCoordinatorTest` (12) | Unit + Concurrency | Deterministic clock-driven `tick()`, reminders & on-time grace period, midnight rollover (online & offline stale recovery), transient tomorrow cache preservation, WIT cross-midnight date adjustment, `changeCity` vs `refreshSync` race (`fetchGeneration`), EDT broadcast deduplication |
| `PluginPlatformIntegrationTest` (5) | IntelliJ Platform E2E + HTTP Integration | `plugin.xml` registration, `ToggleCityNameAction` & `ToggleRemindersAction`, `JadwalShalatConfigurable` apply/reset/isModified lifecycle, `PrayerStatusBarWidget` creation/disposal, and `MyQuranClient` against a live embedded `HttpServer` (200, 500, oversize body, host block, `ProgressIndicator` cancellation) |

Run a specific test class:

```bash
./gradlew test --tests "id.jadwalshalat.service.PrayerCoordinatorTest"
```

---

## 5. Compiler & Code Quality Guardrails

`build.gradle.kts` enables strict Kotlin compiler checks:

```kotlin
kotlin {
    jvmToolchain(21)
    compilerOptions {
        allWarningsAsErrors.set(true)
        extraWarnings.set(true)
    }
}
```

Any unused variable/parameter, unchecked cast, or deprecation warning fails the build immediately.

---

## 6. Troubleshooting

- **`JAVA_HOME is set to an invalid directory`**: Ensure `JAVA_HOME` points to the JDK root directory (not the `bin` subfolder).
- **Build fails behind a corporate proxy**: Configure proxy settings in `~/.gradle/gradle.properties` for Gradle; at runtime, the plugin automatically uses Android Studio's **Settings → Appearance & Behavior → System Settings → HTTP Proxy** and **Server Certificates**.
- **Stale cached schedule during development**: Delete `jadwalShalatCache.xml` from your sandbox IDE's `options/` directory or click **Jadwal Shalat: Refresh Schedule**.
- **Configuration cache issues after editing `build.gradle.kts`**: Run with `--no-configuration-cache` or `--rerun-tasks` once to verify clean state.
