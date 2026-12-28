package id.jadwalshalat.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.PrayerScheduleListener
import id.jadwalshalat.service.PrayerUiSnapshot
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.PrayerTimeUtils
import java.awt.BorderLayout
import java.awt.Font
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.time.LocalDateTime
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.SwingConstants

class PrayerToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val panel = PrayerSchedulePanel()
        val content = ContentFactory.getInstance().createContent(panel, "", false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)

        val manager = ActionManager.getInstance()
        val titleActions = listOfNotNull(
            manager.getAction("id.jadwalshalat.SearchCity"),
            manager.getAction("id.jadwalshalat.Refresh"),
            manager.getAction("id.jadwalshalat.ToggleCityName"),
            manager.getAction("id.jadwalshalat.ToggleReminders"),
            manager.getAction("id.jadwalshalat.PreviewReminder"),
        )
        toolWindow.setTitleActions(titleActions)
    }
}

private class PrayerSchedulePanel : JPanel(BorderLayout()), Disposable {
    private val body = JPanel(BorderLayout())
    private val connection = ApplicationManager.getApplication().messageBus.connect(this)

    @Volatile
    private var disposed = false
    private var registeredVisible = false
    private var renderedStructureKey: String? = null
    private var nextCountdownLabel: JBLabel? = null
    private var nextProgressBar: JProgressBar? = null
    private var nextTimeLabel: JLabel? = null
    private var lastHighlightColor: JBColor? = null

