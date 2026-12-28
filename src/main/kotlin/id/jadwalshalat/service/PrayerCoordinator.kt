package id.jadwalshalat.service

import com.google.gson.Gson
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.AppExecutorUtil
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.api.MyQuranClient
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.ui.PrayerNotifier
import id.jadwalshalat.util.PrayerTimeUtils
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@Service(Service.Level.APP)
class PrayerCoordinator : Disposable {
    @Volatile
    var todaySchedule: DailySchedule? = null
        private set

    @Volatile
    var tomorrowSchedule: DailySchedule? = null
        private set

    @Volatile
    var nextPrayer: NextPrayer? = null
        private set

    @Volatile
    var statusText: String = JadwalShalatBundle.message("status.loading")
        private set

    @Volatile
    var tooltipText: String = JadwalShalatBundle.message("plugin.name")
        private set

    @Volatile
    var lastError: String? = null
        private set

    private val gson = Gson()
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val refreshing = AtomicBoolean(false)
    private val pendingForcedRefresh = AtomicBoolean(false)
    private val consecutiveFailures = AtomicInteger(0)
    private val shownReminders = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var tickJob: ScheduledFuture<*>? = null
    @Volatile
    private var nextAutoRefreshMillis: Long = 0L
    @Volatile
    private var loadedCityId: String? = null
    private var trackedPrayerKey: String? = null
    private var previousRemainingMillis: Long? = null
    private var lastUpcoming: NextPrayer? = null

    fun ensureStarted() {
        if (started.compareAndSet(false, true)) {
            loadCachedSchedules()
            refreshAsync(force = true)
            tickJob = AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay(
                {
                    try {
                        tick()
                    } catch (error: Exception) {
                        LOG.warn("Prayer reminder tick failed", error)
                    }
                },
                1,
                1,
                TimeUnit.SECONDS,
            )
        }
    }

    fun changeCity(cityId: String, cityName: String) {
        val settings = JadwalShalatSettings.getInstance()
        val sameCity = synchronized(stateLock) {
            val wasSame = settings.cityId == cityId && loadedCityId == cityId
            settings.cityId = cityId
            settings.cityName = cityName
            if (!wasSame) {
                loadedCityId = null
                todaySchedule = null
                tomorrowSchedule = null
                nextPrayer = null
                trackedPrayerKey = null
                previousRemainingMillis = null
                lastUpcoming = null
                shownReminders.clear()
                lastError = null
                statusText = JadwalShalatBundle.message("status.loading")
                tooltipText = cityName
            }
            wasSame
        }
        if (!sameCity) {
            loadCachedSchedules()
            notifyListeners()
        }
        refreshAsync(force = true)
    }

    fun refreshAsync(force: Boolean = true) {
        if (!force) {
            val nowMillis = System.currentTimeMillis()
            if (nowMillis < nextAutoRefreshMillis) {
                return
            }
        }

        if (!refreshing.compareAndSet(false, true)) {
            if (force) {
                pendingForcedRefresh.set(true)
            }
            return
        }

        AppExecutorUtil.getAppExecutorService().execute {
            try {
                loadSchedules()
                lastError = null
                consecutiveFailures.set(0)
                nextAutoRefreshMillis = 0L
                tick()
            } catch (error: Exception) {
                LOG.warn("Failed to load prayer schedule", error)
                lastError = error.message
                val failures = consecutiveFailures.incrementAndGet()
                val delayMillis = (INITIAL_RETRY_DELAY_MILLIS shl (failures - 1).coerceAtMost(4))
                    .coerceAtMost(MAX_RETRY_DELAY_MILLIS)
                nextAutoRefreshMillis = System.currentTimeMillis() + delayMillis
                synchronized(stateLock) {
                    if (todaySchedule == null) {
                        statusText = JadwalShalatBundle.message("status.error")
                        tooltipText = lastError ?: statusText
                    }
                }
                notifyListeners()
            } finally {
                refreshing.set(false)
                if (pendingForcedRefresh.compareAndSet(true, false)) {
                    refreshAsync(force = true)
                }
            }
        }
    }

