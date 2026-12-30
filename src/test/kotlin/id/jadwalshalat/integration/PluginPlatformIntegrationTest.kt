package id.jadwalshalat.integration

import com.intellij.notification.NotificationGroupManager
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.sun.net.httpserver.HttpServer
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.actions.ToggleCityNameAction
import id.jadwalshalat.actions.ToggleRemindersAction
import id.jadwalshalat.api.MyQuranClient
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.PrayerUiSnapshot
import id.jadwalshalat.settings.JadwalShalatCache
import id.jadwalshalat.settings.JadwalShalatConfigurable
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.ui.PrayerSchedulePanel
import id.jadwalshalat.ui.PrayerStatusBarWidget
import id.jadwalshalat.ui.PrayerStatusBarWidgetFactory
import id.jadwalshalat.util.PrayerTimeUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

class PluginPlatformIntegrationTest : BasePlatformTestCase() {
    private var server: HttpServer? = null

    override fun tearDown() {
        try {
            server?.stop(0)
            server = null
            // Reset shared application settings between test methods
            JadwalShalatSettings.getInstance().loadState(JadwalShalatSettings.State())
            JadwalShalatCache.getInstance().save(null, null)
        } finally {
            super.tearDown()
        }
    }

    fun testPluginServicesActionsAndNotificationGroupAreRegistered() {
        assertNotNull(JadwalShalatSettings.getInstance())
        assertNotNull(JadwalShalatCache.getInstance())
        assertNotNull(PrayerCoordinator.getInstance())
        assertNotNull(NotificationGroupManager.getInstance().getNotificationGroup("Jadwal Shalat"))

        val actionManager = ActionManager.getInstance()
        assertNotNull("Expected action group 'id.jadwalshalat.Actions' to be registered", actionManager.getAction("id.jadwalshalat.Actions"))
        assertNotNull("Expected tool window icon to load", id.jadwalshalat.JadwalShalatIcons.ToolWindow)
        listOf(
            "/META-INF/pluginIcon.svg",
            "/META-INF/pluginIcon_dark.svg",
            "/icons/shalat.svg",
            "/icons/shalat_dark.svg",
            "/icons/shalat@20x20.svg",
            "/icons/shalat@20x20_dark.svg",
        ).forEach { resourcePath ->
            assertNotNull(
                "Expected icon resource '$resourcePath' on classpath",
                PluginPlatformIntegrationTest::class.java.getResource(resourcePath),
            )
        }
        listOf(
            "id.jadwalshalat.SearchCity",
            "id.jadwalshalat.Refresh",
            "id.jadwalshalat.ToggleCityName",
            "id.jadwalshalat.ToggleReminders",
            "id.jadwalshalat.PreviewReminder",
        ).forEach { id ->
            assertNotNull("Expected action '$id' to be registered", actionManager.getAction(id))
        }
    }

    fun testToggleActionsMutateSettingsAndReflectSelectionState() {
        val settings = JadwalShalatSettings.getInstance()
        val event = TestActionEvent.createTestEvent()

        val toggleCity = ToggleCityNameAction()
        settings.showCityName = true
        assertTrue(toggleCity.isSelected(event))
        toggleCity.setSelected(event, false)
        assertFalse(settings.showCityName)
        assertFalse(toggleCity.isSelected(event))

        val toggleReminders = ToggleRemindersAction()
        settings.remindersEnabled = true
        assertTrue(toggleReminders.isSelected(event))
        toggleReminders.setSelected(event, false)
        assertFalse(settings.remindersEnabled)
        assertFalse(toggleReminders.isSelected(event))
    }

    fun testConfigurableNormalizesOffsetsOnApplyAndResetsModifiedState() {
        val settings = JadwalShalatSettings.getInstance()
        settings.reminderOffsetsText = "5, 15, 5, 10"

        val configurable = JadwalShalatConfigurable()
        val panel = configurable.createPanel()
        assertNotNull(panel)
        configurable.reset()
        assertFalse(configurable.isModified)

        configurable.apply()

        assertEquals("15, 10, 5", settings.reminderOffsetsText)
        assertFalse("Apply button should reset to unmodified after normalizing offsets", configurable.isModified)
        configurable.disposeUIResources()
    }

