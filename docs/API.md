# API & Data Contracts

This document describes the external HTTP API consumed by the plugin, the timezone mapping rules, and the internal IntelliJ Platform extension/storage contracts.

---

## 1. External API — myQuran v3 (Kementerian Agama RI)

- **Base URL**: `https://api.myquran.com/v3`
- **Transport**: IntelliJ Platform `HttpRequests` (honors IDE HTTP proxy, PAC scripts, `CertificateManager` custom CAs, and `ProgressIndicator` cancellation)
- **Request Headers**:
  - `Accept: application/json`
  - `User-Agent: JadwalShalat-AndroidStudio/1.0`
- **Timeouts**: `15s` connect, `20s` read
- **Security Limits**:
  - HTTPS enforced (`forceHttps(true)`)
  - Redirects restricted to `api.myquran.com` or `*.myquran.com`

### 1.1 List All Indonesian Cities

```http
GET https://api.myquran.com/v3/sholat/kabkota/semua
```

- **Max Response Size**: `2 MB` (`MyQuranClient.MAX_CITIES_RESPONSE_BYTES`)
- **Caching**: In-memory (`@Volatile` + double-checked locking) for the IDE session
- **Expected Response**:

```json
{
  "status": true,
  "message": "success",
  "data": [
    { "id": "58a2fc6ed39fd083f55d4182bf88826d", "lokasi": "KOTA JAKARTA" },
    { "id": "c4ca4238a0b923820dcc509a6f75849b", "lokasi": "KAB. ACEH BARAT" }
  ]
}
```

- **Validation & Processing**:
  - Entries with non-matching `id` (`^[a-zA-Z0-9_-]{1,64}$`) or blank `lokasi` are discarded.
  - Results are sorted alphabetically by `lokasi`.

### 1.2 Daily Prayer Schedule

```http
GET https://api.myquran.com/v3/sholat/jadwal/{cityId}/{yyyy-MM-dd}
```

- **Path Parameter Validation**:
  - `cityId`: `^[a-zA-Z0-9_-]{1,64}$` (32-char hex IDs in v3)
  - `isoDate`: `^\d{4}-\d{2}-\d{2}$` and valid calendar `LocalDate`
- **Max Response Size**: `256 KB` (`MyQuranClient.MAX_SCHEDULE_RESPONSE_BYTES`)
- **Expected Response**:

```json
{
  "status": true,
  "message": "success",
  "data": {
    "id": "58a2fc6ed39fd083f55d4182bf88826d",
    "kabko": "KOTA JAKARTA",
    "prov": "DKI JAKARTA",
    "jadwal": {
      "2026-12-28": {
        "tanggal": "Senin, 28/12/2026",
        "imsak": "04:07",
        "subuh": "04:17",
        "terbit": "05:36",
        "dhuha": "06:05",
        "dzuhur": "11:58",
        "ashar": "15:24",
        "maghrib": "18:12",
        "isya": "19:27"
      }
    }
  }
}
```

- **Validation & Parsing**:
  - Extracts `data.kabko` (city name), `data.prov` (province/region), and the dated entry under `data.jadwal[isoDate]`.
  - All 8 time fields must parse as `H:mm` or `H:mm:ss` (`PrayerTimeUtils.parseClock`) before the payload is accepted into memory or cache.
  - `today` and `tomorrow` are fetched concurrently via `PrayerScheduleRepository`. If `tomorrow` fails transiently, an existing valid `tomorrow` cache for the same city/date is preserved.
  - **Legacy v2 Migration**: Users upgrading from older plugin versions with numeric v2 city IDs (e.g., `"1301"`) are automatically migrated to their matching v3 hex ID (Jakarta `"1301"` maps directly to `"58a2fc6ed39fd083f55d4182bf88826d"`; other cities resolve by matching `lokasi` against `/v3/sholat/kabkota/semua`).

---

## 2. Indonesian Timezone Resolution (`IndonesianTimeZones`)

myQuran returns wall-clock times in the selected city's local timezone. The plugin resolves `data.prov` (province) to an IANA `ZoneId`:

