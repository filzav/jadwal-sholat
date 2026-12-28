package id.jadwalshalat.ui

import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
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
import id.jadwalshalat.model.DailySchedule
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.PrayerScheduleListener
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.PrayerTimeUtils
import java.awt.BorderLayout
import java.awt.Font
import java.time.LocalDate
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

private class PrayerSchedulePanel : JPanel(BorderLayout()), com.intellij.openapi.Disposable {
    private val body = JPanel(BorderLayout())
    private val connection = ApplicationManager.getApplication().messageBus.connect(this)
    private var disposed = false
    private var renderedStructureKey: String? = null
    private var nextCountdownLabel: JBLabel? = null
    private var nextProgressBar: JProgressBar? = null
    private var nextTimeLabel: JLabel? = null

    init {
        border = JBUI.Borders.empty(12)
        add(JBScrollPane(body), BorderLayout.CENTER)
        PrayerCoordinator.getInstance().ensureStarted()
        updateView()
        connection.subscribe(PrayerScheduleListener.TOPIC, PrayerScheduleListener { updateView() })
    }

    private fun updateView() {
        val app = ApplicationManager.getApplication() ?: return
        val runUpdate = {
            if (!disposed) {
                val coordinator = PrayerCoordinator.getInstance()
                val schedule = coordinator.todaySchedule
                val next = coordinator.nextPrayer
                val now = LocalDateTime.now()
                val structureKey = buildStructureKey(coordinator, schedule, next, now)

                if (structureKey != renderedStructureKey) {
                    renderedStructureKey = structureKey
                    nextCountdownLabel = null
                    nextProgressBar = null
                    nextTimeLabel = null
                    body.removeAll()
                    body.add(createContent(coordinator, schedule, next, now), BorderLayout.NORTH)
                    body.revalidate()
                    body.repaint()
                } else if (schedule != null && next != null) {
                    nextCountdownLabel?.text = formatNextComment(next)
                    nextProgressBar?.value = PrayerTimeUtils.prayerProgressPercent(schedule, next, now)
                    nextTimeLabel?.foreground = highlightColor(next.remainingMillis)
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
        coordinator: PrayerCoordinator,
        schedule: DailySchedule?,
        next: NextPrayer?,
        now: LocalDateTime,
    ): String {
        val settings = JadwalShalatSettings.getInstance()
        if (schedule == null) {
            return "loading|${coordinator.statusText}"
        }
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(now.toLocalDate())
        val passedCount = schedule.displayTimes(settings.showImsakAndDhuha).count { prayer ->
            LocalDateTime.of(scheduleDate, PrayerTimeUtils.parseClock(prayer.time)).isBefore(now)
        }
        val nextKey = next?.let { "${it.target.toLocalDate()}|${it.name}|${it.time}" } ?: "none"
        return "${schedule.cityId}|${schedule.isoDate}|$nextKey|$passedCount|" +
            "${settings.showImsakAndDhuha}|${settings.showHijriDate}|${settings.remindersEnabled}"
    }

    private fun formatNextComment(prayer: NextPrayer): String {
        return "Next: ${prayer.name} ${prayer.time} · ${PrayerTimeUtils.countdown(prayer.remainingMillis)}"
    }

    private fun highlightColor(remainingMillis: Long): JBColor {
        return when {
            remainingMillis <= 5 * 60_000L -> JBColor(0xDC2626, 0xF87171)
            remainingMillis <= 15 * 60_000L -> JBColor(0xB45309, 0xFBBF24)
            else -> JBColor(0x0B6E4F, 0x6EE7B7)
        }
    }

    private fun createContent(
        coordinator: PrayerCoordinator,
        schedule: DailySchedule?,
        next: NextPrayer?,
        now: LocalDateTime,
    ): JComponent {
        if (schedule == null) {
            return JBLabel(coordinator.statusText, SwingConstants.LEFT)
        }

        val settings = JadwalShalatSettings.getInstance()
        val scheduleDate = runCatching { LocalDate.parse(schedule.isoDate) }.getOrDefault(now.toLocalDate())
        val isNextToday = next != null && next.target.toLocalDate().toString() == schedule.isoDate

        return panel {
            row {
                label("${JadwalShalatBundle.message("toolwindow.city")}: ${schedule.cityName}")
                    .bold()
                    .align(AlignX.FILL)
            }
            row {
                comment("${schedule.region} · ${schedule.dateLabel}")
            }
            if (settings.showHijriDate) {
                row {
                    comment(PrayerTimeUtils.hijriDateLabel(scheduleDate))
                }
            }
            separator()
            schedule.displayTimes(settings.showImsakAndDhuha).forEach { prayer ->
                val label = PrayerTimeUtils.displayName(prayer.name, scheduleDate)
                val isNext = isNextToday &&
                    (next.name == label || next.name.startsWith(prayer.name)) &&
                    next.time == prayer.time
                val prayerDateTime = LocalDateTime.of(scheduleDate, PrayerTimeUtils.parseClock(prayer.time))
                val isPassed = !isNext && prayerDateTime.isBefore(now)

                row(label) {
                    val timeLabel = label(prayer.time).component
                    if (isNext) {
                        timeLabel.font = timeLabel.font.deriveFont(Font.BOLD)
                        timeLabel.foreground = highlightColor(next.remainingMillis)
                        nextTimeLabel = timeLabel
                    } else if (isPassed) {
                        timeLabel.foreground = UIUtil.getContextHelpForeground()
                    }
                }
            }
            separator()
            next?.let { prayer ->
                row {
                    val countdownLabel = JBLabel(formatNextComment(prayer)).apply {
                        foreground = UIUtil.getContextHelpForeground()
                    }
                    nextCountdownLabel = cell(countdownLabel).component
                }
                row {
                    val bar = JProgressBar(0, 100).apply {
                        value = PrayerTimeUtils.prayerProgressPercent(schedule, prayer, now)
                        isStringPainted = false
                    }
                    nextProgressBar = cell(bar).align(AlignX.FILL).component
                }
            }
            if (!settings.remindersEnabled) {
                row {
                    comment("🔕 ${JadwalShalatBundle.message("toolwindow.muted")}")
                }
            }
            row {
                comment(JadwalShalatBundle.message("toolwindow.source"))
            }
        }
    }

    override fun dispose() {
        disposed = true
        nextCountdownLabel = null
        nextProgressBar = null
        nextTimeLabel = null
    }
}
