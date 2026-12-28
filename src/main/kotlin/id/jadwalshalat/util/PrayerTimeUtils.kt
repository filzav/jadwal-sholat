package id.jadwalshalat.util

import id.jadwalshalat.model.Countdown
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.model.ScheduledPrayer
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoField
import kotlin.math.ceil

object PrayerTimeUtils {
    val REMINDER_OFFSETS_MINUTES = listOf(15, 10, 5)
    val ZONE_WIB: ZoneId = ZoneId.of("Asia/Jakarta")
    val ZONE_WITA: ZoneId = ZoneId.of("Asia/Makassar")
    val ZONE_WIT: ZoneId = ZoneId.of("Asia/Jayapura")

    private val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")
    private val TIME_WITH_SECONDS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm:ss")
    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val BALI_WORD_REGEX = Regex("\\bBALI\\b")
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

    private val WIT_KEYWORDS = listOf(
        "PAPUA",
        "MALUKU",
        "MALUT",
    )

    private val WITA_KEYWORDS = listOf(
        "NUSA TENGGARA",
        "NTB",
        "NTT",
        "SULAWESI",
        "GORONTALO",
        "SULUT",
        "SULTENG",
        "SULSEL",
        "SULTRA",
        "SULBAR",
        "KALIMANTAN SELATAN",
        "KALIMANTAN TIMUR",
        "KALIMANTAN UTARA",
        "KALSEL",
        "KALTIM",
        "KALTARA",
    )

    fun zoneIdForRegion(region: String?): ZoneId {
        val normalized = region.orEmpty().trim().uppercase()
        if (normalized.isEmpty()) {
            return ZONE_WIB
        }
        if (WIT_KEYWORDS.any { normalized.contains(it) }) {
            return ZONE_WIT
        }
        if (WITA_KEYWORDS.any { normalized.contains(it) } || BALI_WORD_REGEX.containsMatchIn(normalized)) {
            return ZONE_WITA
        }
        return ZONE_WIB
    }

    fun zoneShortLabel(zoneId: ZoneId): String = when (zoneId) {
        ZONE_WIT -> "WIT"
        ZONE_WITA -> "WITA"
        ZONE_WIB -> "WIB"
        else -> zoneId.id
    }

    fun todayIso(date: LocalDate = LocalDate.now(ZONE_WIB)): String = date.format(DATE_FORMAT)

    fun tomorrowIso(date: LocalDate = LocalDate.now(ZONE_WIB)): String = date.plusDays(1).format(DATE_FORMAT)

    fun parseClock(time: String): LocalTime {
        val trimmed = time.trim()
        return if (trimmed.count { it == ':' } >= 2) {
            LocalTime.parse(trimmed, TIME_WITH_SECONDS_FORMAT)
        } else {
            LocalTime.parse(trimmed, TIME_FORMAT)
        }
    }

    fun isValidSchedule(schedule: DailySchedule): Boolean = parseSchedule(schedule) != null