    private val visibilityListener = HierarchyListener { event ->
        if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
            syncVisibility()
        }
    }

    init {
        border = JBUI.Borders.empty(12)
        add(JBScrollPane(body), BorderLayout.CENTER)
        addHierarchyListener(visibilityListener)
        PrayerCoordinator.getInstance().ensureStarted()
        syncVisibility()
        connection.subscribe(PrayerScheduleListener.TOPIC, PrayerScheduleListener { updateView() })
    }

    private fun syncVisibility() {
        if (disposed) return
        val visibleNow = isShowing
        if (visibleNow != registeredVisible) {
            registeredVisible = visibleNow
            val coordinator = PrayerCoordinator.getInstance()
            if (visibleNow) {
                coordinator.registerPanelVisible()
                updateView()
            } else {
                coordinator.unregisterPanelVisible()
            }
        }
    }

    private fun updateView() {
        val app = ApplicationManager.getApplication() ?: return
        val runUpdate = {
            if (!disposed && isShowing) {
                val snapshot = PrayerCoordinator.getInstance().uiSnapshot
                val parsed = snapshot.parsedToday
                val next = snapshot.nextPrayer
                val now = if (parsed != null) LocalDateTime.now(parsed.zoneId) else LocalDateTime.now()
                val structureKey = buildStructureKey(snapshot, parsed, next, now)

                if (structureKey != renderedStructureKey) {
                    renderedStructureKey = structureKey
                    nextCountdownLabel = null
                    nextProgressBar = null
                    nextTimeLabel = null
                    lastHighlightColor = null
                    body.removeAll()
                    body.add(createContent(snapshot, parsed, next, now), BorderLayout.NORTH)
                    body.revalidate()
                    body.repaint()
                } else if (parsed != null && next != null) {
                    val countdownText = formatNextComment(next)
                    if (nextCountdownLabel?.text != countdownText) {
                        nextCountdownLabel?.text = countdownText
                    }
                    val progress = PrayerTimeUtils.prayerProgressPercent(parsed, next, now)
                    if (nextProgressBar?.value != progress) {
                        nextProgressBar?.value = progress
                    }
                    val color = highlightColor(next.remainingMillis)
                    if (color !== lastHighlightColor) {
                        lastHighlightColor = color
                        nextTimeLabel?.foreground = color
                    }
                }
            }
        }
        if (app.isDispatchThread) {
            runUpdate()
        } else {
            app.invokeLater(runUpdate)
        }
    }

    private fun buildStructureKey(
        snapshot: PrayerUiSnapshot,
        parsed: ParsedSchedule?,
        next: NextPrayer?,
        now: LocalDateTime,
    ): String {
        val settings = JadwalShalatSettings.getInstance()
        if (parsed == null) {
            return "loading|${snapshot.statusText}"
        }
        val passedCount = parsed.displayEntries(settings.showImsakAndDhuha).count { prayer ->
            prayer.dateTime.isBefore(now)
        }
        val nextKey = next?.let { "${it.target.toLocalDate()}|${it.name}|${it.time}" } ?: "none"
        return "${parsed.fingerprint}|$nextKey|$passedCount|" +
            "${settings.showImsakAndDhuha}|${settings.showHijriDate}|${settings.remindersEnabled}"
    }

    private fun formatNextComment(prayer: NextPrayer): String {
        return JadwalShalatBundle.message(
            "toolwindow.next",
            prayer.name,
            prayer.time,
            PrayerTimeUtils.countdown(prayer.remainingMillis).toString(),
        )
    }

    private fun highlightColor(remainingMillis: Long): JBColor {
        return when {
            remainingMillis <= 5 * 60_000L -> COLOR_URGENT
            remainingMillis <= 15 * 60_000L -> COLOR_SOON
            else -> COLOR_NORMAL
        }
    }

    private fun createContent(
        snapshot: PrayerUiSnapshot,
        parsed: ParsedSchedule?,
        next: NextPrayer?,
        now: LocalDateTime,
    ): JComponent {
        if (parsed == null) {
            return JBLabel(snapshot.statusText, SwingConstants.LEFT).apply {
                putClientProperty("html.disable", true)
            }
        }

        val schedule = parsed.schedule
        val settings = JadwalShalatSettings.getInstance()
        val isNextToday = next != null && next.target.toLocalDate() == parsed.date
        val escape = StringUtil::escapeXmlEntities

        return panel {
            row {
                val cityLabel = label("${JadwalShalatBundle.message("toolwindow.city")}: ${schedule.cityName}")
                    .bold()
                    .align(AlignX.FILL)
                    .component
                cityLabel.putClientProperty("html.disable", true)
            }
            row {
                comment(
                    "${escape(schedule.region)} · ${escape(schedule.dateLabel)} (${escape(parsed.zoneShortLabel)})",
                )
            }
            if (settings.showHijriDate) {
                parsed.hijriLabel?.takeIf { it.isNotEmpty() }?.let { hijri ->
                    row {
                        comment(escape(hijri))
                    }
                }
            }
            separator()
            parsed.displayEntries(settings.showImsakAndDhuha).forEach { prayer ->
                val isNext = isNextToday && next.name == prayer.displayName && next.time == prayer.timeText
                val isPassed = !isNext && prayer.dateTime.isBefore(now)

                row(prayer.displayName) {
                    val timeLabel = label(prayer.timeText).component
                    timeLabel.putClientProperty("html.disable", true)
                    if (isNext) {
                        val color = highlightColor(next.remainingMillis)
                        timeLabel.font = timeLabel.font.deriveFont(Font.BOLD)
                        timeLabel.foreground = color
                        nextTimeLabel = timeLabel
                        lastHighlightColor = color
                    } else if (isPassed) {
                        timeLabel.foreground = UIUtil.getContextHelpForeground()
                    }
                }
            }
            separator()
            next?.let { prayer ->
                row {
                    val countdownLabel = JBLabel(formatNextComment(prayer)).apply {
                        putClientProperty("html.disable", true)
                        foreground = UIUtil.getContextHelpForeground()
                    }
                    nextCountdownLabel = cell(countdownLabel).component
                }
                row {
                    val bar = JProgressBar(0, 100).apply {
                        value = PrayerTimeUtils.prayerProgressPercent(parsed, prayer, now)
                        isStringPainted = false
                    }
                    nextProgressBar = cell(bar).align(AlignX.FILL).component
                }
            }
            if (!settings.remindersEnabled) {
                row {
                    comment("🔕 ${escape(JadwalShalatBundle.message("toolwindow.muted"))}")
                }
            }
            row {
                comment(escape(JadwalShalatBundle.message("toolwindow.source")))
            }
        }
    }

    override fun dispose() {
        disposed = true
        removeHierarchyListener(visibilityListener)
        if (registeredVisible) {
            registeredVisible = false
            PrayerCoordinator.getInstance().unregisterPanelVisible()
        }
        nextCountdownLabel = null
        nextProgressBar = null
        nextTimeLabel = null
        lastHighlightColor = null
    }

    companion object {
        private val COLOR_URGENT = JBColor(0xDC2626, 0xF87171)
        private val COLOR_SOON = JBColor(0xB45309, 0xFBBF24)
        private val COLOR_NORMAL = JBColor(0x0B6E4F, 0x6EE7B7)
    }
}
