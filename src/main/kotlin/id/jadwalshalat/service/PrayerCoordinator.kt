package id.jadwalshalat.service

import com.google.gson.Gson
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.concurrency.AppExecutorUtil
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.api.MyQuranClient
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.model.PrayerName
import id.jadwalshalat.settings.JadwalShalatCache
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.ui.PrayerNotifier
import id.jadwalshalat.util.PrayerTimeUtils
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class PrayerUiSnapshot(
    val parsedToday: ParsedSchedule? = null,
    val nextPrayer: NextPrayer? = null,
    val statusText: String = JadwalShalatBundle.message("status.loading"),
    val tooltipText: String = JadwalShalatBundle.message("plugin.name"),
) {
    val todaySchedule: DailySchedule?
        get() = parsedToday?.schedule
}

data class RefreshOutcome(
    val updated: Boolean,
    val cityName: String,
)

@Service(Service.Level.APP)
class PrayerCoordinator internal constructor(
    private val clockProvider: () -> Instant,
    private val settingsProvider: () -> JadwalShalatSettings,
    private val cacheProvider: () -> JadwalShalatCache,
    private val scheduleFetcher: (cityId: String, isoDate: String, indicator: ProgressIndicator?) -> DailySchedule,
    private val notificationSink: (title: String, content: String, type: NotificationType, lingerMillis: Long) -> Unit,
    private val listenerNotifier: (() -> Unit)?,
    private val executorProvider: () -> Executor,
) : Disposable {
    constructor() : this(
        clockProvider = Instant::now,
        settingsProvider = JadwalShalatSettings::getInstance,
        cacheProvider = JadwalShalatCache::getInstance,
        scheduleFetcher = MyQuranClient::fetchSchedule,
        notificationSink = { title, content, type, lingerMillis ->
            PrayerNotifier.show(title, content, type, lingerMillis = lingerMillis)
        },
        listenerNotifier = null,
        executorProvider = AppExecutorUtil::getAppExecutorService,
    )

    @Volatile
    var uiSnapshot: PrayerUiSnapshot = PrayerUiSnapshot(
        statusText = JadwalShalatBundle.message("status.loading"),
        tooltipText = buildPlainTooltip(JadwalShalatBundle.message("plugin.name")),
    )
        private set

    val todaySchedule: DailySchedule?
        get() = uiSnapshot.todaySchedule

    val nextPrayer: NextPrayer?
        get() = uiSnapshot.nextPrayer

    val statusText: String
        get() = uiSnapshot.statusText

    val tooltipText: String
        get() = uiSnapshot.tooltipText

    private val gson = Gson()
    private val lifecycleLock = Any()
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val refreshing = AtomicBoolean(false)
    private val pendingForcedRefresh = AtomicBoolean(false)
    private val fetchGeneration = AtomicLong(0)
    private val consecutiveFailures = AtomicInteger(0)
    private val visiblePanelCount = AtomicInteger(0)
    private val shownReminders = ConcurrentHashMap.newKeySet<String>()

    private var parsedToday: ParsedSchedule? = null
    private var parsedTomorrow: ParsedSchedule? = null
    private var tickJob: ScheduledFuture<*>? = null

    @Volatile
    private var nextAutoRefreshMillis: Long = 0L

    private var loadedCityId: String? = null
    private var trackedPrayerKey: String? = null
    private var previousRemainingMillis: Long? = null
    private var lastUpcoming: NextPrayer? = null

    private var cachedTooltipKey: String? = null
    private var cachedTooltipHtml: String = buildPlainTooltip(JadwalShalatBundle.message("plugin.name"))
    private var cachedOffsetsRaw: String? = null
    private var cachedOffsetsParsed: List<Int> = PrayerTimeUtils.REMINDER_OFFSETS_MINUTES

    fun registerPanelVisible() {
        visiblePanelCount.incrementAndGet()
    }

    fun unregisterPanelVisible() {
        visiblePanelCount.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    fun ensureStarted() {
        synchronized(lifecycleLock) {
            if (disposed.get() || !started.compareAndSet(false, true)) {
                return
            }
            executorProvider().execute {
                if (disposed.get()) return@execute
                val hasCompleteCache = loadCachedSchedules()
                if (!hasCompleteCache && !disposed.get()) {
                    refreshAsync(force = true)
                }
            }
            tickJob = AppExecutorUtil.getAppScheduledExecutorService().scheduleWithFixedDelay(
                {
                    if (disposed.get()) return@scheduleWithFixedDelay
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
        val validatedId = MyQuranClient.validateCityId(cityId)
        val trimmedName = cityName.trim().ifEmpty { validatedId }
        val settings = settingsProvider()
        val sameCity = synchronized(stateLock) {
            val wasSame = settings.cityId == validatedId && loadedCityId == validatedId
            settings.updateCity(validatedId, trimmedName)
            if (!wasSame) {
                fetchGeneration.incrementAndGet()
                nextAutoRefreshMillis = clockProvider().toEpochMilli() + CITY_SWITCH_AUTO_REFRESH_GUARD_MILLIS
                loadedCityId = null
                parsedToday = null
                parsedTomorrow = null
                trackedPrayerKey = null
                previousRemainingMillis = null
                lastUpcoming = null
                cachedTooltipKey = null
                shownReminders.clear()
                uiSnapshot = PrayerUiSnapshot(
                    parsedToday = null,
                    nextPrayer = null,
                    statusText = JadwalShalatBundle.message("status.loading"),
                    tooltipText = buildPlainTooltip(trimmedName),
                )
            }
            wasSame
        }
        if (!sameCity) {
            notifyListeners()
            executorProvider().execute {
                if (!disposed.get()) {
                    loadCachedSchedules()
                    refreshAsync(force = true)
                }
            }
        } else {
            refreshAsync(force = true)
        }
    }

    private fun refreshAsync(force: Boolean = true) {
        if (disposed.get()) {
            return
        }
        if (!force) {
            val nowMillis = clockProvider().toEpochMilli()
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

        val expectedGen = fetchGeneration.get()
        executorProvider().execute {
            try {
                if (disposed.get()) return@execute
                val applied = loadSchedules(expectedGen, indicator = null)
                if (applied != null) {
                    consecutiveFailures.set(0)
                    nextAutoRefreshMillis = 0L
                    tick()
                }
            } catch (cancelled: ProcessCanceledException) {
                throw cancelled
            } catch (error: Exception) {
                LOG.warn("Failed to load prayer schedule", error)
                if (fetchGeneration.get() == expectedGen) {
                    val failures = consecutiveFailures.incrementAndGet()
                    val delayMillis = (INITIAL_RETRY_DELAY_MILLIS shl (failures - 1).coerceAtMost(4))
                        .coerceAtMost(MAX_RETRY_DELAY_MILLIS)
                    nextAutoRefreshMillis = clockProvider().toEpochMilli() + delayMillis
                    var changed = false
                    synchronized(stateLock) {
                        if (parsedToday == null) {
                            val errorStatus = JadwalShalatBundle.message("status.error")
                            val newSnapshot = PrayerUiSnapshot(
                                parsedToday = null,
                                nextPrayer = null,
                                statusText = errorStatus,
                                tooltipText = buildPlainTooltip(sanitizeErrorMessage(error)),
                            )
                            changed = newSnapshot != uiSnapshot
                            uiSnapshot = newSnapshot
                        }
                    }
                    if (changed) {
                        notifyListeners()
                    }
                }
            } finally {
                refreshing.set(false)
                if (!disposed.get() && pendingForcedRefresh.compareAndSet(true, false)) {
                    refreshAsync(force = true)
                }
            }
        }
    }

    fun refreshSync(indicator: ProgressIndicator? = null): RefreshOutcome {
        val expectedGen = fetchGeneration.incrementAndGet()
        val appliedCityName = loadSchedules(expectedGen, indicator)
        if (appliedCityName != null) {
            consecutiveFailures.set(0)
            nextAutoRefreshMillis = 0L
            tick()
            return RefreshOutcome(updated = true, cityName = appliedCityName)
        }
        return RefreshOutcome(updated = false, cityName = settingsProvider().cityName)
    }

    fun refreshDisplay() {
        var shouldNotify = false
        synchronized(stateLock) {
            cachedTooltipKey = null
            val today = parsedToday
            val resolved = uiSnapshot.nextPrayer
            if (today != null) {
                val newTooltip = getOrBuildTooltip(today)
                val newStatus = if (resolved != null) {
                    buildStatusText(today.schedule, resolved)
                } else {
                    JadwalShalatBundle.message("status.waiting")
                }
                val newSnapshot = uiSnapshot.copy(
                    statusText = newStatus,
                    tooltipText = newTooltip,
                )
                shouldNotify = newSnapshot != uiSnapshot
                uiSnapshot = newSnapshot
            } else {
                shouldNotify = true
            }
        }
        if (shouldNotify) {
            notifyListeners()
        }
    }

    internal fun runTickForTest() = tick()

    internal fun loadCachedForTest(): Boolean = loadCachedSchedules()

    internal fun hasTomorrowLoadedForTest(): Boolean = synchronized(stateLock) { parsedTomorrow != null }

    /**
     * Loads cached schedules for the current city if valid for today's date in the city's timezone.
     * Returns true if both today and tomorrow are present and valid in cache.
     */
    private fun loadCachedSchedules(): Boolean {
        val settings = settingsProvider()
        val cache = cacheProvider()
        val requestedCityId = settings.cityId
        val candidates = listOfNotNull(
            parseCachedSchedule(cache.cachedTodayJson),
            parseCachedSchedule(cache.cachedTomorrowJson),
        ).filter { it.schedule.cityId == requestedCityId }

        val candidateZone = candidates.firstOrNull()?.zoneId
            ?: PrayerTimeUtils.zoneIdForRegion(settings.cityRegion)
        val todayDate = ZonedDateTime.ofInstant(clockProvider(), candidateZone).toLocalDate()
        val tomorrowDate = todayDate.plusDays(1)

        val cachedToday = candidates.firstOrNull { it.date == todayDate } ?: return false
        val cachedTomorrow = candidates.firstOrNull { it.date == tomorrowDate }

        val applied = synchronized(stateLock) {
            if (settings.cityId != requestedCityId) {
                return@synchronized false
            }
            parsedToday = cachedToday
            parsedTomorrow = cachedTomorrow
            loadedCityId = requestedCityId
            cachedTooltipKey = null
            settings.updateCity(requestedCityId, cachedToday.schedule.cityName, cachedToday.schedule.region)
            true
        }
        if (applied) {
            tick()
        }
        return applied && cachedTomorrow != null
    }

    private fun parseCachedSchedule(json: String?): ParsedSchedule? {
        if (json.isNullOrBlank()) return null
        val parsed = runCatching { gson.fromJson(json, DailySchedule::class.java) }.getOrNull() ?: return null
        return PrayerTimeUtils.parseSchedule(parsed)
    }

    /**
     * Fetches today's and tomorrow's schedule concurrently, validates them, and commits atomically
     * only if no newer city change or refresh generation superseded this fetch.
     * Returns the updated city name if committed, or null if superseded.
     */
    private fun loadSchedules(expectedGen: Long, indicator: ProgressIndicator?): String? {
        val settings = settingsProvider()
        val cache = cacheProvider()
        val requestedCityId = settings.cityId
        val estimatedZone = PrayerTimeUtils.zoneIdForRegion(settings.cityRegion)
        val initialTodayDate = ZonedDateTime.ofInstant(clockProvider(), estimatedZone).toLocalDate()

        var pair = fetchTodayAndTomorrow(requestedCityId, initialTodayDate, indicator)
        val actualZone = pair.first.zoneId
        val actualTodayDate = ZonedDateTime.ofInstant(clockProvider(), actualZone).toLocalDate()

        if (actualTodayDate != initialTodayDate) {
            // City belongs to a different Indonesian timezone whose calendar day differs right now
            val reusedToday = pair.second?.takeIf { it.date == actualTodayDate }
            pair = if (reusedToday != null) {
                val actualTomorrowIso = PrayerTimeUtils.tomorrowIso(actualTodayDate)
                val nextDay = runCatching {
                    scheduleFetcher(requestedCityId, actualTomorrowIso, indicator)
                }.onFailure { err ->
                    if (err is ProcessCanceledException) throw err
                    LOG.warn("Failed to load tomorrow's prayer schedule after timezone adjustment", err)
                }.getOrNull()?.let(PrayerTimeUtils::parseSchedule)
                reusedToday to nextDay
            } else {
                fetchTodayAndTomorrow(requestedCityId, actualTodayDate, indicator)
            }
        }

        val todayParsed = pair.first
        val tomorrowParsed = pair.second
        val expectedTomorrowDate = todayParsed.date.plusDays(1)

        // Serialize outside stateLock to minimize lock contention
        val todayJson = gson.toJson(todayParsed.schedule)
        val tomorrowJson = tomorrowParsed?.let { gson.toJson(it.schedule) }

        return synchronized(stateLock) {
            if (disposed.get() || fetchGeneration.get() != expectedGen || settings.cityId != requestedCityId) {
                return@synchronized null
            }

            val cityChanged = loadedCityId != null && loadedCityId != requestedCityId
            val dateChanged = parsedToday?.date != todayParsed.date

            // Preserve existing valid tomorrow cache if the transient tomorrow fetch failed
            val effectiveTomorrow = tomorrowParsed ?: parsedTomorrow?.takeIf {
                it.schedule.cityId == requestedCityId && it.date == expectedTomorrowDate
            }
            val effectiveTomorrowJson = tomorrowJson ?: if (effectiveTomorrow != null) {
                cache.cachedTomorrowJson
            } else {
                null
            }

            settings.updateCity(requestedCityId, todayParsed.schedule.cityName, todayParsed.schedule.region)
            cache.save(todayJson, effectiveTomorrowJson)

            loadedCityId = requestedCityId
            parsedToday = todayParsed
            parsedTomorrow = effectiveTomorrow
            cachedTooltipKey = null

            val todayIso = todayParsed.schedule.isoDate
            if (cityChanged) {
                shownReminders.clear()
            } else {
                shownReminders.removeIf { key ->
                    key.substringBefore('|') < todayIso
                }
            }
            if (cityChanged || dateChanged) {
                trackedPrayerKey = null
                previousRemainingMillis = null
                lastUpcoming = null
            }
            todayParsed.schedule.cityName
        }
    }

    private fun fetchTodayAndTomorrow(
        cityId: String,
        todayDate: LocalDate,
        indicator: ProgressIndicator?,
    ): Pair<ParsedSchedule, ParsedSchedule?> {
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
        return todayParsed to tomorrowParsed
    }

    private fun <T> awaitFutureCancellable(
        future: CompletableFuture<T>,
        indicator: ProgressIndicator?,
    ): T? {
        while (true) {
            indicator?.checkCanceled()
            try {
                return future.get(200, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                if (disposed.get()) {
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

    private data class PendingNotification(
        val title: String,
        val content: String,
        val type: NotificationType,
        val lingerMillis: Long,
    )

    private fun tick() {
        var shouldAutoRefresh = false
        var shouldBroadcast = false
        val notifications = mutableListOf<PendingNotification>()

        synchronized(stateLock) {
            val today = parsedToday
            if (today == null) {
                shouldAutoRefresh = true
                return@synchronized
            }

            val nowZoned = ZonedDateTime.ofInstant(clockProvider(), today.zoneId)
            val now = nowZoned.toLocalDateTime()
            val todayDate = nowZoned.toLocalDate()
            val todayIso = PrayerTimeUtils.todayIso(todayDate)

            if (today.date != todayDate) {
                val rolledFromTomorrow = parsedTomorrow?.takeIf { it.date == todayDate }
                if (rolledFromTomorrow != null) {
                    parsedToday = rolledFromTomorrow
                    parsedTomorrow = null
                    cachedTooltipKey = null
                    shownReminders.removeIf { key -> key.substringBefore('|') < todayIso }
                    shouldAutoRefresh = true
                } else {
                    // Schedule is stale (e.g. tomorrow failed to load or device slept > 1 day)
                    parsedToday = null
                    parsedTomorrow = null
                    trackedPrayerKey = null
                    previousRemainingMillis = null
                    lastUpcoming = null
                    cachedTooltipKey = null
                    val staleSnapshot = PrayerUiSnapshot(
                        parsedToday = null,
                        nextPrayer = null,
                        statusText = JadwalShalatBundle.message("status.loading"),
                        tooltipText = buildPlainTooltip(JadwalShalatBundle.message("status.loading")),
                    )
                    shouldBroadcast = staleSnapshot != uiSnapshot
                    uiSnapshot = staleSnapshot
                    shouldAutoRefresh = true
                    return@synchronized
                }
            }

            val activeToday = parsedToday ?: return@synchronized
            val activeTomorrow = parsedTomorrow
            if (activeTomorrow == null) {
                // Keep retrying tomorrow's schedule in background (gated by exponential backoff)
                shouldAutoRefresh = true
            }

            val upcoming = PrayerTimeUtils.nextPrayer(activeToday, now)
            val resolved = upcoming ?: activeTomorrow?.let { nextDay ->
                NextPrayer(
                    name = PrayerName.SUBUH,
                    time = nextDay.schedule.subuh.trim(),
                    target = nextDay.subuhDateTime,
                    remainingMillis = Duration.between(now, nextDay.subuhDateTime).toMillis(),
                    zoneId = nextDay.zoneId,
                )
            }

            collectPrayerStartedNotification(now, notifications)
            lastUpcoming = resolved

            val newTooltip = getOrBuildTooltip(activeToday)
            val newStatus = if (resolved == null) {
                JadwalShalatBundle.message("status.waiting")
            } else {
                collectUpcomingNotification(resolved, resolved.target.toLocalDate().toString(), now, notifications)
                buildStatusText(activeToday.schedule, resolved)
            }

            val previousSnapshot = uiSnapshot
            val newSnapshot = PrayerUiSnapshot(
                parsedToday = activeToday,
                nextPrayer = resolved,
                statusText = newStatus,
                tooltipText = newTooltip,
            )
            uiSnapshot = newSnapshot

            shouldBroadcast = newSnapshot.statusText != previousSnapshot.statusText ||
                newSnapshot.tooltipText != previousSnapshot.tooltipText ||
                newSnapshot.parsedToday !== previousSnapshot.parsedToday ||
                (visiblePanelCount.get() > 0 && newSnapshot.nextPrayer != previousSnapshot.nextPrayer)
        }

        if (shouldAutoRefresh) {
            refreshAsync(force = false)
        }
        notifications.forEach { notification ->
            notificationSink(
                notification.title,
                notification.content,
                notification.type,
                notification.lingerMillis,
            )
        }
        if (shouldBroadcast) {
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
        val settings = settingsProvider()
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
            return
        }

        val settings = settingsProvider()
        if (!settings.remindersEnabled) {
            return
        }

        val offsets = getParsedReminderOffsets(settings.reminderOffsetsText)
        val offset = PrayerTimeUtils.reminderOffsetToFire(remaining, previous, offsets) ?: return
        val key = PrayerTimeUtils.reminderKey(isoDate, prayer.name, offset)
        if (shownReminders.add(key)) {
            val displayMinutes = PrayerTimeUtils.remainingMinutesForNotification(remaining, offset)
            LOG.info("Showing $displayMinutes-minute reminder (offset=$offset) for ${prayer.name} at ${prayer.time}")
            notifications.add(
                PendingNotification(
                    title = JadwalShalatBundle.message("plugin.name"),
                    content = JadwalShalatBundle.message("notification.before", prayer.name, displayMinutes, prayer.time),
                    type = PrayerNotifier.reminderType(displayMinutes),
                    lingerMillis = 12_000,
                ),
            )
        }
    }

    private fun getParsedReminderOffsets(raw: String): List<Int> {
        if (raw == cachedOffsetsRaw) {
            return cachedOffsetsParsed
        }
        val parsed = PrayerTimeUtils.parseReminderOffsets(raw)
        cachedOffsetsRaw = raw
        cachedOffsetsParsed = parsed
        return parsed
    }

    private fun buildStatusText(schedule: DailySchedule, prayer: NextPrayer): String {
        val settings = settingsProvider()
        val countdown = PrayerTimeUtils.formatCountdown(prayer.remainingMillis, settings.compactStatusBar)
        val mutePrefix = if (settings.remindersEnabled) "" else "🔕 "
        return if (settings.showCityName) {
            "🕌 $mutePrefix${schedule.cityName} · ${prayer.name} ${prayer.time} · $countdown"
        } else {
            "🕌 $mutePrefix${prayer.name} ${prayer.time} · $countdown"
        }
    }

    private fun getOrBuildTooltip(parsed: ParsedSchedule): String {
        val settings = settingsProvider()
        val key = "${parsed.fingerprint}|${settings.showImsakAndDhuha}|${settings.showHijriDate}|${settings.remindersEnabled}"
        if (key == cachedTooltipKey) {
            return cachedTooltipHtml
        }
        val html = buildTooltip(parsed, settings)
        cachedTooltipKey = key
        cachedTooltipHtml = html
        return html
    }

    private fun buildTooltip(parsed: ParsedSchedule, settings: JadwalShalatSettings): String {
        val schedule = parsed.schedule
        val escape = StringUtil::escapeXmlEntities
        val rows = parsed.displayEntries(settings.showImsakAndDhuha).joinToString("") { prayer ->
            val label = escape(prayer.displayName)
            val time = escape(prayer.timeText)
            "<tr><td style='padding-right:16px;'>$label</td><td align='right'><b>$time</b></td></tr>"
        }
        val dateText = buildString {
            append(escape(schedule.dateLabel))
            append(" (").append(escape(parsed.zoneShortLabel)).append(")")
            if (settings.showHijriDate) {
                parsed.hijriLabel?.takeIf { it.isNotEmpty() }?.let { hijri ->
                    append("<br>").append(escape(hijri))
                }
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

    private fun buildPlainTooltip(text: String): String {
        return "<html>${StringUtil.escapeXmlEntities(text)}</html>"
    }

    private fun notifyListeners() {
        val customNotifier = listenerNotifier
        if (customNotifier != null) {
            if (!disposed.get()) {
                customNotifier()
            }
            return
        }
        val app = ApplicationManager.getApplication() ?: return
        if (app.isDisposed || disposed.get()) {
            return
        }
        app.invokeLater {
            if (!app.isDisposed && !disposed.get()) {
                app.messageBus
                    .syncPublisher(PrayerScheduleListener.TOPIC)
                    .onUpdated()
            }
        }
    }

    override fun dispose() {
        synchronized(lifecycleLock) {
            disposed.set(true)
            tickJob?.cancel(false)
            tickJob = null
        }
    }

    companion object {
        private val LOG = Logger.getInstance(PrayerCoordinator::class.java)
        private const val INITIAL_RETRY_DELAY_MILLIS = 15_000L
        private const val MAX_RETRY_DELAY_MILLIS = 300_000L
        private const val PRAYER_START_GRACE_MILLIS = 5 * 60_000L
        private const val CITY_SWITCH_AUTO_REFRESH_GUARD_MILLIS = 5_000L

        fun getInstance(): PrayerCoordinator {
            return ApplicationManager.getApplication().getService(PrayerCoordinator::class.java)
        }

        fun sanitizeErrorMessage(error: Throwable): String {
            val raw = error.message?.trim().orEmpty()
            if (raw.isEmpty() || raw.contains('<') || raw.length > 240) {
                return JadwalShalatBundle.message("status.error")
            }
            return raw
        }
    }
}