    fun parseSchedule(schedule: DailySchedule): ParsedSchedule? {
        val fields = listOf<String?>(
            schedule.cityId,
            schedule.cityName,
            schedule.region,
            schedule.dateLabel,
            schedule.isoDate,
            schedule.imsak,
            schedule.subuh,
            schedule.terbit,
            schedule.dhuha,
            schedule.dzuhur,
            schedule.ashar,
            schedule.maghrib,
            schedule.isya,
        )
        if (fields.any { it.isNullOrBlank() }) {
            return null
        }

        return runCatching {
            val date = LocalDate.parse(schedule.isoDate.trim(), DATE_FORMAT)
            val zoneId = zoneIdForRegion(schedule.region)

            fun entry(name: String, rawTime: String): ScheduledPrayer {
                val trimmed = rawTime.trim()
                val localTime = parseClock(trimmed)
                return ScheduledPrayer(
                    baseName = name,
                    displayName = displayName(name, date),
                    timeText = trimmed,
                    localTime = localTime,
                    dateTime = LocalDateTime.of(date, localTime),
                )
            }

            val imsak = entry(PrayerName.IMSAK, schedule.imsak)
            val subuh = entry(PrayerName.SUBUH, schedule.subuh)
            val terbit = entry(PrayerName.TERBIT, schedule.terbit)
            val dhuha = entry(PrayerName.DHUHA, schedule.dhuha)
            val dzuhur = entry(PrayerName.DZUHUR, schedule.dzuhur)
            val ashar = entry(PrayerName.ASHAR, schedule.ashar)
            val maghrib = entry(PrayerName.MAGHRIB, schedule.maghrib)
            val isya = entry(PrayerName.ISYA, schedule.isya)

            val prayers = listOf(subuh, dzuhur, ashar, maghrib, isya)
            val displayBasic = listOf(subuh, terbit, dzuhur, ashar, maghrib, isya)
            val displayExtended = listOf(imsak, subuh, terbit, dhuha, dzuhur, ashar, maghrib, isya)
            val fingerprint = listOf(
                schedule.cityId,
                schedule.cityName,
                schedule.region,
                schedule.dateLabel,
                schedule.isoDate,
                imsak.timeText,
                subuh.timeText,
                terbit.timeText,
                dhuha.timeText,
                dzuhur.timeText,
                ashar.timeText,
                maghrib.timeText,
                isya.timeText,
            ).joinToString("|")

            ParsedSchedule(
                schedule = schedule,
                date = date,
                zoneId = zoneId,
                zoneShortLabel = zoneShortLabel(zoneId),
                prayers = prayers,
                displayBasic = displayBasic,
                displayExtended = displayExtended,
                subuhDateTime = subuh.dateTime,
                isyaTime = isya.localTime,
                hijriLabel = hijriDateLabelOrNull(date),
                fingerprint = fingerprint,
            )
        }.getOrNull()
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

    fun hijriDateLabelOrNull(date: LocalDate = LocalDate.now(ZONE_WIB)): String? {
        return runCatching {
            val hijri = HijrahDate.from(date)
            val day = hijri.get(ChronoField.DAY_OF_MONTH)
            val monthIndex = (hijri.get(ChronoField.MONTH_OF_YEAR) - 1).coerceIn(0, HIJRI_MONTHS.lastIndex)
            val year = hijri.get(ChronoField.YEAR)
            "$day ${HIJRI_MONTHS[monthIndex]} $year H"
        }.getOrNull()
    }

    fun hijriDateLabel(date: LocalDate = LocalDate.now(ZONE_WIB)): String {
        return hijriDateLabelOrNull(date).orEmpty()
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

    fun remainingMinutesForNotification(remainingMillis: Long, crossedOffsetMinutes: Int): Int {
        val actualMinutes = ceil(remainingMillis.coerceAtLeast(1L) / 60_000.0).toInt().coerceAtLeast(1)
        return minOf(crossedOffsetMinutes, actualMinutes)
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
        parsed: ParsedSchedule,
        next: NextPrayer,
        now: LocalDateTime = LocalDateTime.now(parsed.zoneId),
    ): Int {
        val nextIndex = parsed.prayers.indexOfFirst { it.dateTime == next.target }
        val windowStart = when {
            nextIndex > 0 -> parsed.prayers[nextIndex - 1].dateTime
            nextIndex == 0 -> LocalDateTime.of(parsed.date.minusDays(1), parsed.isyaTime)
            else -> LocalDateTime.of(parsed.date, parsed.isyaTime)
        }
        val totalMillis = Duration.between(windowStart, next.target).toMillis().coerceAtLeast(1L)
        val elapsedMillis = Duration.between(windowStart, now).toMillis().coerceIn(0L, totalMillis)
        return ((elapsedMillis * 100L) / totalMillis).toInt().coerceIn(0, 100)
    }

    fun prayerProgressPercent(
        schedule: DailySchedule,
        next: NextPrayer,
        now: LocalDateTime = LocalDateTime.now(zoneIdForRegion(schedule.region)),
    ): Int {
        val parsed = parseSchedule(schedule)
        if (parsed != null) {
            return prayerProgressPercent(parsed, next, now)
        }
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

    fun displayName(prayerName: String, date: LocalDate = LocalDate.now(ZONE_WIB)): String {
        if (prayerName == PrayerName.DZUHUR && date.dayOfWeek.value == 5) {
            return "${PrayerName.DZUHUR} (Jumu'ah)"
        }
        return prayerName
    }

    fun nextPrayer(parsed: ParsedSchedule, now: LocalDateTime = LocalDateTime.now(parsed.zoneId)): NextPrayer? {
        for (prayer in parsed.prayers) {
            if (!prayer.dateTime.isBefore(now)) {
                return NextPrayer(
                    name = prayer.displayName,
                    time = prayer.timeText,
                    target = prayer.dateTime,
                    remainingMillis = Duration.between(now, prayer.dateTime).toMillis(),
                    zoneId = parsed.zoneId,
                )
            }
        }
        return null
    }

    fun nextPrayer(
        schedule: DailySchedule,
        now: LocalDateTime = LocalDateTime.now(zoneIdForRegion(schedule.region)),
    ): NextPrayer? {
        val parsed = parseSchedule(schedule)
        if (parsed != null) {
            return nextPrayer(parsed, now)
        }
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(now.toLocalDate())
        val zoneId = zoneIdForRegion(schedule.region)
        for (prayer in schedule.prayerTimes()) {
            val target = LocalDateTime.of(scheduleDate, parseClock(prayer.time))
            if (!target.isBefore(now)) {
                return NextPrayer(
                    name = displayName(prayer.name, scheduleDate),
                    time = prayer.time,
                    target = target,
                    remainingMillis = Duration.between(now, target).toMillis(),
                    zoneId = zoneId,
                )
            }
        }
        return null
    }
}
