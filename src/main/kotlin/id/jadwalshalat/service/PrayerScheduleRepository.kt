package id.jadwalshalat.service

import com.google.gson.Gson
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.settings.JadwalShalatCache
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.IndonesianTimeZones
import id.jadwalshalat.util.PrayerTimeUtils
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal data class FetchedSchedules(
    val today: ParsedSchedule,
    val tomorrow: ParsedSchedule?,
    val todayJson: String,
    val tomorrowJson: String?,
)

internal data class CachedSchedules(
    val today: ParsedSchedule,
    val tomorrow: ParsedSchedule?,
)

/**
 * Handles loading cached schedules and fetching today + tomorrow schedules concurrently,
 * including automatic date adjustment when a city's Indonesian timezone differs from the prior estimate.
 */
internal class PrayerScheduleRepository(
    private val clockProvider: () -> Instant,
    private val scheduleFetcher: (cityId: String, isoDate: String, indicator: ProgressIndicator?) -> DailySchedule,
    private val executorProvider: () -> Executor,
    private val isDisposed: () -> Boolean,
) {
    private val gson = Gson()

    fun loadCached(settings: JadwalShalatSettings, cache: JadwalShalatCache): CachedSchedules? {
        val requestedCityId = settings.cityId
        val candidates = listOfNotNull(
            parseCachedJson(cache.cachedTodayJson),
            parseCachedJson(cache.cachedTomorrowJson),
        ).filter { it.schedule.cityId == requestedCityId }

        val candidateZone = candidates.firstOrNull()?.zoneId
            ?: IndonesianTimeZones.zoneIdForRegion(settings.cityRegion)
        val todayDate = ZonedDateTime.ofInstant(clockProvider(), candidateZone).toLocalDate()
        val tomorrowDate = todayDate.plusDays(1)

        val cachedToday = candidates.firstOrNull { it.date == todayDate } ?: return null
        val cachedTomorrow = candidates.firstOrNull { it.date == tomorrowDate }
        return CachedSchedules(today = cachedToday, tomorrow = cachedTomorrow)
    }

    fun fetchForCity(
        cityId: String,
        estimatedRegion: String,
        indicator: ProgressIndicator?,
    ): FetchedSchedules {
        val estimatedZone = IndonesianTimeZones.zoneIdForRegion(estimatedRegion)
        val initialTodayDate = ZonedDateTime.ofInstant(clockProvider(), estimatedZone).toLocalDate()

        var loaded = fetchTodayAndTomorrow(cityId, initialTodayDate, indicator)
        val actualZone = loaded.today.zoneId
        val actualTodayDate = ZonedDateTime.ofInstant(clockProvider(), actualZone).toLocalDate()

        if (actualTodayDate != initialTodayDate) {
            val reusedToday = loaded.tomorrow?.takeIf { it.date == actualTodayDate }
            loaded = if (reusedToday != null) {
                val actualTomorrowIso = PrayerTimeUtils.tomorrowIso(actualTodayDate)
                val nextDay = runCatching {
                    scheduleFetcher(cityId, actualTomorrowIso, indicator)
                }.onFailure { err ->
                    if (err is ProcessCanceledException) throw err
                    LOG.warn("Failed to load tomorrow's prayer schedule after timezone adjustment", err)
                }.getOrNull()?.let(PrayerTimeUtils::parseSchedule)
                CachedSchedules(today = reusedToday, tomorrow = nextDay)
            } else {
                fetchTodayAndTomorrow(cityId, actualTodayDate, indicator)
            }
        }

        return FetchedSchedules(
            today = loaded.today,
            tomorrow = loaded.tomorrow,
            todayJson = gson.toJson(loaded.today.schedule),
            tomorrowJson = loaded.tomorrow?.let { gson.toJson(it.schedule) },
        )
    }

    private fun parseCachedJson(json: String?): ParsedSchedule? {
        if (json.isNullOrBlank()) return null
        val parsed = runCatching { gson.fromJson(json, DailySchedule::class.java) }.getOrNull() ?: return null
        return PrayerTimeUtils.parseSchedule(parsed)
    }

    private fun fetchTodayAndTomorrow(
        cityId: String,
        todayDate: LocalDate,
        indicator: ProgressIndicator?,
    ): CachedSchedules {
        val todayIso = PrayerTimeUtils.todayIso(todayDate)
        val tomorrowIso = PrayerTimeUtils.tomorrowIso(todayDate)

        val tomorrowFuture = CompletableFuture.supplyAsync(
            {
                try {
                    val raw = scheduleFetcher(cityId, tomorrowIso, indicator)
                    PrayerTimeUtils.parseSchedule(raw)
                } catch (cancelled: ProcessCanceledException) {
                    throw cancelled
                } catch (error: Exception) {
                    LOG.warn("Failed to load tomorrow's prayer schedule", error)
                    null
                }
            },
            executorProvider(),
        )

        val todayParsed = try {
            val todayRaw = scheduleFetcher(cityId, todayIso, indicator)
            PrayerTimeUtils.parseSchedule(todayRaw)
                ?: throw IllegalStateException("myQuran returned an invalid prayer schedule")
        } catch (error: Throwable) {
            tomorrowFuture.cancel(true)
            throw error
        }

        val tomorrowParsed = awaitFutureCancellable(tomorrowFuture, indicator)
        return CachedSchedules(today = todayParsed, tomorrow = tomorrowParsed)
    }

    private fun <T> awaitFutureCancellable(
        future: CompletableFuture<T>,
        indicator: ProgressIndicator?,
    ): T? {
        while (true) {
            indicator?.checkCanceled()
            try {
                return future.get(FUTURE_POLL_MILLIS, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (isDisposed()) {
                    future.cancel(true)
                    return null
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                future.cancel(true)
                indicator?.checkCanceled()
                return null
            } catch (error: Exception) {
                if (error.cause is ProcessCanceledException) {
                    throw error.cause as ProcessCanceledException
                }
                LOG.warn("Failed awaiting tomorrow schedule fetch", error)
                return null
            }
        }
    }

    companion object {
        private val LOG = Logger.getInstance(PrayerScheduleRepository::class.java)
        private const val FUTURE_POLL_MILLIS = 200L
    }
}
