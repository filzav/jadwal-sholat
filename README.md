# Jadwal Shalat

Android Studio / IntelliJ Platform plugin that displays official Indonesian prayer times (**Kementerian Agama RI**) and sends configurable reminders before each prayer and when prayer time begins.

Schedule data comes from **Bimas Islam / Kementerian Agama RI** via the [myQuran v2 API](https://api.myquran.com/), the same data source used by [Sholat Reminder](https://github.com/adityaputra11/sholat-reminder) for VS Code by Aditya Putra Pratama.

---

## Features

- **Status-bar countdown** to the next prayer, with optional compact mode (hides seconds when > 15 minutes remain) and optional city name toggle
- **Automatic Indonesian timezone handling (WIB / WITA / WIT)** derived from the selected city's province (`Asia/Jakarta`, `Asia/Makassar`, `Asia/Jayapura`)
- **Configurable reminder notifications** (default **−15**, **−10**, **−5** minutes, customizable from 1 to 120 minutes) plus sticky on-time notifications when prayer starts
- **Tool Window** with today's Subuh, Terbit, Dzuhur (*Jumu'ah* on Fridays), Ashar, Maghrib, Isya, live progress bar, plus optional Imsak, Dhuha, and Hijri date
- **Fast city search** across all Indonesian kabupaten/kota published by Kemenag
- **Offline resilience**: Non-roamable daily cache (`jadwalShalatCache.xml`), automatic midnight rollover, and exponential backoff retry
- **IDE-native networking**: Respects Android Studio HTTP proxy, custom trusted CAs, and instant request cancellation

> Notifications cover **Subuh, Dzuhur, Ashar, Maghrib, and Isya**. Imsak, Terbit, and Dhuha are displayed in the schedule only. Default city: **KOTA JAKARTA** (`1301`).

---

## Architecture Overview

```mermaid
flowchart LR
    UI["Status Bar & Tool Window (EDT)"] <-->|Atomic uiSnapshot & MessageBus| COORD["PrayerCoordinator"]
    ACT["Actions & Settings"] --> COORD
    COORD --> REPO["PrayerScheduleRepository"]
    COORD --> TRACK["PrayerReminderTracker"]
    COORD --> FMT["PrayerDisplayFormatter"]
    REPO --> CLIENT["MyQuranClient (HttpRequests)"]
    CLIENT -->|HTTPS| API["api.myquran.com (Kemenag RI)"]
    COORD --> STORE["Settings + Non-Roamable Cache"]
```

For full component diagrams, sequence flows, threading rules, and security invariants, see **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

---

## Documentation

| Guide | Description |
| :--- | :--- |
| **[Architecture Guide](docs/ARCHITECTURE.md)** | Module breakdown, Mermaid component/sequence/tick diagrams, concurrency model, and security invariants |
| **[API & Data Contracts](docs/API.md)** | myQuran v2 endpoints, JSON schemas, WIB/WITA/WIT mapping rules, retry backoff, and `plugin.xml` extension contracts |
| **[Developer Setup & Testing](docs/SETUP.md)** | Cross-platform setup (Windows/macOS/Linux), `local.properties`, Gradle tasks, 49-test suite overview, and troubleshooting |

---

## Quick Start

Requirements: **JDK 21** and **Android Studio 2025.1+** (optional if letting Gradle download the fallback IDE version).

```bash
# Run all 49 unit, integration, and platform E2E tests
./gradlew test

# Launch sandbox Android Studio with the plugin installed
./gradlew runIde

# Build installable plugin zip (build/distributions/jadwal-shalat-1.0.2.zip)
./gradlew buildPlugin
```

On Windows PowerShell or to point to a local Android Studio install via `local.properties`, see **[docs/SETUP.md](docs/SETUP.md)**.

---

## Commands & Settings

Open **Find Action** (`Ctrl+Shift+A` / `Cmd+Shift+A`) or **Tools → Jadwal Shalat**:

| Action | Description |
| :--- | :--- |
| `Jadwal Shalat: Search Indonesian City` | Search and select a kabupaten/kota (type to filter) |
| `Jadwal Shalat: Refresh Schedule` | Force-reload today's and tomorrow's schedule |
| `Jadwal Shalat: Toggle City Name` | Show or hide the city name in the status bar |
| `Jadwal Shalat: Mute/Unmute Reminders` | Enable or mute prayer-time notifications |
| `Jadwal Shalat: Preview Reminder Popup` | Show a sample sticky reminder popup |

Configure city, display options, and reminder offsets under **Settings → Tools → Jadwal Shalat**.

---

## License

[MIT](LICENSE)