    fun refreshSync() {
        loadSchedules()
        lastError = null
        consecutiveFailures.set(0)
        nextAutoRefreshMillis = 0L
        tick()
    }

    fun refreshDisplay() {
        synchronized(stateLock) {
            val today = todaySchedule
            val resolved = nextPrayer
            if (today != null) {
                tooltipText = buildTooltip(today)
                statusText = if (resolved != null) {
                    buildStatusText(today, resolved)
                } else {
                    JadwalShalatBundle.message("status.waiting")
                }
            }
        }
        notifyListeners()
    }

    private fun loadCachedSchedules() {
        val settings = JadwalShalatSettings.getInstance()
        val todayIso = PrayerTimeUtils.todayIso()
        val tomorrowIso = PrayerTimeUtils.tomorrowIso()
        val candidates = listOfNotNull(
            parseCachedSchedule(settings.cachedTodayJson),
            parseCachedSchedule(settings.cachedTomorrowJson),
        ).filter { it.cityId == settings.cityId }

        val cachedToday = candidates.firstOrNull { it.isoDate == todayIso } ?: return
        val cachedTomorrow = candidates.firstOrNull { it.isoDate == tomorrowIso }
        synchronized(stateLock) {
            if (settings.cityId != cachedToday.cityId) {
                return
            }
            todaySchedule = cachedToday
            tomorrowSchedule = cachedTomorrow
            loadedCityId = cachedToday.cityId
        }
        tick()
    }

    private fun parseCachedSchedule(json: String?): DailySchedule? {
        if (json.isNullOrBlank()) return null
        val parsed = runCatching { gson.fromJson(json, DailySchedule::class.java) }.getOrNull() ?: return null
        return parsed.takeIf(::isValidSchedule)
    }

