# Architecture Guide

This document explains how the **Jadwal Shalat** Android Studio plugin is structured, how data flows across threads, and why key concurrency and security invariants exist.

## High-Level Component Architecture

```mermaid
flowchart TD
    subgraph UI["UI & Actions (EDT / BGT)"]
        SB["PrayerStatusBarWidget"]
        TW["PrayerToolWindowFactory + PrayerSchedulePanel"]
        CFG["JadwalShalatConfigurable"]
        ACT["Actions (SearchCity, Refresh, Toggle*, Preview)"]
        NOTIF["PrayerNotifier"]
    end

    subgraph CORE["Core Service Layer"]
        COORD["PrayerCoordinator (APP Service)"]
        REPO["PrayerScheduleRepository"]
        TRACK["PrayerReminderTracker"]
        FMT["PrayerDisplayFormatter"]
        BUS["PrayerScheduleListener.TOPIC (MessageBus)"]
    end

    subgraph DATA["Persistence & Network"]
        SET["JadwalShalatSettings (jadwalShalat.xml)"]
        CACHE["JadwalShalatCache (jadwalShalatCache.xml, Non-Roamable)"]
        API["MyQuranClient (IntelliJ HttpRequests)"]
        REMOTE["api.myquran.com (Kemenag RI)"]
    end

    subgraph UTIL["Pure Domain & Policies"]
        UTILS["PrayerTimeUtils"]
        TZ["IndonesianTimeZones (WIB / WITA / WIT)"]
        POL["ReminderPolicy"]
        MOD["PrayerModels (DailySchedule, ParsedSchedule, PrayerType)"]
    end

    SB -->|reads uiSnapshot| COORD
    TW -->|reads uiSnapshot & visibility| COORD
    CFG -->|draft & apply| COORD
    ACT -->|changeCity / refreshSync / refreshDisplay| COORD
    BUS -->|onUpdated on EDT| SB
    BUS -->|onUpdated on EDT| TW

    COORD -->|emits updates| BUS
    COORD -->|shows balloons| NOTIF
    COORD --> REPO
    COORD --> TRACK
    COORD --> FMT
    COORD --> SET
    COORD --> CACHE

    REPO --> API
    REPO --> UTILS
    TRACK --> POL
    FMT --> UTILS
    UTILS --> TZ
    UTILS --> POL
    UTILS --> MOD
    API -->|HTTPS + size/host guard| REMOTE
```

## Module Map

| Package / File | Responsibility |
| :--- | :--- |
| `id.jadwalshalat` | Plugin entry points: `JadwalShalatStartupActivity`, `JadwalShalatBundle` (i18n), `JadwalShalatIcons` |
| `id.jadwalshalat.model` | Immutable models (`City`, `DailySchedule`, `ParsedSchedule`, `ScheduledPrayer`, `NextPrayer`, `PrayerType`, `Countdown`) |
| `id.jadwalshalat.util` | Pure domain logic: `PrayerTimeUtils` (schedule parsing, countdown, progress), `IndonesianTimeZones` (WIB/WITA/WIT mapping), `ReminderPolicy` (offset validation & crossing rules) |
| `id.jadwalshalat.api` | `MyQuranClient` — IntelliJ `HttpRequests`-based client with strict input validation, HTTPS domain allowlist, bounded streaming reads, and `ProgressIndicator` cancellation |
| `id.jadwalshalat.settings` | `JadwalShalatSettings` (thread-safe user preferences in `jadwalShalat.xml`) and `JadwalShalatCache` (non-roamable daily JSON cache in `jadwalShalatCache.xml`), plus `JadwalShalatConfigurable` |
| `id.jadwalshalat.service` | `PrayerCoordinator` (app-level orchestrator), `PrayerScheduleRepository` (cache + concurrent fetch + timezone adjustment), `PrayerReminderTracker` (dedup & reminder evaluation), `PrayerDisplayFormatter` (status text, cached HTML tooltip, error sanitization), `PrayerScheduleListener` |
| `id.jadwalshalat.ui` | `PrayerStatusBarWidget` + factory, `PrayerToolWindowFactory`, `PrayerSchedulePanel`, `PrayerNotifier` |
| `id.jadwalshalat.actions` | `SearchCityAction`, `RefreshScheduleAction`, `ToggleCityNameAction`, `ToggleRemindersAction`, `PreviewReminderAction` |

## Startup, City Switch, and Concurrency Flow

`PrayerCoordinator` uses a monotonic `fetchGeneration` counter so concurrent `changeCity()`, `refreshSync()`, and background `refreshAsync()` calls never overwrite newer state with stale responses.

