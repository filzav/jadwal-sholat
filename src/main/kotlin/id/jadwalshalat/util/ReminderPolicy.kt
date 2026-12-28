package id.jadwalshalat.util

import kotlin.math.ceil

/**
 * Pure reminder offset parsing, validation, and trigger-crossing policy.
 */
object ReminderPolicy {
    val DEFAULT_OFFSETS_MINUTES = listOf(15, 10, 5)
    private const val MIN_OFFSET_MINUTES = 1
    private const val MAX_OFFSET_MINUTES = 120
    private const val INITIAL_TICK_TOLERANCE_MILLIS = 2_000L

    fun hasValidOffsets(raw: String?): Boolean {
        val tokens = raw.orEmpty()
            .split(',', ';', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { token ->
            val value = token.toIntOrNull()
            value != null && value in MIN_OFFSET_MINUTES..MAX_OFFSET_MINUTES
        }
    }

    fun parseOffsets(raw: String?): List<Int> {
        val parsed = raw.orEmpty()
            .split(',', ';', ' ')
            .mapNotNull { token -> token.trim().toIntOrNull() }
            .filter { it in MIN_OFFSET_MINUTES..MAX_OFFSET_MINUTES }
            .distinct()
            .sortedDescending()
        return parsed.ifEmpty { DEFAULT_OFFSETS_MINUTES }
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
            remainingMillis > threshold - INITIAL_TICK_TOLERANCE_MILLIS
        return crossed || landedOnOffset
    }

    /**
     * Returns the single most relevant (smallest) reminder offset that should fire on this tick,
     * avoiding firing multiple stale offsets simultaneously after sleep or lag.
     */
    fun offsetToFire(
        remainingMillis: Long,
        previousRemainingMillis: Long?,
        offsets: List<Int> = DEFAULT_OFFSETS_MINUTES,
    ): Int? {
        return offsets
            .sorted()
            .firstOrNull { offset -> shouldFireReminder(offset, remainingMillis, previousRemainingMillis) }
    }

    fun remainingMinutesForNotification(remainingMillis: Long, crossedOffsetMinutes: Int): Int {
        val actualMinutes = ceil(remainingMillis.coerceAtLeast(1L) / 60_000.0).toInt().coerceAtLeast(1)
        return minOf(crossedOffsetMinutes, actualMinutes)
    }

    fun reminderKey(isoDate: String, prayerName: String, offsetMinutes: Int): String {
        return "$isoDate|$prayerName|$offsetMinutes"
    }
}
