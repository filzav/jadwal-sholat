package id.jadwalshalat.service

import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.concurrency.AppExecutorUtil
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.api.MyQuranClient
import id.jadwalshalat.model.City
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
import java.time.ZonedDateTime
import java.util.concurrent.Executor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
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
    scheduleFetcher: (cityId: String, isoDate: String, indicator: ProgressIndicator?) -> DailySchedule,
    private val notificationSink: (title: String, content: String, type: NotificationType, lingerMillis: Long) -> Unit,
    private val listenerNotifier: (() -> Unit)?,
    private val executorProvider: () -> Executor,
    private val cityListFetcher: (indicator: ProgressIndicator?) -> List<City> = MyQuranClient::fetchCities,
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
        cityListFetcher = MyQuranClient::fetchCities,
    )

    @Volatile
    var uiSnapshot: PrayerUiSnapshot = PrayerUiSnapshot(
        statusText = JadwalShalatBundle.message("status.loading"),
        tooltipText = PrayerDisplayFormatter.buildPlainTooltip(JadwalShalatBundle.message("plugin.name")),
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

    private val lifecycleLock = Any()
    private val stateLock = Any()
    private val started = AtomicBoolean(false)
    private val disposed = AtomicBoolean(false)
    private val refreshing = AtomicBoolean(false)
    private val pendingForcedRefresh = AtomicBoolean(false)
    private val fetchGeneration = AtomicLong(0)
    private val consecutiveFailures = AtomicInteger(0)
    private val visiblePanelCount = AtomicInteger(0)

    private val formatter = PrayerDisplayFormatter()
    private val reminderTracker = PrayerReminderTracker()
    private val repository = PrayerScheduleRepository(
        clockProvider = clockProvider,
        scheduleFetcher = scheduleFetcher,
        executorProvider = executorProvider,
        isDisposed = disposed::get,
    )

    private var parsedToday: ParsedSchedule? = null
    private var parsedTomorrow: ParsedSchedule? = null
    private var loadedCityId: String? = null
    private var tickJob: ScheduledFuture<*>? = null

    @Volatile
    private var nextAutoRefreshMillis: Long = 0L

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
                formatter.invalidateTooltipCache()
                reminderTracker.resetAll()
                uiSnapshot = PrayerUiSnapshot(
                    parsedToday = null,
                    nextPrayer = null,
                    statusText = JadwalShalatBundle.message("status.loading"),
                    tooltipText = PrayerDisplayFormatter.buildPlainTooltip(trimmedName),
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

    fun refreshSync(indicator: ProgressIndicator? = null): RefreshOutcome {
        val expectedGen = fetchGeneration.incrementAndGet()
        val appliedCityName = try {
            loadSchedules(expectedGen, indicator)
        } catch (cancelled: ProcessCanceledException) {
            throw cancelled
        } catch (error: Exception) {
            handleRefreshFailure(expectedGen, error)
            throw error
        }
        if (appliedCityName != null) {
            consecutiveFailures.set(0)
            nextAutoRefreshMillis = 0L
            tick()
            return RefreshOutcome(updated = true, cityName = appliedCityName)
        }
        return RefreshOutcome(updated = false, cityName = settingsProvider().cityName)
    }

    fun retryLoad() {
        var changed = false
        synchronized(stateLock) {
            if (parsedToday == null) {
                val loadingText = JadwalShalatBundle.message("status.loading")
                val newSnapshot = PrayerUiSnapshot(
                    parsedToday = null,
                    nextPrayer = null,
                    statusText = loadingText,
                    tooltipText = PrayerDisplayFormatter.buildPlainTooltip(loadingText),
                )
                changed = newSnapshot != uiSnapshot
                uiSnapshot = newSnapshot
            }
        }
        if (changed) {
            notifyListeners()
        }
        refreshAsync(force = true)
    }

    fun refreshDisplay() {
        var shouldNotify = false
        synchronized(stateLock) {
            formatter.invalidateTooltipCache()
            val today = parsedToday
            val resolved = uiSnapshot.nextPrayer
            val settings = settingsProvider()
            if (today != null) {
                val newTooltip = formatter.getOrBuildTooltip(today, settings)
                val newStatus = if (resolved != null) {
                    formatter.buildStatusText(today.schedule, resolved, settings)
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

    private fun refreshAsync(force: Boolean = true) {
        if (disposed.get()) {
            return
        }
        if (!force && clockProvider().toEpochMilli() < nextAutoRefreshMillis) {
            return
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
                handleRefreshFailure(expectedGen, error)
            } finally {
                refreshing.set(false)
                if (!disposed.get() && pendingForcedRefresh.compareAndSet(true, false)) {
                    refreshAsync(force = true)
                }
            }
        }
    }

    private fun handleRefreshFailure(expectedGen: Long, error: Exception) {
        if (fetchGeneration.get() != expectedGen) {
            return
        }
        val failures = consecutiveFailures.incrementAndGet()
        val delayMillis = (INITIAL_RETRY_DELAY_MILLIS shl (failures - 1).coerceAtMost(4))
            .coerceAtMost(MAX_RETRY_DELAY_MILLIS)
        nextAutoRefreshMillis = clockProvider().toEpochMilli() + delayMillis
        var changed = false
        synchronized(stateLock) {
            if (parsedToday == null) {
                val newSnapshot = PrayerUiSnapshot(
                    parsedToday = null,
                    nextPrayer = null,
                    statusText = JadwalShalatBundle.message("status.error"),
                    tooltipText = PrayerDisplayFormatter.buildPlainTooltip(sanitizeErrorMessage(error)),
                )
                changed = newSnapshot != uiSnapshot
                uiSnapshot = newSnapshot
            }
        }
        if (changed) {
            notifyListeners()
        }
    }

    private fun loadCachedSchedules(): Boolean {
        val settings = settingsProvider()
        val requestedCityId = settings.cityId
        val cached = repository.loadCached(settings, cacheProvider()) ?: return false

        val applied = synchronized(stateLock) {
            if (settings.cityId != requestedCityId) {
                return@synchronized false
            }
            parsedToday = cached.today
            parsedTomorrow = cached.tomorrow
            loadedCityId = requestedCityId
            formatter.invalidateTooltipCache()
            settings.updateCity(requestedCityId, cached.today.schedule.cityName, cached.today.schedule.region)
            true
        }
        if (applied) {
            tick()
        }
        return applied && cached.tomorrow != null
    }

    private fun loadSchedules(expectedGen: Long, indicator: ProgressIndicator?): String? {
        val settings = settingsProvider()
        val cache = cacheProvider()
        var requestedCityId = settings.cityId
        if (MyQuranClient.isLegacyV2CityId(requestedCityId)) {
            val migrated = migrateLegacyCityId(settings.cityName, indicator)
                ?: throw IllegalStateException("Could not resolve city ID for myQuran v3")
            if (disposed.get() || fetchGeneration.get() != expectedGen) {
                return null
            }
            val stillCurrent = synchronized(stateLock) {
                if (fetchGeneration.get() != expectedGen || settings.cityId != requestedCityId) {
                    false
                } else {
                    settings.updateCity(migrated.id, migrated.lokasi)
                    true
                }
            }
            if (!stillCurrent) {
                return null
            }
            requestedCityId = migrated.id
        }
        val fetched = repository.fetchForCity(requestedCityId, settings.cityRegion, indicator)
        val expectedTomorrowDate = fetched.today.date.plusDays(1)

        return synchronized(stateLock) {
            if (disposed.get() || fetchGeneration.get() != expectedGen || settings.cityId != requestedCityId) {
                return@synchronized null
            }

            val cityChanged = loadedCityId != null && loadedCityId != requestedCityId
            val dateChanged = parsedToday?.date != fetched.today.date

            val effectiveTomorrow = fetched.tomorrow ?: parsedTomorrow?.takeIf {
                it.schedule.cityId == requestedCityId && it.date == expectedTomorrowDate
            }
            val effectiveTomorrowJson = fetched.tomorrowJson ?: if (effectiveTomorrow != null) {
                cache.cachedTomorrowJson
            } else {
                null
            }

            settings.updateCity(requestedCityId, fetched.today.schedule.cityName, fetched.today.schedule.region)
            cache.save(fetched.todayJson, effectiveTomorrowJson)

            loadedCityId = requestedCityId
            parsedToday = fetched.today
            parsedTomorrow = effectiveTomorrow
            formatter.invalidateTooltipCache()

            if (cityChanged) {
                reminderTracker.resetAll()
            } else {
                reminderTracker.pruneBeforeDate(fetched.today.schedule.isoDate)
                if (dateChanged) {
                    reminderTracker.resetTracking()
                }
            }
            fetched.today.schedule.cityName
        }
    }

    private fun migrateLegacyCityId(
        savedCityName: String,
        indicator: ProgressIndicator?,
    ): City? {
        val normalized = savedCityName.trim()
        val cities = runCatching { cityListFetcher(indicator) }
            .onFailure { err -> if (err is ProcessCanceledException) throw err }
            .getOrNull()
            ?: return null
        return cities.firstOrNull { it.lokasi.equals(normalized, ignoreCase = true) }
            ?: cities.firstOrNull { it.id == JadwalShalatSettings.DEFAULT_CITY_ID }
    }

    private fun tick() {
        var shouldAutoRefresh = false
        var shouldBroadcast = false
        var notifications: List<PrayerNotification> = emptyList()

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
                    formatter.invalidateTooltipCache()
                    reminderTracker.pruneBeforeDate(todayIso)
                    shouldAutoRefresh = true
                } else {
                    parsedToday = null
                    parsedTomorrow = null
                    formatter.invalidateTooltipCache()
                    reminderTracker.resetTracking()
                    val staleSnapshot = PrayerUiSnapshot(
                        parsedToday = null,
                        nextPrayer = null,
                        statusText = JadwalShalatBundle.message("status.loading"),
                        tooltipText = PrayerDisplayFormatter.buildPlainTooltip(JadwalShalatBundle.message("status.loading")),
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

            val settings = settingsProvider()
            notifications = reminderTracker.evaluateTick(resolved, now, settings)

            val newTooltip = formatter.getOrBuildTooltip(activeToday, settings)
            val newStatus = if (resolved == null) {
                JadwalShalatBundle.message("status.waiting")
            } else {
                formatter.buildStatusText(activeToday.schedule, resolved, settings)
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
        private const val CITY_SWITCH_AUTO_REFRESH_GUARD_MILLIS = 5_000L

        fun getInstance(): PrayerCoordinator {
            return ApplicationManager.getApplication().getService(PrayerCoordinator::class.java)
        }

        fun sanitizeErrorMessage(error: Throwable): String {
            return PrayerDisplayFormatter.sanitizeErrorMessage(error)
        }
    }
}
