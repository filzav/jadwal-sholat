# Jadwal Shalat

Android Studio plugin that shows Indonesian prayer times and reminds you before each prayer (default **15, 10, and 5 minutes**, configurable) and when the prayer time starts.

Schedule data comes from **Kementerian Agama RI** through the [myQuran API](https://api.myquran.com/), the same source used by [Sholat Reminder](https://github.com/adityaputra11/sholat-reminder) for VS Code by Aditya Putra Pratama.

## Features

- Status-bar countdown to the next prayer (with optional compact mode)
- Automatic Indonesian timezone handling (**WIB / WITA / WIT**) based on the selected city's province
- Balloon notifications for configurable offsets (default **−15**, **−10**, **−5** minutes) and when the prayer starts
- Tool window with today's Subuh, Terbit, Dzuhur (Jumu'ah on Fridays), Ashar, Maghrib, Isya, plus optional Imsak, Dhuha, and Hijri date
- Search every kabupaten/kota published by Kemenag
- Default city: **KOTA JAKARTA** (`1301`)

Notifications cover Subuh, Dzuhur, Ashar, Maghrib, and Isya. Imsak, Terbit, and Dhuha are shown in the schedule only.

## Commands

Open **Find Action** (`Ctrl+Shift+A` / `Cmd+Shift+A`) and run:

| Action | What it does |
| --- | --- |
| `Jadwal Shalat: Search Indonesian City` | Pick a city (type to filter) |
| `Jadwal Shalat: Refresh Schedule` | Reload today's times |
| `Jadwal Shalat: Toggle City Name` | Show or hide the city on the status bar |
| `Jadwal Shalat: Mute/Unmute Reminders` | Mute or unmute prayer time notifications |
| `Jadwal Shalat: Preview Reminder Popup` | Show a sample reminder popup |

Settings live under **Settings → Tools → Jadwal Shalat**.

## Run from source

Requirements: Android Studio 2025.1+ and JDK 21.

Optionally point Gradle to your local Android Studio install via `local.properties` (ignored by Git):

```properties
# macOS
localIdePath=/Applications/Android Studio.app/Contents

# Windows
# localIdePath=C:\\Program Files\\Android\\Android Studio
```

If `localIdePath` is not set, Gradle downloads the configured fallback `platformVersion` automatically.

```bash
./gradlew runIde
```

That launches a sandbox Android Studio with the plugin installed.

To build an installable zip:

```bash
./gradlew buildPlugin
```

Then in Android Studio: **Settings → Plugins → ⚙️ → Install Plugin from Disk…** and choose `build/distributions/jadwal-shalat-1.0.2.zip`.

## Data source

```
GET https://api.myquran.com/v2/sholat/kota/semua
GET https://api.myquran.com/v2/sholat/jadwal/{cityId}/{yyyy-MM-dd}
```

myQuran publishes the official Bimas Islam / Kemenag hisab for Indonesian cities. The plugin attributes that source in the tool window and settings.

## License

MIT
