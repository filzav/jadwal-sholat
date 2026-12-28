package id.jadwalshalat.service

import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.Logger
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.ui.PrayerNotifier
import id.jadwalshalat.util.ReminderPolicy
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap

data class PrayerNotification(
    val title: String,
    val content: String,
    val type: NotificationType,
    val lingerMillis: Long,
)

/**
 * Tracks reminder deduplication, crossed offsets, and on-time prayer arrival notifications.
 * Guarded externally by PrayerCoordinator's stateLock.
 */
internal class PrayerReminderTracker {
    private val shownReminders = ConcurrentHashMap.newKeySet<String>()
    private var trackedPrayerKey: String? = null
    private var previousRemainingMillis: Long? = null
    private var lastUpcoming: NextPrayer? = null
    private var cachedOffsetsRaw: String? = null
    private var cachedOffsetsParsed: List<Int> = ReminderPolicy.DEFAULT_OFFSETS_MINUTES

    fun resetAll() {
        resetTracking()
        shownReminders.clear()
    }

    fun resetTracking() {
        trackedPrayerKey = null
        previousRemainingMillis = null
        lastUpcoming = null
    }

    fun pruneBeforeDate(todayIso: String) {
        shownReminders.removeIf { key -> key.substringBefore('|') < todayIso }
    }

    fun evaluateTick(
        resolved: NextPrayer?,
        now: LocalDateTime,
        settings: JadwalShalatSettings,
    ): List<PrayerNotification> {
        val notifications = mutableListOf<PrayerNotification>()
        collectPrayerStarted(now, settings, notifications)
        lastUpcoming = resolved
        if (resolved != null) {
            collectUpcoming(resolved, resolved.target.toLocalDate().toString(), now, settings, notifications)
        }
        return notifications
    }

    private fun collectPrayerStarted(
        now: LocalDateTime,
        settings: JadwalShalatSettings,
        notifications: MutableList<PrayerNotification>,
    ) {
        val previous = lastUpcoming ?: return
        if (previous.target.isAfter(now)) {
            return
        }
        val elapsedMillis = Duration.between(previous.target, now).toMillis()
        if (elapsedMillis > PRAYER_START_GRACE_MILLIS) {
            return
        }
        if (!settings.remindersEnabled || !settings.notifyOnTime) {
            return
        }
        val isoDate = previous.target.toLocalDate().toString()
        val arrivedKey = ReminderPolicy.reminderKey(isoDate, previous.name, 0)
        if (!shownReminders.add(arrivedKey)) {
            return
        }
        LOG.info("Showing prayer-time reminder for ${previous.name} at ${previous.time}")
        notifications.add(
            PrayerNotification(
                title = JadwalShalatBundle.message("notification.now.title"),
                content = JadwalShalatBundle.message("notification.now", previous.name, previous.time),
                type = NotificationType.WARNING,
                lingerMillis = 0,
            ),
        )
    }

    private fun collectUpcoming(
        prayer: NextPrayer,
        isoDate: String,
        now: LocalDateTime,
        settings: JadwalShalatSettings,
        notifications: MutableList<PrayerNotification>,
    ) {
        val remaining = Duration.between(now, prayer.target).toMillis()
        val prayerKey = "$isoDate|${prayer.name}|${prayer.time}"
        if (prayerKey != trackedPrayerKey) {
            trackedPrayerKey = prayerKey
            previousRemainingMillis = null
        }
        val previous = previousRemainingMillis
        previousRemainingMillis = remaining

        if (remaining <= 0 || !settings.remindersEnabled) {
            return
        }

        val offsets = getParsedOffsets(settings.reminderOffsetsText)
        val offset = ReminderPolicy.offsetToFire(remaining, previous, offsets) ?: return
        val key = ReminderPolicy.reminderKey(isoDate, prayer.name, offset)
        if (shownReminders.add(key)) {
            val displayMinutes = ReminderPolicy.remainingMinutesForNotification(remaining, offset)
            LOG.info("Showing $displayMinutes-minute reminder (offset=$offset) for ${prayer.name} at ${prayer.time}")
            notifications.add(
                PrayerNotification(
                    title = JadwalShalatBundle.message("plugin.name"),
                    content = JadwalShalatBundle.message("notification.before", prayer.name, displayMinutes, prayer.time),
                    type = PrayerNotifier.reminderType(displayMinutes),
                    lingerMillis = UPCOMING_LINGER_MILLIS,
                ),
            )
        }
    }

    private fun getParsedOffsets(raw: String): List<Int> {
        if (raw == cachedOffsetsRaw) {
            return cachedOffsetsParsed
        }
        val parsed = ReminderPolicy.parseOffsets(raw)
        cachedOffsetsRaw = raw
        cachedOffsetsParsed = parsed
        return parsed
    }

    companion object {
        private val LOG = Logger.getInstance(PrayerReminderTracker::class.java)
        private const val PRAYER_START_GRACE_MILLIS = 5 * 60_000L
        private const val UPCOMING_LINGER_MILLIS = 12_000L
    }
}
