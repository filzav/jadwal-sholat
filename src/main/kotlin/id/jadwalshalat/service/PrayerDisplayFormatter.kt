package id.jadwalshalat.service

import com.intellij.openapi.util.text.StringUtil
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.PrayerTimeUtils

/**
 * Formats status-bar text, HTML-escaped tooltips, and sanitized user-facing error messages.
 * Caches the rendered schedule tooltip until the underlying schedule or display settings change.
 */
internal class PrayerDisplayFormatter {
    private var cachedTooltipKey: String? = null
    private var cachedTooltipHtml: String = buildPlainTooltip(JadwalShalatBundle.message("plugin.name"))

    fun invalidateTooltipCache() {
        cachedTooltipKey = null
    }

    fun buildStatusText(
        schedule: DailySchedule,
        prayer: NextPrayer,
        settings: JadwalShalatSettings,
    ): String {
        val countdown = PrayerTimeUtils.formatCountdown(prayer.remainingMillis, settings.compactStatusBar)
        val mutePrefix = if (settings.remindersEnabled) "" else "🔕 "
        return if (settings.showCityName) {
            "🕌 $mutePrefix${schedule.cityName} · ${prayer.name} ${prayer.time} · $countdown"
        } else {
            "🕌 $mutePrefix${prayer.name} ${prayer.time} · $countdown"
        }
    }

    fun getOrBuildTooltip(parsed: ParsedSchedule, settings: JadwalShalatSettings): String {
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
        val hint = escape(JadwalShalatBundle.message("tooltip.clickToChange"))
        return buildString {
            append("<html>")
            append("<b>").append(escape(schedule.cityName)).append(" · ").append(escape(schedule.region)).append("</b><br>")
            append(dateText).append("<br><br>")
            append("<table cellspacing='0' cellpadding='1'>").append(rows).append("</table><br>")
            append(source)
            if (!settings.remindersEnabled) {
                append("<br><i>").append(escape(JadwalShalatBundle.message("toolwindow.muted"))).append("</i>")
            }
            append("<br><span style='color:gray;'>").append(hint).append("</span>")
            append("</html>")
        }
    }

    companion object {
        private const val MAX_ERROR_MESSAGE_LENGTH = 240

        fun buildPlainTooltip(text: String): String {
            return "<html>${StringUtil.escapeXmlEntities(text)}</html>"
        }

        fun sanitizeErrorMessage(
            error: Throwable,
            fallback: String = JadwalShalatBundle.message("status.error"),
        ): String {
            val raw = error.message?.trim().orEmpty()
            if (raw.isEmpty() || raw.contains('<') || raw.length > MAX_ERROR_MESSAGE_LENGTH) {
                return fallback
            }
            return raw
        }
    }
}
