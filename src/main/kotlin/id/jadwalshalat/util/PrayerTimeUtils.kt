package id.jadwalshalat.util

import id.jadwalshalat.model.Countdown
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.model.PrayerType
import id.jadwalshalat.model.ScheduledPrayer
import java.time.DayOfWeek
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
    val REMINDER_OFFSETS_MINUTES: List<Int> = ReminderPolicy.DEFAULT_OFFSETS_MINUTES
    val ZONE_WIB: ZoneId = IndonesianTimeZones.ZONE_WIB
    val ZONE_WITA: ZoneId = IndonesianTimeZones.ZONE_WITA
    val ZONE_WIT: ZoneId = IndonesianTimeZones.ZONE_WIT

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

    fun zoneIdForRegion(region: String?): ZoneId = IndonesianTimeZones.zoneIdForRegion(region)

    fun zoneShortLabel(zoneId: ZoneId): String = IndonesianTimeZones.shortLabel(zoneId)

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
            val zoneId = IndonesianTimeZones.zoneIdForRegion(schedule.region)

            fun entry(type: PrayerType, rawTime: String): ScheduledPrayer {
                val trimmed = rawTime.trim()
                val localTime = parseClock(trimmed)
                return ScheduledPrayer(
                    type = type,
                    displayName = displayName(type, date),
                    timeText = trimmed,
                    localTime = localTime,
                    dateTime = LocalDateTime.of(date, localTime),
                )
            }

            val imsak = entry(PrayerType.IMSAK, schedule.imsak)
            val subuh = entry(PrayerType.SUBUH, schedule.subuh)
            val terbit = entry(PrayerType.TERBIT, schedule.terbit)
            val dhuha = entry(PrayerType.DHUHA, schedule.dhuha)
            val dzuhur = entry(PrayerType.DZUHUR, schedule.dzuhur)
            val ashar = entry(PrayerType.ASHAR, schedule.ashar)
            val maghrib = entry(PrayerType.MAGHRIB, schedule.maghrib)
            val isya = entry(PrayerType.ISYA, schedule.isya)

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
                zoneShortLabel = IndonesianTimeZones.shortLabel(zoneId),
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

    fun hasValidReminderOffsets(raw: String?): Boolean = ReminderPolicy.hasValidOffsets(raw)

    fun parseReminderOffsets(raw: String?): List<Int> = ReminderPolicy.parseOffsets(raw)

    fun shouldFireReminder(
        offsetMinutes: Int,
        remainingMillis: Long,
        previousRemainingMillis: Long?,
    ): Boolean = ReminderPolicy.shouldFireReminder(offsetMinutes, remainingMillis, previousRemainingMillis)

    fun reminderOffsetToFire(
        remainingMillis: Long,
        previousRemainingMillis: Long?,
        offsets: List<Int> = REMINDER_OFFSETS_MINUTES,
    ): Int? = ReminderPolicy.offsetToFire(remainingMillis, previousRemainingMillis, offsets)

    fun remainingMinutesForNotification(remainingMillis: Long, crossedOffsetMinutes: Int): Int {
        return ReminderPolicy.remainingMinutesForNotification(remainingMillis, crossedOffsetMinutes)
    }

    fun reminderKey(isoDate: String, prayerName: String, offsetMinutes: Int): String {
        return ReminderPolicy.reminderKey(isoDate, prayerName, offsetMinutes)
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
        return progressPercentBetween(windowStart, next.target, now)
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
        return progressPercentBetween(windowStart, next.target, now)
    }

    private fun progressPercentBetween(
        windowStart: LocalDateTime,
        target: LocalDateTime,
        now: LocalDateTime,
    ): Int {
        val totalMillis = Duration.between(windowStart, target).toMillis().coerceAtLeast(1L)
        val elapsedMillis = Duration.between(windowStart, now).toMillis().coerceIn(0L, totalMillis)
        return ((elapsedMillis * 100L) / totalMillis).toInt().coerceIn(0, 100)
    }

    fun displayName(type: PrayerType, date: LocalDate = LocalDate.now(ZONE_WIB)): String {
        if (type == PrayerType.DZUHUR && date.dayOfWeek == DayOfWeek.FRIDAY) {
            return "${PrayerName.DZUHUR} (Jumu'ah)"
        }
        return type.label
    }

    fun displayName(prayerName: String, date: LocalDate = LocalDate.now(ZONE_WIB)): String {
        if (prayerName == PrayerName.DZUHUR && date.dayOfWeek == DayOfWeek.FRIDAY) {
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
