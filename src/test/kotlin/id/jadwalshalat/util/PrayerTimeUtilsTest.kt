package id.jadwalshalat.util

import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.PrayerName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class PrayerTimeUtilsTest {
    private val sampleSchedule = DailySchedule(
        cityId = "1301",
        cityName = "KOTA JAKARTA",
        region = "DKI JAKARTA",
        dateLabel = "Jumat, 18/12/2026",
        isoDate = "2026-12-18",
        imsak = "04:05",
        subuh = "04:15",
        terbit = "05:35",
        dhuha = "06:00",
        dzuhur = "11:55",
        ashar = "15:20",
        maghrib = "18:05",
        isya = "19:20",
    )

    @Test
    fun `countdown formats normal, zero, negative, and 24h+ durations`() {
        assertEquals("01:05:09", PrayerTimeUtils.countdown((3600 + 5 * 60 + 9) * 1000L).toString())
        assertEquals("00:00:00", PrayerTimeUtils.countdown(0L).toString())
        assertEquals("00:00:00", PrayerTimeUtils.countdown(-5000L).toString())
        assertEquals("25:00:00", PrayerTimeUtils.countdown(25 * 3_600_000L).toString())
    }

    @Test
    fun `reminderOffsetToFire returns only smallest crossed offset after sleep or lag`() {
        // Jumped from 20 minutes remaining straight to 4 minutes remaining (crossed 15, 10, and 5)
        val offset = PrayerTimeUtils.reminderOffsetToFire(
            remainingMillis = 4 * 60_000L,
            previousRemainingMillis = 20 * 60_000L,
        )
        assertEquals(5, offset)
    }

    @Test
    fun `remainingMinutesForNotification caps stale crossed offset to actual remaining minutes`() {
        assertEquals(15, PrayerTimeUtils.remainingMinutesForNotification(14 * 60_000L + 59_000L, 15))
        assertEquals(5, PrayerTimeUtils.remainingMinutesForNotification(4 * 60_000L + 59_000L, 5))
        assertEquals(2, PrayerTimeUtils.remainingMinutesForNotification(80_000L, 5))
        assertEquals(1, PrayerTimeUtils.remainingMinutesForNotification(30_000L, 5))
    }

    @Test
    fun `reminderOffsetToFire returns matching offset on normal crossing`() {
        assertEquals(
            15,
            PrayerTimeUtils.reminderOffsetToFire(
                remainingMillis = 14 * 60_000L + 59_000L,
                previousRemainingMillis = 15 * 60_000L + 1_000L,
            ),
        )
        assertEquals(
            10,
            PrayerTimeUtils.reminderOffsetToFire(
                remainingMillis = 9 * 60_000L + 59_500L,
                previousRemainingMillis = 10 * 60_000L + 500L,
            ),
        )
        assertNull(
            PrayerTimeUtils.reminderOffsetToFire(
                remainingMillis = 12 * 60_000L,
                previousRemainingMillis = 12 * 60_000L + 1_000L,
            ),
        )
    }

    @Test
    fun `shouldFireReminder handles first tick landing within 2 seconds of threshold`() {
        assertTrue(PrayerTimeUtils.shouldFireReminder(15, 15 * 60_000L - 1_000L, null))
        assertFalse(PrayerTimeUtils.shouldFireReminder(15, 15 * 60_000L - 3_000L, null))
        assertFalse(PrayerTimeUtils.shouldFireReminder(15, 0L, 1_000L))
    }

    @Test
    fun `nextPrayer returns Friday Jumah label for Dzuhur and null after Isya`() {
        // 2026-12-18 is a Friday
        val beforeDzuhur = LocalDateTime.of(2026, 12, 18, 11, 30)
        val next = PrayerTimeUtils.nextPrayer(sampleSchedule, beforeDzuhur)
        assertEquals("${PrayerName.DZUHUR} (Jumu'ah)", next?.name)
        assertEquals("11:55", next?.time)

        val afterIsya = LocalDateTime.of(2026, 12, 18, 20, 0)
        assertNull(PrayerTimeUtils.nextPrayer(sampleSchedule, afterIsya))
    }

    @Test
    fun `displayName uses schedule date for Friday check`() {
        val friday = LocalDate.of(2026, 12, 18)
        val saturday = LocalDate.of(2026, 12, 19)
        assertEquals("Dzuhur (Jumu'ah)", PrayerTimeUtils.displayName(PrayerName.DZUHUR, friday))
        assertEquals("Dzuhur", PrayerTimeUtils.displayName(PrayerName.DZUHUR, saturday))
    }

    @Test
    fun `formatCountdown supports compact mode when 15 minutes or more`() {
        assertEquals("1h 30m", PrayerTimeUtils.formatCountdown(90 * 60_000L, compact = true))
        assertEquals("15m", PrayerTimeUtils.formatCountdown(15 * 60_000L, compact = true))
        assertEquals("00:14:59", PrayerTimeUtils.formatCountdown(14 * 60_000L + 59_000L, compact = true))
        assertEquals("01:30:00", PrayerTimeUtils.formatCountdown(90 * 60_000L, compact = false))
    }

    @Test
    fun `parseReminderOffsets parses valid values and falls back on invalid input`() {
        assertEquals(listOf(30, 10, 5), PrayerTimeUtils.parseReminderOffsets("5, 30, 10, 10, 999, -1, abc"))
        assertEquals(PrayerTimeUtils.REMINDER_OFFSETS_MINUTES, PrayerTimeUtils.parseReminderOffsets(""))
        assertEquals(PrayerTimeUtils.REMINDER_OFFSETS_MINUTES, PrayerTimeUtils.parseReminderOffsets("invalid"))
    }

    @Test
    fun `hijriDateLabel formats Hijri date cleanly and handles out-of-range dates safely`() {
        val label = PrayerTimeUtils.hijriDateLabel(LocalDate.of(2026, 12, 18))
        assertTrue(label.endsWith(" H"))
        assertTrue(label.contains("1448"))

        assertNull(PrayerTimeUtils.hijriDateLabelOrNull(LocalDate.of(1700, 1, 1)))
        assertEquals("", PrayerTimeUtils.hijriDateLabel(LocalDate.of(2300, 1, 1)))
    }

    @Test
    fun `zoneIdForRegion maps Indonesian provinces to WIB, WITA, and WIT`() {
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion("DKI JAKARTA"))
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion("JAWA BARAT"))
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion("KALIMANTAN BARAT"))
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion("KALIMANTAN TENGAH"))
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion("KEPULAUAN BANGKA BELITUNG"))
        assertEquals(PrayerTimeUtils.ZONE_WIB, PrayerTimeUtils.zoneIdForRegion(null))

        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("BALI"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("SULAWESI SELATAN"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("GORONTALO"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("KALIMANTAN TIMUR"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("KALIMANTAN SELATAN"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("KALIMANTAN UTARA"))
        assertEquals(PrayerTimeUtils.ZONE_WITA, PrayerTimeUtils.zoneIdForRegion("NUSA TENGGARA TIMUR"))

        assertEquals(PrayerTimeUtils.ZONE_WIT, PrayerTimeUtils.zoneIdForRegion("PAPUA"))
        assertEquals(PrayerTimeUtils.ZONE_WIT, PrayerTimeUtils.zoneIdForRegion("PAPUA BARAT DAYA"))
        assertEquals(PrayerTimeUtils.ZONE_WIT, PrayerTimeUtils.zoneIdForRegion("MALUKU UTARA"))

        assertEquals("WIB", PrayerTimeUtils.zoneShortLabel(PrayerTimeUtils.ZONE_WIB))
        assertEquals("WITA", PrayerTimeUtils.zoneShortLabel(PrayerTimeUtils.ZONE_WITA))
        assertEquals("WIT", PrayerTimeUtils.zoneShortLabel(PrayerTimeUtils.ZONE_WIT))
    }

    @Test
    fun `parseSchedule validates times and detects fingerprint updates`() {
        val parsed = PrayerTimeUtils.parseSchedule(sampleSchedule)
        assertNotNull(parsed)
        assertEquals("WIB", parsed?.zoneShortLabel)

        val changedTime = PrayerTimeUtils.parseSchedule(sampleSchedule.copy(maghrib = "18:06"))
        assertNotNull(changedTime)
        assertNotEquals(parsed?.fingerprint, changedTime?.fingerprint)

        assertNull(PrayerTimeUtils.parseSchedule(sampleSchedule.copy(subuh = "--:--")))
        assertNull(PrayerTimeUtils.parseSchedule(sampleSchedule.copy(isoDate = "not-a-date")))
        assertFalse(PrayerTimeUtils.isValidSchedule(sampleSchedule.copy(cityName = "   ")))
    }

    @Test
    fun `displayTimes includes Imsak and Dhuha only when enabled`() {
        val defaultNames = sampleSchedule.displayTimes(includeImsakAndDhuha = false).map { it.name }
        assertEquals(
            listOf(
                PrayerName.SUBUH,
                PrayerName.TERBIT,
                PrayerName.DZUHUR,
                PrayerName.ASHAR,
                PrayerName.MAGHRIB,
                PrayerName.ISYA,
            ),
            defaultNames,
        )

        val extendedNames = sampleSchedule.displayTimes(includeImsakAndDhuha = true).map { it.name }
        assertEquals(
            listOf(
                PrayerName.IMSAK,
                PrayerName.SUBUH,
                PrayerName.TERBIT,
                PrayerName.DHUHA,
                PrayerName.DZUHUR,
                PrayerName.ASHAR,
                PrayerName.MAGHRIB,
                PrayerName.ISYA,
            ),
            extendedNames,
        )
    }

    @Test
    fun `prayerProgressPercent computes midpoint accurately`() {
        val now = LocalDateTime.of(2026, 12, 18, 13, 37, 30) // halfway between Dzuhur 11:55 and Ashar 15:20 (205 mins)
        val next = PrayerTimeUtils.nextPrayer(sampleSchedule, now)!!
        val percent = PrayerTimeUtils.prayerProgressPercent(sampleSchedule, next, now)
        assertEquals(50, percent)
    }

    @Test
    fun `parseClock handles whitespace, single-digit hour, and seconds`() {
        assertEquals(java.time.LocalTime.of(4, 15), PrayerTimeUtils.parseClock(" 04:15 "))
        assertEquals(java.time.LocalTime.of(4, 15), PrayerTimeUtils.parseClock("4:15"))
        assertEquals(java.time.LocalTime.of(4, 15, 30), PrayerTimeUtils.parseClock("04:15:30"))
    }

    @Test
    fun `hasValidReminderOffsets validates range and syntax`() {
        assertTrue(PrayerTimeUtils.hasValidReminderOffsets("15, 10, 5"))
        assertTrue(PrayerTimeUtils.hasValidReminderOffsets("1; 120"))
        assertFalse(PrayerTimeUtils.hasValidReminderOffsets(""))
        assertFalse(PrayerTimeUtils.hasValidReminderOffsets("15, abc"))
        assertFalse(PrayerTimeUtils.hasValidReminderOffsets("0, 5"))
        assertFalse(PrayerTimeUtils.hasValidReminderOffsets("15, 121"))
    }

    @Test
    fun `nextPrayer uses schedule isoDate so yesterday schedule returns null`() {
        val nextDayMorning = LocalDateTime.of(2026, 12, 19, 3, 0)
        assertNull(PrayerTimeUtils.nextPrayer(sampleSchedule, nextDayMorning))
    }

    @Test
    fun `prayerProgressPercent handles overnight window after Isya`() {
        val tomorrowSubuh = id.jadwalshalat.model.NextPrayer(
            name = PrayerName.SUBUH,
            time = "04:15",
            target = LocalDateTime.of(2026, 12, 19, 4, 15),
            remainingMillis = java.time.Duration.ofHours(4).toMillis(),
        )
        // Isya is 19:20 -> Subuh 04:15 = 535 minutes; 23:47:30 is ~50% through
        val now = LocalDateTime.of(2026, 12, 18, 23, 47, 30)
        val percent = PrayerTimeUtils.prayerProgressPercent(sampleSchedule, tomorrowSubuh, now)
        assertEquals(50, percent)
    }
}