    private fun isValidSchedule(schedule: DailySchedule): Boolean {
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
            return false
        }
        return runCatching {
            LocalDate.parse(schedule.isoDate)
            schedule.displayTimes(includeImsakAndDhuha = true).forEach { prayer ->
                PrayerTimeUtils.parseClock(prayer.time)
            }
            true
        }.getOrDefault(false)
    }

    private fun loadSchedules() {
        val settings = JadwalShalatSettings.getInstance()
        val requestedCityId = settings.cityId
        val todayDate = LocalDate.now()
        val today = PrayerTimeUtils.todayIso(todayDate)
        val tomorrow = PrayerTimeUtils.tomorrowIso(todayDate)
        val todayData = MyQuranClient.fetchSchedule(requestedCityId, today)
        val tomorrowData = try {
            MyQuranClient.fetchSchedule(requestedCityId, tomorrow)
        } catch (error: Exception) {
            LOG.warn("Failed to load tomorrow's prayer schedule", error)
            null
        }
        synchronized(stateLock) {
            if (settings.cityId != requestedCityId) {
                return
            }

            val cityChanged = loadedCityId != null && loadedCityId != requestedCityId
            val dateChanged = todaySchedule?.isoDate != todayData.isoDate
            settings.cityName = todayData.cityName
            settings.cachedTodayJson = gson.toJson(todayData)
            settings.cachedTomorrowJson = tomorrowData?.let { gson.toJson(it) }
            loadedCityId = requestedCityId
            todaySchedule = todayData
            tomorrowSchedule = tomorrowData

            if (cityChanged) {
                shownReminders.clear()
            } else {
                shownReminders.removeIf { key ->
                    val datePrefix = key.substringBefore('|')
                    datePrefix < today
                }
            }
            if (cityChanged || dateChanged) {
                trackedPrayerKey = null
                previousRemainingMillis = null
                lastUpcoming = null
            }
        }
    }

    private data class PendingNotification(
        val title: String,
        val content: String,
        val type: NotificationType,
        val lingerMillis: Long,
    )

    private fun tick() {
        var shouldAutoRefresh = false
        val notifications = mutableListOf<PendingNotification>()
        var updated = false

        synchronized(stateLock) {
            val today = todaySchedule
            if (today == null) {
                shouldAutoRefresh = true
                return@synchronized
            }

            val now = LocalDateTime.now()
            val todayDate = now.toLocalDate()
            val todayIso = PrayerTimeUtils.todayIso(todayDate)
            if (today.isoDate != todayIso) {
                val rolledFromTomorrow = tomorrowSchedule?.takeIf { it.isoDate == todayIso }
                if (rolledFromTomorrow != null) {
                    todaySchedule = rolledFromTomorrow
                    tomorrowSchedule = null
                    shownReminders.removeIf { key -> key.substringBefore('|') < todayIso }
                }
                shouldAutoRefresh = true
                if (rolledFromTomorrow == null) {
                    return@synchronized
                }
            }

            val activeToday = todaySchedule ?: return@synchronized
            val activeTomorrow = tomorrowSchedule
            val upcoming = PrayerTimeUtils.nextPrayer(activeToday, now)
            val resolved = upcoming ?: activeTomorrow?.let { nextDay ->
                val nextDate = runCatching { LocalDate.parse(nextDay.isoDate) }
                    .getOrDefault(todayDate.plusDays(1))
                val subuh = LocalDateTime.of(
                    nextDate,
                    PrayerTimeUtils.parseClock(nextDay.subuh),
                )
                NextPrayer(
                    name = PrayerName.SUBUH,
                    time = nextDay.subuh,
                    target = subuh,
                    remainingMillis = Duration.between(now, subuh).toMillis(),
                )
            }

            collectPrayerStartedNotification(now, notifications)
            nextPrayer = resolved
            lastUpcoming = resolved
            updated = true
            if (resolved == null) {
                statusText = JadwalShalatBundle.message("status.waiting")
                tooltipText = buildTooltip(activeToday)
                return@synchronized
            }

            collectUpcomingNotification(resolved, resolved.target.toLocalDate().toString(), now, notifications)
            statusText = buildStatusText(activeToday, resolved)
            tooltipText = buildTooltip(activeToday)
        }

        if (shouldAutoRefresh) {
            refreshAsync(force = false)
        }
        notifications.forEach { notification ->
            PrayerNotifier.show(
                notification.title,
                notification.content,
                notification.type,
                lingerMillis = notification.lingerMillis,
            )
        }
        if (updated) {
            notifyListeners()
        }
    }

    private fun collectPrayerStartedNotification(
        now: LocalDateTime,
        notifications: MutableList<PendingNotification>,
    ) {
        val previous = lastUpcoming ?: return
        if (previous.target.isAfter(now)) {
            return
        }
        val elapsedMillis = Duration.between(previous.target, now).toMillis()
        if (elapsedMillis > PRAYER_START_GRACE_MILLIS) {
            return
        }
        enqueuePrayerStarted(previous, notifications)
    }

    private fun enqueuePrayerStarted(
        prayer: NextPrayer,
        notifications: MutableList<PendingNotification>,
    ) {
        val settings = JadwalShalatSettings.getInstance()
        if (!settings.remindersEnabled || !settings.notifyOnTime) {
            return
        }
        val isoDate = prayer.target.toLocalDate().toString()
        val arrivedKey = PrayerTimeUtils.reminderKey(isoDate, prayer.name, 0)
        if (!shownReminders.add(arrivedKey)) {
            return
        }
        LOG.info("Showing prayer-time reminder for ${prayer.name} at ${prayer.time}")
        notifications.add(
            PendingNotification(
                title = JadwalShalatBundle.message("notification.now.title"),
                content = JadwalShalatBundle.message("notification.now", prayer.name, prayer.time),
                type = NotificationType.WARNING,
                lingerMillis = 0,
            ),
        )
    }

    private fun collectUpcomingNotification(
        prayer: NextPrayer,
        isoDate: String,
        now: LocalDateTime,
        notifications: MutableList<PendingNotification>,
    ) {
        val remaining = Duration.between(now, prayer.target).toMillis()
        val prayerKey = "$isoDate|${prayer.name}|${prayer.time}"
        if (prayerKey != trackedPrayerKey) {
            trackedPrayerKey = prayerKey
            previousRemainingMillis = null
        }
        val previous = previousRemainingMillis
        previousRemainingMillis = remaining

        if (remaining <= 0) {
            enqueuePrayerStarted(prayer, notifications)
            return
        }

        val settings = JadwalShalatSettings.getInstance()
        if (!settings.remindersEnabled) {
            return
        }

        val offsets = PrayerTimeUtils.parseReminderOffsets(settings.reminderOffsetsText)
        val offset = PrayerTimeUtils.reminderOffsetToFire(remaining, previous, offsets) ?: return
        val key = PrayerTimeUtils.reminderKey(isoDate, prayer.name, offset)
        if (shownReminders.add(key)) {
            LOG.info("Showing $offset-minute reminder for ${prayer.name} at ${prayer.time}")
            notifications.add(
                PendingNotification(
                    title = JadwalShalatBundle.message("plugin.name"),
                    content = JadwalShalatBundle.message("notification.before", prayer.name, offset, prayer.time),
                    type = PrayerNotifier.reminderType(offset),
                    lingerMillis = 12_000,
                ),
            )
        }
    }

    private fun buildStatusText(schedule: DailySchedule, prayer: NextPrayer): String {
        val settings = JadwalShalatSettings.getInstance()
        val countdown = PrayerTimeUtils.formatCountdown(prayer.remainingMillis, settings.compactStatusBar)
        val mutePrefix = if (settings.remindersEnabled) "" else "🔕 "
        return if (settings.showCityName) {
            "🕌 $mutePrefix${schedule.cityName} · ${prayer.name} ${prayer.time} · $countdown"
        } else {
            "🕌 $mutePrefix${prayer.name} ${prayer.time} · $countdown"
        }
    }

    private fun buildTooltip(schedule: DailySchedule): String {
        val settings = JadwalShalatSettings.getInstance()
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(LocalDate.now())
        val escape = StringUtil::escapeXmlEntities
        val rows = schedule.displayTimes(settings.showImsakAndDhuha).joinToString("") { prayer ->
            val label = escape(PrayerTimeUtils.displayName(prayer.name, scheduleDate))
            val time = escape(prayer.time)
            "<tr><td style='padding-right:16px;'>$label</td><td align='right'><b>$time</b></td></tr>"
        }
        val dateText = buildString {
            append(escape(schedule.dateLabel))
            if (settings.showHijriDate) {
                append("<br>").append(escape(PrayerTimeUtils.hijriDateLabel(scheduleDate)))
            }
        }
        val source = escape(JadwalShalatBundle.message("toolwindow.source"))
        return buildString {
            append("<html>")
            append("<b>").append(escape(schedule.cityName)).append(" · ").append(escape(schedule.region)).append("</b><br>")
            append(dateText).append("<br><br>")
            append("<table cellspacing='0' cellpadding='0'>").append(rows).append("</table><br>")
            append(source)
            if (!settings.remindersEnabled) {
                append("<br><i>").append(escape(JadwalShalatBundle.message("toolwindow.muted"))).append("</i>")
            }
            append("</html>")
        }
    }

    private fun notifyListeners() {
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDisposed) {
            return
        }
        app.invokeLater {
            if (!app.isDisposed) {
                app.messageBus
                    .syncPublisher(PrayerScheduleListener.TOPIC)
                    .onUpdated()
            }
        }
    }

    override fun dispose() {
        tickJob?.cancel(false)
        tickJob = null
    }

    companion object {
        private val LOG = Logger.getInstance(PrayerCoordinator::class.java)
        private const val INITIAL_RETRY_DELAY_MILLIS = 15_000L
        private const val MAX_RETRY_DELAY_MILLIS = 300_000L
        private const val PRAYER_START_GRACE_MILLIS = 5 * 60_000L

        fun getInstance(): PrayerCoordinator {
            return ApplicationManager.getApplication().getService(PrayerCoordinator::class.java)
        }
    }
}
