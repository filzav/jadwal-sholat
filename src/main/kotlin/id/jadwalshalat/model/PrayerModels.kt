package id.jadwalshalat.model

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

enum class PrayerType(
    val label: String,
    val isObligatory: Boolean,
) {
    IMSAK(PrayerName.IMSAK, isObligatory = false),
    SUBUH(PrayerName.SUBUH, isObligatory = true),
    TERBIT(PrayerName.TERBIT, isObligatory = false),
    DHUHA(PrayerName.DHUHA, isObligatory = false),
    DZUHUR(PrayerName.DZUHUR, isObligatory = true),
    ASHAR(PrayerName.ASHAR, isObligatory = true),
    MAGHRIB(PrayerName.MAGHRIB, isObligatory = true),
    ISYA(PrayerName.ISYA, isObligatory = true),
}

data class City(
    val id: String,
    val lokasi: String,
)

data class DailySchedule(
    val cityId: String,
    val cityName: String,
    val region: String,
    val dateLabel: String,
    val isoDate: String,
    val imsak: String,
    val subuh: String,
    val terbit: String,
    val dhuha: String,
    val dzuhur: String,
    val ashar: String,
    val maghrib: String,
    val isya: String,
) {
    fun prayerTimes(): List<PrayerTime> = listOf(
        PrayerTime(PrayerName.SUBUH, subuh),
        PrayerTime(PrayerName.DZUHUR, dzuhur),
        PrayerTime(PrayerName.ASHAR, ashar),
        PrayerTime(PrayerName.MAGHRIB, maghrib),
        PrayerTime(PrayerName.ISYA, isya),
    )

    fun displayTimes(includeImsakAndDhuha: Boolean = false): List<PrayerTime> = buildList {
        if (includeImsakAndDhuha) {
            add(PrayerTime(PrayerName.IMSAK, imsak))
        }
        add(PrayerTime(PrayerName.SUBUH, subuh))
        add(PrayerTime(PrayerName.TERBIT, terbit))
        if (includeImsakAndDhuha) {
            add(PrayerTime(PrayerName.DHUHA, dhuha))
        }
        add(PrayerTime(PrayerName.DZUHUR, dzuhur))
        add(PrayerTime(PrayerName.ASHAR, ashar))
        add(PrayerTime(PrayerName.MAGHRIB, maghrib))
        add(PrayerTime(PrayerName.ISYA, isya))
    }
}

data class ScheduledPrayer(
    val type: PrayerType,
    val displayName: String,
    val timeText: String,
    val localTime: LocalTime,
    val dateTime: LocalDateTime,
) {
    val baseName: String
        get() = type.label
}

data class ParsedSchedule(
    val schedule: DailySchedule,
    val date: LocalDate,
    val zoneId: ZoneId,
    val zoneShortLabel: String,
    val prayers: List<ScheduledPrayer>,
    val displayBasic: List<ScheduledPrayer>,
    val displayExtended: List<ScheduledPrayer>,
    val subuhDateTime: LocalDateTime,
    val isyaTime: LocalTime,
    val hijriLabel: String?,
    val fingerprint: String,
) {
    fun displayEntries(includeImsakAndDhuha: Boolean): List<ScheduledPrayer> {
        return if (includeImsakAndDhuha) displayExtended else displayBasic
    }
}

data class PrayerTime(
    val name: String,
    val time: String,
)

object PrayerName {
    const val IMSAK = "Imsak"
    const val SUBUH = "Subuh"
    const val TERBIT = "Terbit"
    const val DHUHA = "Dhuha"
    const val DZUHUR = "Dzuhur"
    const val ASHAR = "Ashar"
    const val MAGHRIB = "Maghrib"
    const val ISYA = "Isya"
}

data class NextPrayer(
    val name: String,
    val time: String,
    val target: LocalDateTime,
    val remainingMillis: Long,
    val zoneId: ZoneId = ZoneId.systemDefault(),
)

data class Countdown(
    val hours: String,
    val minutes: String,
    val seconds: String,
) {
    override fun toString(): String = "$hours:$minutes:$seconds"
}