```mermaid
sequenceDiagram
    participant User as User / Action (EDT)
    participant Coord as PrayerCoordinator
    participant Repo as PrayerScheduleRepository
    participant API as MyQuranClient
    participant Cache as JadwalShalatCache
    participant UI as StatusBar / ToolWindow (EDT)

    User->>Coord: changeCity(cityId, cityName)
    Coord->>Coord: increment fetchGeneration, clear state, reset reminders
    Coord->>UI: notifyListeners (status = Loading)
    Coord->>Repo: loadCached (background executor)
    Coord->>Repo: fetchForCity(cityId, estimatedRegion)
    par Concurrent Fetch
        Repo->>API: GET /sholat/jadwal/{cityId}/{today}
        Repo->>API: GET /sholat/jadwal/{cityId}/{tomorrow}
    end
    API-->>Repo: validated DailySchedule (today & tomorrow)
    alt City timezone calendar day differs from estimate
        Repo->>API: re-fetch actual today / tomorrow in city ZoneId
    end
    Repo-->>Coord: FetchedSchedules (pre-serialized JSON)
    Coord->>Coord: under stateLock verify fetchGeneration == expectedGen
    Coord->>Cache: save(todayJson, tomorrowJson)
    Coord->>Coord: tick() -> update atomic uiSnapshot
    Coord->>UI: notifyListeners (invokeLater on EDT)
```

## 1-Second Tick, Midnight Rollover & Broadcast Gating

```mermaid
flowchart TD
    START["ScheduledExecutor tick (every 1s)"] --> CHECK{"parsedToday loaded?"}
    CHECK -- No --> AUTOREF["Trigger refreshAsync (backoff-gated)"]
    CHECK -- Yes --> NOW["Compute now in parsedToday.zoneId"]
    NOW --> MID{"parsedToday.date == todayDate?"}
    MID -- Yes --> NEXT["Resolve nextPrayer (today or tomorrow Subuh)"]
    MID -- No --> ROLL{"parsedTomorrow matches todayDate?"}
    ROLL -- Yes --> PROMOTE["Promote tomorrow -> today, prune old reminders, request refresh"]
    PROMOTE --> NEXT
    ROLL -- No --> STALE["Clear stale state -> Loading, trigger refreshAsync"]
    NEXT --> REM["PrayerReminderTracker.evaluateTick()"]
    REM --> SNAP["Build immutable PrayerUiSnapshot (cached tooltip)"]
    SNAP --> DIFF{"statusText / tooltip / schedule changed OR ToolWindow visible?"}
    DIFF -- Yes --> BCAST["invokeLater -> MessageBus onUpdated()"]
    DIFF -- No --> SKIP["Skip EDT dispatch (0 EDT work)"]
```

## Threading & Locking Model

| Thread | Operations | Rules |
| :--- | :--- | :--- |
| **EDT** | Swing rendering (`PrayerStatusBarWidget`, `PrayerSchedulePanel`, `JadwalShalatConfigurable`, `PrayerNotifier` balloons) | Never performs network I/O, Gson serialization, or `LocalDate.parse`. Reads a single `@Volatile var uiSnapshot` atomically. `PrayerSchedulePanel` skips updates when `!isShowing`. |
| **App Scheduled Executor** | `PrayerCoordinator.tick()` every 1 second | Evaluates state under `stateLock`, dispatches notifications and `MessageBus` events **outside** `stateLock`. |
| **App Executor / Progress Tasks** | `loadCachedSchedules()`, `refreshAsync()`, `refreshSync()`, `MyQuranClient.fetchCities()` | All network and JSON serialization happen outside `stateLock`. Commits check `fetchGeneration` and `disposed` under `stateLock`. |
| **IDE Persistence Thread** | `JadwalShalatSettings` & `JadwalShalatCache` `getState()` / `loadState()` | Synchronized defensive copies (`State` beans) prevent torn reads with `XmlSerializer`. |

## Security Invariants

1. **Path & Calendar Input Validation**: `cityId` must match `^[a-zA-Z0-9_-]{1,32}$`; `isoDate` must match `^\d{4}-\d{2}-\d{2}$` and parse as a valid `LocalDate`.
2. **HTTPS & Host Allowlist**: Redirects are forced to `https` and restricted to `api.myquran.com` / `*.myquran.com`.
3. **Bounded Memory Reads**: Streaming body readers enforce strict byte caps (`2 MB` for cities, `256 KB` for daily schedules) before allocating strings.
4. **Swing HTML Injection Prevention**:
   - All strings inserted into HTML containers (`PrayerToolWindowFactory` / `PrayerSchedulePanel` `comment()`, `PrayerDisplayFormatter` tooltip, `PrayerNotifier` balloons & fallback notifications) are escaped with `StringUtil.escapeXmlEntities`.
   - Plain Swing `JLabel`/`JBLabel` components displaying external data set `putClientProperty("html.disable", true)`.
   - Raw exception messages containing `<` or exceeding 240 chars are replaced with localized fallback messages.