| Zone | IANA ID | Matched Provinces / Keywords |
| :--- | :--- | :--- |
| **WIT** (UTC+9) | `Asia/Jayapura` | `PAPUA` (all 6 Papua provinces), `MALUKU`, `MALUT` |
| **WITA** (UTC+8) | `Asia/Makassar` | `BALI` (word boundary), `NUSA TENGGARA`, `NTB`, `NTT`, `SULAWESI` (all 6 provinces), `GORONTALO`, `KALIMANTAN SELATAN`, `KALIMANTAN TIMUR`, `KALIMANTAN UTARA` (and abbreviations) |
| **WIB** (UTC+7) | `Asia/Jakarta` | Default (all Sumatra, Java, `KALIMANTAN BARAT`, `KALIMANTAN TENGAH`, or unknown) |

**Cross-Timezone Midnight Adjustment**: If a user switches to a city in another timezone whose current calendar date differs from the previously estimated date (e.g., `23:30 WIB` on Dec 28 = `01:30 WIT` on Dec 29), `PrayerScheduleRepository.fetchForCity()` detects the mismatch from the returned `region` and automatically resolves the true `today` and `tomorrow` for that city's zone.

---

## 3. Retry & Error Policy

| Failure Count | Backoff Delay |
| :---: | :--- |
| 1 | `15s` |
| 2 | `30s` |
| 3 | `60s` |
| 4 | `120s` |
| 5+ | `240s` (capped at `300s`) |

- Counters reset to `0` on any successful fetch (`refreshAsync` or `refreshSync`).
- Stale failures from superseded `fetchGeneration`s do not increment retry backoff or overwrite active UI state.

---

## 4. Internal Plugin Contracts

### 4.1 Registered Extensions (`META-INF/plugin.xml`)

| Extension Point | ID / Implementation |
| :--- | :--- |
| `applicationService` | `id.jadwalshalat.settings.JadwalShalatSettings` |
| Light `@Service(APP)` | `id.jadwalshalat.service.PrayerCoordinator`, `id.jadwalshalat.settings.JadwalShalatCache` |
| `postStartupActivity` | `id.jadwalshalat.JadwalShalatStartupActivity` |
| `applicationConfigurable` | `id.jadwalshalat.settings` (`JadwalShalatConfigurable`, under `Tools`) |
| `statusBarWidgetFactory` | `JadwalShalat` (`PrayerStatusBarWidgetFactory`) |
| `toolWindow` | `Jadwal Shalat` (`PrayerToolWindowFactory`, right anchor) |
| `notificationGroup` | `Jadwal Shalat` (`STICKY_BALLOON`) |

### 4.2 Registered Actions

| Action ID | Class | Purpose |
| :--- | :--- | :--- |
| `id.jadwalshalat.SearchCity` | `SearchCityAction` | Search & switch Indonesian city |
| `id.jadwalshalat.Refresh` | `RefreshScheduleAction` | Force-refresh today & tomorrow schedule |
| `id.jadwalshalat.ToggleCityName` | `ToggleCityNameAction` | Show/hide city name in status bar |
| `id.jadwalshalat.ToggleReminders` | `ToggleRemindersAction` | Mute/unmute reminder notifications |
| `id.jadwalshalat.PreviewReminder` | `PreviewReminderAction` | Display a sample sticky reminder popup |

### 4.3 Message Bus Topic

- `PrayerScheduleListener.TOPIC` (`"Jadwal Shalat Schedule"`) — fired on EDT via `ApplicationManager.getApplication().invokeLater` only when `statusText`, `tooltipText`, or `parsedToday` changes, or when `nextPrayer` ticks while at least one `PrayerSchedulePanel` is visible.

### 4.4 Persistent XML Storage

- **User Preferences (`jadwalShalat.xml`, roamable)**:
  - `cityId` (default `"58a2fc6ed39fd083f55d4182bf88826d"`), `cityName` (default `"KOTA JAKARTA"`), `cityRegion` (default `"DKI JAKARTA"`)
  - `showCityName`, `compactStatusBar`, `showImsakAndDhuha`, `showHijriDate`
  - `remindersEnabled`, `reminderOffsetsText` (default `"15, 10, 5"`), `notifyOnTime`
- **Schedule Cache (`jadwalShalatCache.xml`, `RoamingType.DISABLED`)**:
  - `cachedTodayJson`, `cachedTomorrowJson`
