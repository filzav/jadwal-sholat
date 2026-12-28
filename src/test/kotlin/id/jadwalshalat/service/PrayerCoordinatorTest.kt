package id.jadwalshalat.service

import com.google.gson.Gson
import com.intellij.notification.NotificationType
import com.intellij.openapi.progress.ProgressIndicator
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.settings.JadwalShalatCache
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.PrayerTimeUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class PrayerCoordinatorTest {
    private data class RecordedNotification(
        val title: String,
        val content: String,
        val type: NotificationType,
        val lingerMillis: Long,
    )

    private class Harness(
        initialTime: ZonedDateTime = ZonedDateTime.of(2026, 12, 28, 11, 30, 0, 0, PrayerTimeUtils.ZONE_WIB),
        val settings: JadwalShalatSettings = JadwalShalatSettings(),
        val cache: JadwalShalatCache = JadwalShalatCache(),
        var fetcher: (String, String, ProgressIndicator?) -> DailySchedule = { cityId, isoDate, _ ->
            scheduleFor(cityId = cityId, isoDate = isoDate)
        },
        var citiesFetcher: (ProgressIndicator?) -> List<id.jadwalshalat.model.City> = { emptyList() },
        executor: Executor = Executor { runnable -> runnable.run() },
    ) {
        val currentInstant = AtomicReference(initialTime.toInstant())
        val notifications = CopyOnWriteArrayList<RecordedNotification>()
        val listenerCalls = AtomicInteger(0)

        val coordinator = PrayerCoordinator(
            clockProvider = { currentInstant.get() },
            settingsProvider = { settings },
            cacheProvider = { cache },
            scheduleFetcher = { cityId, isoDate, indicator -> fetcher(cityId, isoDate, indicator) },
            notificationSink = { title, content, type, lingerMillis ->
                notifications.add(RecordedNotification(title, content, type, lingerMillis))
            },
            listenerNotifier = { listenerCalls.incrementAndGet() },
            executorProvider = { executor },
            cityListFetcher = { indicator -> citiesFetcher(indicator) },
        )

        fun setTime(time: ZonedDateTime) {
            currentInstant.set(time.toInstant())
        }

        fun advanceSeconds(seconds: Long) {
            currentInstant.updateAndGet { it.plusSeconds(seconds) }
        }
    }

    @Test
    fun `refreshSync loads today and tomorrow, updates cache, and builds escaped tooltip`() {
        val harness = Harness(
            fetcher = { cityId, isoDate, _ ->
                scheduleFor(
                    cityId = cityId,
                    isoDate = isoDate,
                    cityName = "<script>KOTA JAKARTA</script>",
                    region = "DKI JAKARTA",
                    dateLabel = "Senin, <b>28/12/2026</b>",
                )
            },
        )

        val outcome = harness.coordinator.refreshSync()

        assertTrue(outcome.updated)
        assertEquals("<script>KOTA JAKARTA</script>", outcome.cityName)
        assertNotNull(harness.coordinator.todaySchedule)
        assertTrue(harness.coordinator.hasTomorrowLoadedForTest())
        assertNotNull(harness.cache.cachedTodayJson)
        assertNotNull(harness.cache.cachedTomorrowJson)

        val tooltip = harness.coordinator.tooltipText
        assertFalse(tooltip.contains("<script>"))
        assertTrue(tooltip.contains("&lt;script&gt;KOTA JAKARTA&lt;/script&gt;"))
        assertTrue(tooltip.contains("&lt;b&gt;28/12/2026&lt;/b&gt;"))
        assertTrue(tooltip.contains("(WIB)"))
        assertTrue(harness.coordinator.statusText.contains("Dzuhur 11:55"))
    }

    @Test
    fun `tick fires pre-prayer reminders once per offset and caps sleep jump to actual minutes`() {
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 11, 39, 59),
        )
        harness.coordinator.refreshSync()
        harness.notifications.clear()

        // Cross 15-minute threshold (11:40:01 -> 14m 59s left)
        harness.setTime(wib(2026, 12, 28, 11, 40, 1))
        harness.coordinator.runTickForTest()
        assertEquals(1, harness.notifications.size)
        assertEquals("Dzuhur prayer in 15 minutes (11:55)", harness.notifications[0].content)
        assertEquals(NotificationType.INFORMATION, harness.notifications[0].type)

        // Next second must not duplicate the 15-minute reminder
        harness.advanceSeconds(1)
        harness.coordinator.runTickForTest()
        assertEquals(1, harness.notifications.size)

        // Simulate laptop sleep jumping from ~14m58s straight to 45 seconds before Dzuhur
        harness.setTime(wib(2026, 12, 28, 11, 54, 15))
        harness.coordinator.runTickForTest()
        assertEquals(2, harness.notifications.size)
        assertEquals("Dzuhur prayer in 1 minute (11:55)", harness.notifications[1].content)
        assertEquals(NotificationType.WARNING, harness.notifications[1].type)
    }

    @Test
    fun `tick fires on-time prayer notification within grace period and respects mute and notifyOnTime`() {
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 11, 54, 59),
        )
        harness.coordinator.refreshSync()
        harness.notifications.clear()

        // Cross prayer start at 11:55:01
        harness.setTime(wib(2026, 12, 28, 11, 55, 1))
        harness.coordinator.runTickForTest()
        assertEquals(1, harness.notifications.size)
        assertEquals("It is time for Dzuhur (11:55)", harness.notifications[0].content)
        assertEquals(NotificationType.WARNING, harness.notifications[0].type)
        assertEquals(0L, harness.notifications[0].lingerMillis)

        // Duplicate tick must not refire
        harness.advanceSeconds(5)
        harness.coordinator.runTickForTest()
        assertEquals(1, harness.notifications.size)

        // Now test muted reminders suppresses Ashar start
        harness.settings.remindersEnabled = false
        harness.setTime(wib(2026, 12, 28, 15, 19, 59))
        harness.coordinator.runTickForTest()
        harness.setTime(wib(2026, 12, 28, 15, 20, 1))
        harness.coordinator.runTickForTest()
        assertEquals(1, harness.notifications.size)

        // Re-enable reminders but disable notifyOnTime for Maghrib
        harness.settings.remindersEnabled = true
        harness.settings.notifyOnTime = false
        harness.setTime(wib(2026, 12, 28, 18, 4, 59))
        harness.coordinator.runTickForTest()
        harness.notifications.clear()
        harness.setTime(wib(2026, 12, 28, 18, 5, 1))
        harness.coordinator.runTickForTest()
        assertTrue("notifyOnTime=false must suppress prayer-started notification", harness.notifications.isEmpty())

        // Re-enable notifyOnTime but jump > 5 minutes past Isya (exceeds grace window)
        harness.settings.notifyOnTime = true
        harness.setTime(wib(2026, 12, 28, 19, 19, 59))
        harness.coordinator.runTickForTest()
        harness.notifications.clear()
        harness.setTime(wib(2026, 12, 28, 19, 26, 0))
        harness.coordinator.runTickForTest()
        assertTrue("Jumping past grace period must suppress stale prayer-started notification", harness.notifications.isEmpty())
    }

    @Test
    fun `midnight rollover transitions to tomorrow schedule and retries fetching new tomorrow`() {
        var allowFetch = true
        val fetchedDates = CopyOnWriteArrayList<String>()
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 23, 59, 59),
            fetcher = { cityId, isoDate, _ ->
                if (!allowFetch) throw IllegalStateException("offline")
                fetchedDates.add(isoDate)
                scheduleFor(cityId = cityId, isoDate = isoDate)
            },
        )
        harness.coordinator.refreshSync()
        assertEquals("2026-12-28", harness.coordinator.todaySchedule?.isoDate)
        assertEquals("Subuh", harness.coordinator.nextPrayer?.name)
        assertEquals(LocalDate.of(2026, 12, 29), harness.coordinator.nextPrayer?.target?.toLocalDate())

        // Go offline at midnight: rolls over cleanly using cached tomorrow
        allowFetch = false
        harness.setTime(wib(2026, 12, 29, 0, 0, 1))
        harness.coordinator.runTickForTest()
        assertEquals("2026-12-29", harness.coordinator.todaySchedule?.isoDate)
        assertFalse(harness.coordinator.hasTomorrowLoadedForTest())

        // Still offline 5 seconds later: backoff prevents immediate retry
        harness.advanceSeconds(5)
        harness.coordinator.runTickForTest()
        assertFalse(harness.coordinator.hasTomorrowLoadedForTest())

        // Back online after 20 seconds (> 15s initial backoff): automatically retries and loads Dec 30
        allowFetch = true
        fetchedDates.clear()
        harness.advanceSeconds(20)
        harness.coordinator.runTickForTest()
        assertTrue(harness.coordinator.hasTomorrowLoadedForTest())
        assertTrue(fetchedDates.contains("2026-12-30"))
    }

    @Test
    fun `stale schedule after multi-day sleep clears old countdown and enters error state when offline`() {
        var online = true
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 10, 0, 0),
            fetcher = { cityId, isoDate, _ ->
                if (!online) throw IllegalStateException("network down")
                scheduleFor(cityId = cityId, isoDate = isoDate)
            },
        )
        harness.coordinator.refreshSync()
        assertEquals("2026-12-28", harness.coordinator.todaySchedule?.isoDate)

        // Device sleeps for 3 days and wakes up offline
        online = false
        harness.setTime(wib(2026, 12, 31, 8, 0, 0))
        harness.coordinator.runTickForTest()

        assertNull(harness.coordinator.todaySchedule)
        assertNull(harness.coordinator.nextPrayer)
        assertEquals(JadwalShalatBundle.message("status.error"), harness.coordinator.statusText)

        // Network recovers after backoff
        online = true
        harness.advanceSeconds(20)
        harness.coordinator.runTickForTest()
        assertEquals("2026-12-31", harness.coordinator.todaySchedule?.isoDate)
        assertNotNull(harness.coordinator.nextPrayer)
    }

    @Test
    fun `transient tomorrow fetch failure preserves existing valid tomorrow cache`() {
        var failTomorrow = false
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 10, 0, 0),
            fetcher = { cityId, isoDate, _ ->
                if (failTomorrow && isoDate == "2026-12-29") {
                    throw IllegalStateException("transient timeout")
                }
                scheduleFor(cityId = cityId, isoDate = isoDate)
            },
        )

        harness.coordinator.refreshSync()
        assertTrue(harness.coordinator.hasTomorrowLoadedForTest())
        val originalTomorrowJson = harness.cache.cachedTomorrowJson
        assertNotNull(originalTomorrowJson)

        failTomorrow = true
        val outcome = harness.coordinator.refreshSync()
        assertTrue(outcome.updated)
        assertTrue(harness.coordinator.hasTomorrowLoadedForTest())
        assertEquals(originalTomorrowJson, harness.cache.cachedTomorrowJson)
    }

    @Test
    fun `switching to WIT city near WIB midnight adjusts date to city timezone`() {
        // 2026-12-28 23:30 WIB == 2026-12-29 01:30 WIT
        val requestedDates = CopyOnWriteArrayList<String>()
        val jayapuraV3Id = "b53b3a3d6ab90ce0268229151c9bde11"
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 23, 30, 0),
            fetcher = { cityId, isoDate, _ ->
                requestedDates.add(isoDate)
                scheduleFor(
                    cityId = cityId,
                    isoDate = isoDate,
                    cityName = "KOTA JAYAPURA",
                    region = "PAPUA",
                )
            },
        )
        harness.settings.updateCity(jayapuraV3Id, "KOTA JAYAPURA", "DKI JAKARTA")

        val outcome = harness.coordinator.refreshSync()

        assertTrue(outcome.updated)
        assertEquals("2026-12-29", harness.coordinator.todaySchedule?.isoDate)
        assertEquals("PAPUA", harness.settings.cityRegion)
        assertTrue(harness.coordinator.tooltipText.contains("(WIT)"))
        assertTrue(requestedDates.contains("2026-12-30"))
    }

    @Test
    fun `refreshSync automatically migrates legacy numeric v2 city ID to matching v3 ID`() {
        val bandungV3Id = "d2ddea18f00665ce8623e36bd4e3c7c5"
        val fetchedCityIds = CopyOnWriteArrayList<String>()
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 10, 0, 0),
            citiesFetcher = {
                listOf(
                    id.jadwalshalat.model.City(bandungV3Id, "KAB. BANDUNG"),
                    id.jadwalshalat.model.City(JadwalShalatSettings.DEFAULT_CITY_ID, "KOTA JAKARTA"),
                )
            },
            fetcher = { cityId, isoDate, _ ->
                fetchedCityIds.add(cityId)
                scheduleFor(
                    cityId = cityId,
                    isoDate = isoDate,
                    cityName = "KAB. BANDUNG",
                    region = "JAWA BARAT",
                )
            },
        )
        harness.settings.updateCity("1201", "KAB. BANDUNG", "JAWA BARAT")

        val outcome = harness.coordinator.refreshSync()

        assertTrue(outcome.updated)
        assertEquals(bandungV3Id, harness.settings.cityId)
        assertTrue(fetchedCityIds.all { it == bandungV3Id })
    }

    @Test
    fun `concurrent changeCity invalidates stale in-flight refreshSync via fetchGeneration`() {
        val startedSync = CountDownLatch(1)
        val allowSyncFinish = CountDownLatch(1)
        val makassarV3Id = "67c6a1e7ce56d3d6fa748ab6d9af3fd7"
        val pool = Executors.newFixedThreadPool(3)
        try {
            val harness = Harness(
                initialTime = wib(2026, 12, 28, 10, 0, 0),
                executor = pool,
                fetcher = { cityId, isoDate, _ ->
                    if (cityId == JadwalShalatSettings.DEFAULT_CITY_ID && isoDate == "2026-12-28") {
                        startedSync.countDown()
                        allowSyncFinish.await(5, TimeUnit.SECONDS)
                    }
                    scheduleFor(
                        cityId = cityId,
                        isoDate = isoDate,
                        cityName = if (cityId == makassarV3Id) "KOTA MAKASSAR" else "KOTA JAKARTA",
                        region = if (cityId == makassarV3Id) "SULAWESI SELATAN" else "DKI JAKARTA",
                    )
                },
            )

            val syncFuture = pool.submit<RefreshOutcome> { harness.coordinator.refreshSync() }
            assertTrue(startedSync.await(5, TimeUnit.SECONDS))

            // Switch city while Jakarta refreshSync is blocked on network
            harness.coordinator.changeCity(makassarV3Id, "KOTA MAKASSAR")
            allowSyncFinish.countDown()

            val syncOutcome = syncFuture.get(5, TimeUnit.SECONDS)
            assertFalse("Stale refreshSync should not report updated=true", syncOutcome.updated)
            assertEquals(makassarV3Id, harness.settings.cityId)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `loadCachedForTest restores valid cache and rejects corrupt or mismatched city JSON`() {
        val gson = Gson()
        val harness = Harness(initialTime = wib(2026, 12, 28, 10, 0, 0))
        val today = scheduleFor(JadwalShalatSettings.DEFAULT_CITY_ID, "2026-12-28")
        val tomorrow = scheduleFor(JadwalShalatSettings.DEFAULT_CITY_ID, "2026-12-29")

        // Corrupt JSON is ignored safely
        harness.cache.save("{not valid json", null)
        assertFalse(harness.coordinator.loadCachedForTest())
        assertNull(harness.coordinator.todaySchedule)

        // Wrong city is ignored
        harness.cache.save(gson.toJson(scheduleFor("9999", "2026-12-28")), null)
        assertFalse(harness.coordinator.loadCachedForTest())

        // Valid today + tomorrow restores both without hitting network
        harness.fetcher = { _, _, _ -> throw AssertionError("Network should not be called") }
        harness.cache.save(gson.toJson(today), gson.toJson(tomorrow))
        assertTrue(harness.coordinator.loadCachedForTest())
        assertEquals("2026-12-28", harness.coordinator.todaySchedule?.isoDate)
        assertTrue(harness.coordinator.hasTomorrowLoadedForTest())
    }

    @Test
    fun `compact status bar skips redundant EDT broadcasts when tool window is hidden`() {
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 10, 0, 0),
        )
        harness.settings.compactStatusBar = true
        harness.coordinator.refreshSync()
        val baselineCalls = harness.listenerCalls.get()

        // Advance 1 second while > 15m remain and no panel is visible: statusText unchanged -> 0 broadcasts
        harness.advanceSeconds(1)
        harness.coordinator.runTickForTest()
        assertEquals(baselineCalls, harness.listenerCalls.get())

        // Register visible ToolWindow: next tick must broadcast so live seconds/progress update
        harness.coordinator.registerPanelVisible()
        harness.advanceSeconds(1)
        harness.coordinator.runTickForTest()
        assertEquals(baselineCalls + 1, harness.listenerCalls.get())

        // Hide ToolWindow again: broadcasts pause once more
        harness.coordinator.unregisterPanelVisible()
        harness.advanceSeconds(1)
        harness.coordinator.runTickForTest()
        assertEquals(baselineCalls + 1, harness.listenerCalls.get())
    }

    @Test
    fun `refreshDisplay toggles city name, mute indicator, and Imsak Dhuha tooltip rows`() {
        val harness = Harness(initialTime = wib(2026, 12, 28, 10, 0, 0))
        harness.coordinator.refreshSync()

        assertTrue(harness.coordinator.statusText.contains("KOTA JAKARTA"))
        assertFalse(harness.coordinator.statusText.contains("🔕"))
        assertFalse(harness.coordinator.tooltipText.contains("Imsak"))

        harness.settings.showCityName = false
        harness.settings.remindersEnabled = false
        harness.settings.showImsakAndDhuha = true
        harness.coordinator.refreshDisplay()

        assertFalse(harness.coordinator.statusText.contains("KOTA JAKARTA"))
        assertTrue(harness.coordinator.statusText.contains("🔕"))
        assertTrue(harness.coordinator.tooltipText.contains("Imsak"))
        assertTrue(harness.coordinator.tooltipText.contains("Dhuha"))
        assertTrue(harness.coordinator.tooltipText.contains(JadwalShalatBundle.message("toolwindow.muted")))
    }

    @Test
    fun `sanitizeErrorMessage rejects blank, HTML, and overly long error messages`() {
        val fallback = JadwalShalatBundle.message("status.error")
        assertEquals(fallback, PrayerCoordinator.sanitizeErrorMessage(RuntimeException()))
        assertEquals(fallback, PrayerCoordinator.sanitizeErrorMessage(RuntimeException("   ")))
        assertEquals(fallback, PrayerCoordinator.sanitizeErrorMessage(RuntimeException("<html><b>Boom</b></html>")))
        assertEquals(fallback, PrayerCoordinator.sanitizeErrorMessage(RuntimeException("x".repeat(250))))
        assertEquals("Connection timed out", PrayerCoordinator.sanitizeErrorMessage(RuntimeException("Connection timed out")))
    }

    @Test
    fun `refreshSync failure sets error state and retryLoad transitions back to loaded`() {
        var online = false
        val harness = Harness(
            initialTime = wib(2026, 12, 28, 10, 0, 0),
            fetcher = { cityId, isoDate, _ ->
                if (!online) throw IllegalStateException("offline")
                scheduleFor(cityId = cityId, isoDate = isoDate)
            },
        )

        assertTrue(runCatching { harness.coordinator.refreshSync() }.isFailure)
        assertEquals(JadwalShalatBundle.message("status.error"), harness.coordinator.statusText)

        online = true
        harness.coordinator.retryLoad()
        assertNotNull(harness.coordinator.todaySchedule)
        assertTrue(harness.coordinator.statusText.contains("Dzuhur 11:55"))
    }

    private fun wib(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int): ZonedDateTime {
        return ZonedDateTime.of(
            LocalDate.of(year, month, day),
            LocalTime.of(hour, minute, second),
            PrayerTimeUtils.ZONE_WIB,
        )
    }

    companion object {
        private fun scheduleFor(
            cityId: String = JadwalShalatSettings.DEFAULT_CITY_ID,
            isoDate: String = "2026-12-28",
            cityName: String = "KOTA JAKARTA",
            region: String = "DKI JAKARTA",
            dateLabel: String = "Senin, 28/12/2026",
        ): DailySchedule = DailySchedule(
            cityId = cityId,
            cityName = cityName,
            region = region,
            dateLabel = dateLabel,
            isoDate = isoDate,
            imsak = "04:05",
            subuh = "04:15",
            terbit = "05:35",
            dhuha = "06:00",
            dzuhur = "11:55",
            ashar = "15:20",
            maghrib = "18:05",
            isya = "19:20",
        )
    }
}
