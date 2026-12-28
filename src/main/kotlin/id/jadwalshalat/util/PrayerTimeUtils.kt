package id.jadwalshalat.util

import id.jadwalshalat.model.Countdown
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.PrayerName
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import kotlin.math.ceil

object PrayerTimeUtils {
    val REMINDER_OFFSETS_MINUTES = listOf(15, 10, 5)
    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
    private val TIME_WITH_SECONDS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm:ss")
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val HIJRI_MONTHS = listOf(
        "Muharram",
        "Safar",
        "Rabiul Awal",
        "Rabiul Akhir",
        "Jumadil Awal",
        "Jumadil Akhir",
        "Rajab",
        "Syaban",
        "Ramadan",
        "Syawal",
        "Zulqaidah",
        "Zulhijjah",
    )

    fun todayIso(date: LocalDate = LocalDate.now()): String = date.format(DATE_FORMAT)

    fun tomorrowIso(date: LocalDate = LocalDate.now()): String = date.plusDays(1).format(DATE_FORMAT)

    fun parseClock(time: String): LocalTime {
        val trimmed = time.trim()
        return if (trimmed.count { it == ':' } >= 2) {
            LocalTime.parse(trimmed, TIME_WITH_SECONDS_FORMAT)
        } else {
            LocalTime.parse(trimmed, TIME_FORMAT)
        }
    }

    fun hasValidReminderOffsets(raw: String?): Boolean {
        val tokens = raw.orEmpty()
            .split(',', ';', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { token ->
            val value = token.toIntOrNull()
            value != null && value in 1..120
        }
    }

    fun hijriDateLabel(date: LocalDate = LocalDate.now()): String {
        val hijri = HijrahDate.from(date)
        val day = hijri.get(ChronoField.DAY_OF_MONTH)
        val monthIndex = (hijri.get(ChronoField.MONTH_OF_YEAR) - 1).coerceIn(0, HIJRI_MONTHS.lastIndex)
        val year = hijri.get(ChronoField.YEAR)
        return "$day ${HIJRI_MONTHS[monthIndex]} $year H"
    }

    fun countdown(remainingMillis: Long): Countdown {
        val clamped = remainingMillis.coerceAtLeast(0)
        val hours = (clamped / 3_600_000).toString().padStart(2, '0')
        val minutes = ((clamped / 60_000) % 60).toString().padStart(2, '0')
        val seconds = ((clamped / 1_000) % 60).toString().padStart(2, '0')
        return Countdown(hours, minutes, seconds)
    }

    fun formatCountdown(remainingMillis: Long, compact: Boolean): String {
        val clamped = remainingMillis.coerceAtLeast(0)
        if (!compact || clamped < 15 * 60_000L) {
            return countdown(clamped).toString()
        }
        val totalMinutes = ceil(clamped / 60_000.0).toLong()
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return if (hours > 0) {
            "${hours}h ${minutes.toString().padStart(2, '0')}m"
        } else {
            "${minutes}m"
        }
    }

    fun parseReminderOffsets(raw: String?): List<Int> {
        val parsed = raw.orEmpty()
            .split(',', ';', ' ')
            .mapNotNull { token -> token.trim().toIntOrNull() }
            .filter { it in 1..120 }
            .distinct()
            .sortedDescending()
        return parsed.ifEmpty { REMINDER_OFFSETS_MINUTES }
    }

    fun remainingMinutesCeil(remainingMillis: Long): Int {
        return ceil(remainingMillis / 60_000.0).toInt()
    }

    /**
     * Fires when remaining time crosses an offset, or when the first tick lands
     * within two seconds of that offset. Skipped offsets are still delivered if
     * a later tick jumps across them (sleep, lag).
     */
    fun shouldFireReminder(
        offsetMinutes: Int,
        remainingMillis: Long,
        previousRemainingMillis: Long?,
    ): Boolean {
        val threshold = offsetMinutes * 60_000L
        if (remainingMillis <= 0 || remainingMillis > threshold) {
            return false
        }
        val crossed = previousRemainingMillis != null && previousRemainingMillis > threshold
        val landedOnOffset = previousRemainingMillis == null &&
            remainingMillis > threshold - 2_000
        return crossed || landedOnOffset
    }

    /**
     * Returns the single most relevant (smallest) reminder offset that should fire on this tick,
     * avoiding firing multiple stale offsets simultaneously after sleep or lag.
     */
    fun reminderOffsetToFire(
        remainingMillis: Long,
        previousRemainingMillis: Long?,
        offsets: List<Int> = REMINDER_OFFSETS_MINUTES,
    ): Int? {
        return offsets
            .sorted()
            .firstOrNull { offset -> shouldFireReminder(offset, remainingMillis, previousRemainingMillis) }
    }

    fun prayerProgressPercent(
        schedule: DailySchedule,
        next: NextPrayer,
        now: LocalDateTime = LocalDateTime.now(),
    ): Int {
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(now.toLocalDate())
        val times = schedule.prayerTimes().map { LocalDateTime.of(scheduleDate, parseClock(it.time)) }
        val nextIndex = times.indexOfFirst { it == next.target }
        val windowStart = when {
            nextIndex > 0 -> times[nextIndex - 1]
            nextIndex == 0 -> LocalDateTime.of(scheduleDate.minusDays(1), parseClock(schedule.isya))
            else -> LocalDateTime.of(scheduleDate, parseClock(schedule.isya))
        }
        val totalMillis = Duration.between(windowStart, next.target).toMillis().coerceAtLeast(1L)
        val elapsedMillis = Duration.between(windowStart, now).toMillis().coerceIn(0L, totalMillis)
        return ((elapsedMillis * 100L) / totalMillis).toInt().coerceIn(0, 100)
    }

    fun reminderKey(isoDate: String, prayerName: String, offsetMinutes: Int): String {
        return "$isoDate|$prayerName|$offsetMinutes"
    }

    fun displayName(prayerName: String, date: LocalDate = LocalDate.now()): String {
        if (prayerName == PrayerName.DZUHUR && date.dayOfWeek.value == 5) {
            return "${PrayerName.DZUHUR} (Jumu'ah)"
        }
        return prayerName
    }

    fun nextPrayer(schedule: DailySchedule, now: LocalDateTime = LocalDateTime.now()): NextPrayer? {
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(now.toLocalDate())
        for (prayer in schedule.prayerTimes()) {
            val target = LocalDateTime.of(scheduleDate, parseClock(prayer.time))
            if (!target.isBefore(now)) {
                return NextPrayer(
                    name = displayName(prayer.name, scheduleDate),
                    time = prayer.time,
                    target = target,
                    remainingMillis = Duration.between(now, target).toMillis(),
                )
            }
        }
        return null
    }
}
