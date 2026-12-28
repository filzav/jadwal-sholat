package id.jadwalshalat.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class JadwalShalatSettingsAndCacheTest {
    @Test
    fun `settings getState returns a defensive copy isolated from subsequent mutations`() {
        val settings = JadwalShalatSettings()
        settings.updateCity("1201", "KAB. BANDUNG", "JAWA BARAT")
        settings.compactStatusBar = true

        val snapshot = settings.state
        snapshot.cityId = "9999"
        snapshot.cityName = "MUTATED"
        snapshot.compactStatusBar = false

        assertEquals("1201", settings.cityId)
        assertEquals("KAB. BANDUNG", settings.cityName)
        assertEquals("JAWA BARAT", settings.cityRegion)
        assertTrue(settings.compactStatusBar)
    }

    @Test
    fun `settings loadState validates cityId and falls back on malformed or blank fields`() {
        val settings = JadwalShalatSettings()
        val corrupted = JadwalShalatSettings.State().apply {
            cityId = "../etc/passwd"
            cityName = "   "
            cityRegion = ""
            reminderOffsetsText = "   "
            showCityName = false
            notifyOnTime = false
        }

        settings.loadState(corrupted)

        assertEquals(JadwalShalatSettings.DEFAULT_CITY_ID, settings.cityId)
        assertEquals(JadwalShalatSettings.DEFAULT_CITY_NAME, settings.cityName)
        assertEquals(JadwalShalatSettings.DEFAULT_CITY_REGION, settings.cityRegion)
        assertEquals(JadwalShalatSettings.DEFAULT_REMINDER_OFFSETS, settings.reminderOffsetsText)
        assertFalse(settings.showCityName)
        assertFalse(settings.notifyOnTime)
    }

    @Test
    fun `settings loadState migrates legacy v2 Jakarta city ID 1301 to v3 default ID`() {
        val settings = JadwalShalatSettings()
        settings.loadState(JadwalShalatSettings.State().apply {
            cityId = "1301"
            cityName = "KOTA JAKARTA"
        })
        assertEquals(JadwalShalatSettings.DEFAULT_CITY_ID, settings.cityId)
    }

    @Test
    fun `settings updateCity preserves region when newRegion is null`() {
        val settings = JadwalShalatSettings()
        settings.updateCity("1638", "KOTA MAKASSAR", "SULAWESI SELATAN")
        settings.updateCity("1638", "KOTA MAKASSAR BARU", null)

        assertEquals("1638", settings.cityId)
        assertEquals("KOTA MAKASSAR BARU", settings.cityName)
        assertEquals("SULAWESI SELATAN", settings.cityRegion)
    }

    @Test
    fun `settings concurrent reads, updates, and getState snapshots stay thread-safe`() {
        val settings = JadwalShalatSettings()
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(1)
        val failure = AtomicReference<Throwable?>(null)

        val tasks = (0 until 4).map { worker ->
            pool.submit {
                try {
                    latch.await(5, TimeUnit.SECONDS)
                    repeat(500) { i ->
                        val id = "${1300 + (worker * 10) + (i % 5)}"
                        settings.updateCity(id, "CITY $id", if (i % 2 == 0) "DKI JAKARTA" else "BALI")
                        val copy = settings.state
                        assertTrue(copy.cityId.isNotBlank())
                        assertTrue(copy.cityName.isNotBlank())
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                }
            }
        }
        latch.countDown()
        tasks.forEach { it.get(10, TimeUnit.SECONDS) }
        pool.shutdownNow()

        assertNull("Unexpected concurrent error: ${failure.get()}", failure.get())
    }

    @Test
    fun `cache save, getState defensive copy, and loadState work cleanly`() {
        val cache = JadwalShalatCache()
        cache.save("{\"today\":1}", "{\"tomorrow\":2}")

        val snapshot = cache.state
        assertEquals("{\"today\":1}", snapshot.cachedTodayJson)
        assertEquals("{\"tomorrow\":2}", snapshot.cachedTomorrowJson)

        snapshot.cachedTodayJson = "tampered"
        assertEquals("{\"today\":1}", cache.cachedTodayJson)

        val reloaded = JadwalShalatCache()
        reloaded.loadState(JadwalShalatCache.State().apply {
            cachedTodayJson = "{\"a\":1}"
            cachedTomorrowJson = null
        })
        assertEquals("{\"a\":1}", reloaded.cachedTodayJson)
        assertNull(reloaded.cachedTomorrowJson)
    }
}