    fun testStatusBarWidgetFactoryCreatesAndDisposesWidgetCleanly() {
        val factory = PrayerStatusBarWidgetFactory()
        assertEquals(PrayerStatusBarWidget.ID, factory.id)
        assertTrue(factory.isAvailable(project))

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val widget = factory.createWidget(project, scope) as PrayerStatusBarWidget
            assertEquals(PrayerStatusBarWidget.ID, widget.ID())
            assertNotNull(widget.getText())
            assertNotNull(widget.getTooltipText())
            assertNotNull(widget.getClickConsumer())
            factory.disposeWidget(widget)
            // Disposing again or reading presentation after dispose must not throw
            assertNotNull(widget.getText())
        } finally {
            scope.cancel()
        }
    }

    fun testPrayerSchedulePanelRendersLoadingErrorAndScheduleStatesResponsively() {
        val panel = PrayerSchedulePanel(project)
        try {
            assertTrue("Panel must track viewport width to avoid horizontal overflow", panel.tracksViewportWidthForTest())

            val now = LocalDateTime.of(2026, 12, 28, 11, 30, 0)
            // 1. Loading state
            panel.renderSnapshotForTest(
                PrayerUiSnapshot(statusText = JadwalShalatBundle.message("status.loading")),
                now,
            )

            // 2. Error state
            panel.renderSnapshotForTest(
                PrayerUiSnapshot(statusText = JadwalShalatBundle.message("status.error")),
                now,
            )

            // 3. Loaded schedule with muted banner + Hero card + schedule rows
            val settings = JadwalShalatSettings.getInstance()
            settings.remindersEnabled = false
            settings.showImsakAndDhuha = true
            val schedule = DailySchedule(
                cityId = "1301",
                cityName = "KOTA JAKARTA",
                region = "DKI JAKARTA",
                dateLabel = "Senin, 28/12/2026",
                isoDate = "2026-12-28",
                imsak = "04:05",
                subuh = "04:15",
                terbit = "05:35",
                dhuha = "06:00",
                dzuhur = "11:55",
                ashar = "15:20",
                maghrib = "18:05",
                isya = "19:20",
            )
            val parsed = PrayerTimeUtils.parseSchedule(schedule)!!
            val next = PrayerTimeUtils.nextPrayer(parsed, now)!!
            panel.renderSnapshotForTest(
                PrayerUiSnapshot(
                    parsedToday = parsed,
                    nextPrayer = next,
                    statusText = "🕌 KOTA JAKARTA · Dzuhur 11:55 · 00:25:00",
                    tooltipText = "<html>ok</html>",
                ),
                now,
            )

            // 4. Subsequent dynamic tick updates metrics and next-row badge color in-place
            assertEquals(id.jadwalshalat.ui.PrayerTheme.NORMAL_ACCENT, panel.nextRowBadgeForegroundForTest())
            panel.renderSnapshotForTest(
                PrayerUiSnapshot(
                    parsedToday = parsed,
                    nextPrayer = next.copy(remainingMillis = 4 * 60_000L),
                    statusText = "🕌 KOTA JAKARTA · Dzuhur 11:55 · 00:04:00",
                    tooltipText = "<html>ok</html>",
                ),
                now.plusMinutes(21),
                forceRebuild = false,
            )
            assertEquals(id.jadwalshalat.ui.PrayerTheme.URGENT_ACCENT, panel.nextRowBadgeForegroundForTest())
        } finally {
            panel.dispose()
        }
    }

    fun testMyQuranClientHttpIntegrationSuccessErrorSizeLimitAndCancellation() {
        val httpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server = httpServer
        val jakartaId = JadwalShalatSettings.DEFAULT_CITY_ID
        val acehId = "c4ca4238a0b923820dcc509a6f75849b"

        val citiesJson = """
            {
              "status": true,
              "message": "success",
              "data": [
                {"id": "$jakartaId", "lokasi": "KOTA JAKARTA"},
                {"id": "../evil", "lokasi": "SHOULD BE FILTERED"},
                {"id": "$acehId", "lokasi": "KAB. ACEH BARAT"}
              ]
            }
        """.trimIndent()

        val validScheduleJson = """
            {
              "status": true,
              "message": "success",
              "data": {
                "id": "$jakartaId",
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
        """.trimIndent()

        httpServer.createContext("/v3/sholat/kabkota/semua") { exchange ->
            val bytes = citiesJson.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        httpServer.createContext("/v3/sholat/jadwal/$jakartaId/2026-12-28") { exchange ->
            val bytes = validScheduleJson.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        httpServer.createContext("/v3/sholat/jadwal/5000/2026-12-28") { exchange ->
            val bytes = "Internal Server Error".toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(500, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        httpServer.createContext("/v3/sholat/jadwal/9999/2026-12-28") { exchange ->
            val huge = ByteArray(MyQuranClient.MAX_SCHEDULE_RESPONSE_BYTES + 4096) { 'a'.code.toByte() }
            exchange.sendResponseHeaders(200, huge.size.toLong())
            exchange.responseBody.use { it.write(huge) }
        }

        var redirectTargetHit = false
        httpServer.createContext("/v3/sholat/jadwal/3020/2026-12-28") { exchange ->
            exchange.responseHeaders.add("Location", "/v3/redirect-target")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        httpServer.createContext("/v3/redirect-target") { exchange ->
            redirectTargetHit = true
            val bytes = validScheduleJson.toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        httpServer.start()
        val baseUrl = "http://127.0.0.1:${httpServer.address.port}/v3"

        // 1. Cities fetch over real HTTP stack
        val cities = MyQuranClient.fetchCitiesFromUrl("$baseUrl/sholat/kabkota/semua", enforceAllowedHost = false)
        assertEquals(2, cities.size)
        assertEquals(acehId, cities[0].id)
        assertEquals(jakartaId, cities[1].id)

        // 2. Schedule fetch over real HTTP stack
        val schedule = MyQuranClient.fetchScheduleFromBaseUrl(
            baseUrl = baseUrl,
            cityId = jakartaId,
            isoDate = "2026-12-28",
            enforceAllowedHost = false,
        )
        assertEquals("KOTA JAKARTA", schedule.cityName)
        assertEquals("DKI JAKARTA", schedule.region)
        assertEquals("04:17", schedule.subuh)

        // 3. HTTP 500 fails cleanly
        assertTrue(
            runCatching {
                MyQuranClient.fetchScheduleFromBaseUrl(baseUrl, "5000", "2026-12-28", enforceAllowedHost = false)
            }.isFailure,
        )

        // 4. Oversized response fails with size limit error
        val oversizeError = runCatching {
            MyQuranClient.fetchScheduleFromBaseUrl(baseUrl, "9999", "2026-12-28", enforceAllowedHost = false)
        }.exceptionOrNull()
        assertNotNull(oversizeError)
        assertTrue(oversizeError?.message.orEmpty().contains("size limit"))

        // 5. HTTP 302 redirect is blocked without following Location
        val redirectError = runCatching {
            MyQuranClient.fetchScheduleFromBaseUrl(baseUrl, "3020", "2026-12-28", enforceAllowedHost = false)
        }.exceptionOrNull()
        assertNotNull(redirectError)
        assertTrue(
            "Expected redirect block error but got $redirectError",
            redirectError is IllegalStateException && redirectError.message.orEmpty().contains("Blocked unexpected redirect"),
        )
        assertFalse("Redirect target should not have been requested", redirectTargetHit)

        // 6. Host enforcement blocks non-myquran host with explicit host error (not redirectLimit error)
        val hostError = runCatching {
            MyQuranClient.fetchScheduleFromBaseUrl(baseUrl, jakartaId, "2026-12-28", enforceAllowedHost = true)
        }.exceptionOrNull()
        assertNotNull(hostError)
        assertTrue(
            "Expected host enforcement error but got $hostError",
            hostError is IllegalStateException && hostError.message.orEmpty().contains("Blocked unexpected request"),
        )

        // 7. Canceled ProgressIndicator aborts immediately with ProcessCanceledException
        val canceled = EmptyProgressIndicator().apply { cancel() }
        val cancelResult = runCatching {
            MyQuranClient.fetchCitiesFromUrl("$baseUrl/sholat/kabkota/semua", enforceAllowedHost = false, indicator = canceled)
        }.exceptionOrNull()
        assertTrue("Expected ProcessCanceledException but got $cancelResult", cancelResult is ProcessCanceledException)
    }
}
