package id.jadwalshalat.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.AsyncProcessIcon
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import id.jadwalshalat.JadwalShalatBundle
import id.jadwalshalat.actions.SearchCityAction
import id.jadwalshalat.model.NextPrayer
import id.jadwalshalat.model.ParsedSchedule
import id.jadwalshalat.model.ScheduledPrayer
import id.jadwalshalat.service.PrayerCoordinator
import id.jadwalshalat.service.PrayerScheduleListener
import id.jadwalshalat.service.PrayerUiSnapshot
import id.jadwalshalat.settings.JadwalShalatSettings
import id.jadwalshalat.util.PrayerTimeUtils
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import java.time.LocalDateTime
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants
import javax.swing.Scrollable
import javax.swing.SwingConstants

internal class PrayerSchedulePanel(
    private val project: Project? = null,
) : JPanel(BorderLayout()), Disposable {
    private val viewportHost = ResponsiveVerticalPanel()
    private val scrollPane = JBScrollPane(
        viewportHost,
        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER,
    )
    private val connection = ApplicationManager.getApplication().messageBus.connect(this)

    @Volatile
    private var disposed = false
    private var registeredVisible = false
    private var renderedStructureKey: String? = null

    private var heroCard: RoundedCardPanel? = null
    private var heroUrgencyBadge: PillBadgeLabel? = null
    private var heroCountdownLabel: JBLabel? = null
    private var heroPercentLabel: JBLabel? = null
    private var nextProgressBar: RoundedPillProgressBar? = null
    private var nextRowPanel: PrayerRowPanel? = null
    private var nextTimeLabel: JLabel? = null
    private var loadingIcon: AsyncProcessIcon? = null
    private var lastUrgency: UrgencyLevel? = null

    private val visibilityListener = HierarchyListener { event ->
        if ((event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong()) != 0L) {
            syncVisibility()
        }
    }

    init {
        isOpaque = false
        scrollPane.border = JBUI.Borders.empty()
        scrollPane.viewportBorder = JBUI.Borders.empty()
        scrollPane.isOpaque = false
        scrollPane.viewport.isOpaque = false
        viewportHost.border = JBUI.Borders.empty(12, 12, 14, 12)
        add(scrollPane, BorderLayout.CENTER)
        addHierarchyListener(visibilityListener)

        PrayerCoordinator.getInstance().ensureStarted()
        syncVisibility()
        connection.subscribe(PrayerScheduleListener.TOPIC, PrayerScheduleListener { updateView() })
    }

    internal fun tracksViewportWidthForTest(): Boolean = viewportHost.scrollableTracksViewportWidth

    internal fun renderSnapshotForTest(snapshot: PrayerUiSnapshot, now: LocalDateTime) {
        applySnapshot(snapshot, now, forceRender = true)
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
                val now = if (parsed != null) LocalDateTime.now(parsed.zoneId) else LocalDateTime.now()
                applySnapshot(snapshot, now, forceRender = false)
            }
        }
        if (app.isDispatchThread) {
            runUpdate()
        } else {
            app.invokeLater(runUpdate)
        }
    }

    private fun applySnapshot(
        snapshot: PrayerUiSnapshot,
        now: LocalDateTime,
        forceRender: Boolean,
    ) {
        val parsed = snapshot.parsedToday
        val next = snapshot.nextPrayer
        val structureKey = buildStructureKey(snapshot, parsed, next, now)

        if (forceRender || structureKey != renderedStructureKey) {
            renderedStructureKey = structureKey
            disposeLoadingIcon()
            heroCard = null
            heroUrgencyBadge = null
            heroCountdownLabel = null
            heroPercentLabel = null
            nextProgressBar = null
            nextRowPanel = null
            nextTimeLabel = null
            lastUrgency = null

            viewportHost.removeAll()
            val content = buildContent(snapshot, parsed, next, now)
            content.alignmentX = Component.LEFT_ALIGNMENT
            viewportHost.add(content)
            viewportHost.revalidate()
            viewportHost.repaint()
        } else if (parsed != null && next != null) {
            updateDynamicMetrics(parsed, next, now)
        }
    }

    private fun updateDynamicMetrics(
        parsed: ParsedSchedule,
        next: NextPrayer,
        now: LocalDateTime,
    ) {
        val countdownText = PrayerTimeUtils.countdown(next.remainingMillis).toString()
        if (heroCountdownLabel?.text != countdownText) {
            heroCountdownLabel?.text = countdownText
        }
        val progress = PrayerTimeUtils.prayerProgressPercent(parsed, next, now)
        if (nextProgressBar?.percent != progress) {
            nextProgressBar?.percent = progress
        }
        val percentText = "$progress%"
        if (heroPercentLabel?.text != percentText) {
            heroPercentLabel?.text = percentText
        }

        val urgency = PrayerTheme.urgencyFor(next.remainingMillis)
        if (urgency != lastUrgency) {
            lastUrgency = urgency
            val accent = PrayerTheme.accentColor(urgency)
            val surface = PrayerTheme.surfaceColor(urgency)
            val border = PrayerTheme.borderColor(urgency)
            heroCard?.apply {
                fillColor = surface
                strokeColor = border
                repaint()
            }
            heroUrgencyBadge?.apply {
                text = PrayerTheme.urgencyBadgeLabel(urgency)
                foreground = accent
                pillBackground = border
                repaint()
            }
            heroCountdownLabel?.foreground = accent
            nextProgressBar?.apply {
                fillColor = accent
                repaint()
            }
            nextRowPanel?.apply {
                highlightFill = surface
                repaint()
            }
            nextTimeLabel?.foreground = accent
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
            return "empty|${snapshot.statusText}"
        }
        val passedCount = parsed.displayEntries(settings.showImsakAndDhuha).count { prayer ->
            prayer.dateTime.isBefore(now)
        }
        val nextKey = next?.let { "${it.target.toLocalDate()}|${it.name}|${it.time}" } ?: "none"
        return "${parsed.fingerprint}|$nextKey|$passedCount|" +
            "${settings.showImsakAndDhuha}|${settings.showHijriDate}|${settings.remindersEnabled}"
    }

    private fun buildContent(
        snapshot: PrayerUiSnapshot,
        parsed: ParsedSchedule?,
        next: NextPrayer?,
        now: LocalDateTime,
    ): JComponent {
        if (parsed == null) {
            return buildEmptyState(snapshot)
        }

        val settings = JadwalShalatSettings.getInstance()
        val root = verticalStack()

        root.add(buildHeader(parsed, settings))
        root.add(Box.createVerticalStrut(JBUI.scale(10)))

        if (!settings.remindersEnabled) {
            root.add(buildMutedBanner())
            root.add(Box.createVerticalStrut(JBUI.scale(10)))
        }

        if (next != null) {
            root.add(buildHeroCard(parsed, next, now))
            root.add(Box.createVerticalStrut(JBUI.scale(12)))
        }

        root.add(buildScheduleCard(parsed, next, now, settings))
        root.add(Box.createVerticalStrut(JBUI.scale(10)))
        root.add(buildFooter())

        return root
    }

    private fun buildEmptyState(snapshot: PrayerUiSnapshot): JComponent {
        val isError = snapshot.statusText == JadwalShalatBundle.message("status.error")
        val card = RoundedCardPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(18, 14)
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val stack = verticalStack()

        val titleRow = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
        }
        if (isError) {
            titleRow.add(JBLabel(AllIcons.General.ErrorDialog))
        } else {
            val spinner = AsyncProcessIcon("LoadingPrayerSchedule")
            loadingIcon = spinner
            titleRow.add(spinner)
        }
        val titleLabel = plainLabel(snapshot.statusText).apply {
            font = JBFont.label().asBold()
        }
        titleRow.add(titleLabel)
        stack.add(titleRow)

        if (isError) {
            stack.add(Box.createVerticalStrut(JBUI.scale(6)))
            val subtitle = plainLabel(JadwalShalatBundle.message("toolwindow.error.subtitle")).apply {
                foreground = PrayerTheme.secondaryForeground()
                font = JBFont.small()
                alignmentX = Component.LEFT_ALIGNMENT
            }
            stack.add(subtitle)
            stack.add(Box.createVerticalStrut(JBUI.scale(12)))

            val actions = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                alignmentX = Component.LEFT_ALIGNMENT
            }
            val retryButton = JButton(JadwalShalatBundle.message("toolwindow.retry"), AllIcons.Actions.Refresh).apply {
                addActionListener { triggerManualRetry() }
            }
            val changeCityLink = ActionLink(JadwalShalatBundle.message("toolwindow.changeCity")) {
                SearchCityAction.searchAndApply(project)
            }
            actions.add(retryButton)
            actions.add(changeCityLink)
            stack.add(actions)
        }

        card.add(stack, BorderLayout.CENTER)
        return card
    }

    private fun buildHeader(parsed: ParsedSchedule, settings: JadwalShalatSettings): JComponent {
        val schedule = parsed.schedule
        val header = verticalStack()

        val cityBar = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(28))
        }

        val cityPill = ClickableHeaderLabel(schedule.cityName) {
            SearchCityAction.searchAndApply(project)
        }
        val zoneBadge = PillBadgeLabel(
            text = parsed.zoneShortLabel,
            pillBackground = PrayerTheme.BADGE_NEUTRAL_BG,
            foregroundColor = PrayerTheme.BADGE_NEUTRAL_FG,
        )
        cityBar.add(cityPill, BorderLayout.CENTER)
        cityBar.add(zoneBadge, BorderLayout.EAST)
        header.add(cityBar)

        header.add(Box.createVerticalStrut(JBUI.scale(4)))
        val regionDate = plainLabel("${schedule.region} · ${schedule.dateLabel}").apply {
            foreground = PrayerTheme.secondaryForeground()
            font = JBFont.small()
            alignmentX = Component.LEFT_ALIGNMENT
        }
        header.add(regionDate)

        if (settings.showHijriDate) {
            parsed.hijriLabel?.takeIf { it.isNotEmpty() }?.let { hijri ->
                header.add(Box.createVerticalStrut(JBUI.scale(2)))
                val hijriLabel = plainLabel(hijri).apply {
                    foreground = PrayerTheme.secondaryForeground()
                    font = JBFont.small()
                    alignmentX = Component.LEFT_ALIGNMENT
                }
                header.add(hijriLabel)
            }
        }
        return header
    }

    private fun buildMutedBanner(): JComponent {
        val banner = RoundedCardPanel(
            layout = BorderLayout(JBUI.scale(8), 0),
            fillColor = PrayerTheme.MUTED_BANNER_BG,
            strokeColor = PrayerTheme.MUTED_BANNER_BORDER,
            cornerRadius = 8,
        ).apply {
            border = JBUI.Borders.empty(7, 10)
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(38))
        }

        val label = plainLabel(JadwalShalatBundle.message("toolwindow.muted")).apply {
            icon = AllIcons.General.BalloonWarning
            foreground = PrayerTheme.MUTED_BANNER_FG
            font = JBFont.small().asBold()
        }
        val unmuteLink = ActionLink(JadwalShalatBundle.message("toolwindow.unmute")) {
            JadwalShalatSettings.getInstance().remindersEnabled = true
            PrayerCoordinator.getInstance().refreshDisplay()
        }.apply {
            font = JBFont.small().asBold()
        }

        banner.add(label, BorderLayout.CENTER)
        banner.add(unmuteLink, BorderLayout.EAST)
        return banner
    }

    private fun buildHeroCard(
        parsed: ParsedSchedule,
        next: NextPrayer,
        now: LocalDateTime,
    ): JComponent {
        val urgency = PrayerTheme.urgencyFor(next.remainingMillis)
        lastUrgency = urgency
        val accent = PrayerTheme.accentColor(urgency)
        val surface = PrayerTheme.surfaceColor(urgency)
        val accentBorder = PrayerTheme.borderColor(urgency)
        val isTomorrow = next.target.toLocalDate() != parsed.date
        val progress = PrayerTimeUtils.prayerProgressPercent(parsed, next, now)

        val card = RoundedCardPanel(
            layout = BorderLayout(),
            fillColor = surface,
            strokeColor = accentBorder,
            cornerRadius = 10,
        ).apply {
            border = JBUI.Borders.empty(12, 12, 11, 12)
            alignmentX = Component.LEFT_ALIGNMENT
        }
        heroCard = card

        val stack = verticalStack()

        // Row 1: Caption + urgency pill
        val topRow = JPanel(BorderLayout(JBUI.scale(6), 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val captionText = if (isTomorrow) {
            JadwalShalatBundle.message("toolwindow.next.tomorrow", next.time)
        } else {
            JadwalShalatBundle.message("toolwindow.next.caption")
        }
        val caption = plainLabel(captionText).apply {
            font = JBFont.small().asBold()
            foreground = PrayerTheme.secondaryForeground()
        }
        val badge = PillBadgeLabel(
            text = PrayerTheme.urgencyBadgeLabel(urgency),
            pillBackground = accentBorder,
            foregroundColor = accent,
        )
        heroUrgencyBadge = badge
        topRow.add(caption, BorderLayout.WEST)
        topRow.add(badge, BorderLayout.EAST)
        stack.add(topRow)

        stack.add(Box.createVerticalStrut(JBUI.scale(6)))

        // Row 2: Prayer name + time on left, large tabular countdown on right
        val midRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val nameStack = verticalStack()
        val nameLabel = plainLabel(next.name).apply {
            font = JBFont.h3().asBold()
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val clockLabel = plainLabel(next.time).apply {
            font = PrayerTheme.tabularFont(sizeDelta = 0f, bold = false)
            foreground = PrayerTheme.secondaryForeground()
            alignmentX = Component.LEFT_ALIGNMENT
        }
        nameStack.add(nameLabel)
        nameStack.add(clockLabel)

        val countdown = plainLabel(PrayerTimeUtils.countdown(next.remainingMillis).toString()).apply {
            font = PrayerTheme.tabularFont(sizeDelta = 5f, bold = true)
            foreground = accent
            horizontalAlignment = SwingConstants.RIGHT
        }
        heroCountdownLabel = countdown

        midRow.add(nameStack, BorderLayout.CENTER)
        midRow.add(countdown, BorderLayout.EAST)
        stack.add(midRow)

        stack.add(Box.createVerticalStrut(JBUI.scale(10)))

        // Row 3: Rounded progress bar + percentage
        val progressRow = JPanel(BorderLayout(JBUI.scale(8), 0)).apply {
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val bar = RoundedPillProgressBar(initialPercent = progress, fillColor = accent).apply {
            targetPrayerName = next.name
        }
        nextProgressBar = bar
        val pctLabel = plainLabel("$progress%").apply {
            font = PrayerTheme.tabularFont(sizeDelta = -1f, bold = false)
            foreground = PrayerTheme.secondaryForeground()
        }
        heroPercentLabel = pctLabel

        val barWrapper = JPanel(BorderLayout()).apply {
            isOpaque = false
            border = JBUI.Borders.empty(4, 0)
            add(bar, BorderLayout.CENTER)
        }
        progressRow.add(barWrapper, BorderLayout.CENTER)
        progressRow.add(pctLabel, BorderLayout.EAST)
        stack.add(progressRow)

        card.add(stack, BorderLayout.CENTER)
        return card
    }

    private fun buildScheduleCard(
        parsed: ParsedSchedule,
        next: NextPrayer?,
        now: LocalDateTime,
        settings: JadwalShalatSettings,
    ): JComponent {
        val isNextToday = next != null && next.target.toLocalDate() == parsed.date
        val card = RoundedCardPanel(BorderLayout()).apply {
            border = JBUI.Borders.empty(10, 8, 8, 8)
            alignmentX = Component.LEFT_ALIGNMENT
        }
        val stack = verticalStack()

        val heading = plainLabel(JadwalShalatBundle.message("toolwindow.today.heading")).apply {
            font = JBFont.small().asBold()
            foreground = PrayerTheme.secondaryForeground()
            border = JBUI.Borders.empty(0, 6, 6, 6)
            alignmentX = Component.LEFT_ALIGNMENT
        }
        stack.add(heading)

        val entries = parsed.displayEntries(settings.showImsakAndDhuha)
        entries.forEachIndexed { index, prayer ->
            val isNext = isNextToday && next.name == prayer.displayName && next.time == prayer.timeText
            val isPassed = !isNext && prayer.dateTime.isBefore(now)
            val row = buildPrayerRow(prayer, isNext, isPassed, next)
            stack.add(row)
            if (index < entries.lastIndex) {
                stack.add(Box.createVerticalStrut(JBUI.scale(2)))
            }
        }

        card.add(stack, BorderLayout.CENTER)
        return card
    }

    private fun buildPrayerRow(
        prayer: ScheduledPrayer,
        isNext: Boolean,
        isPassed: Boolean,
        next: NextPrayer?,
    ): JComponent {
        val urgency = if (isNext && next != null) PrayerTheme.urgencyFor(next.remainingMillis) else null
        val accent = urgency?.let(PrayerTheme::accentColor)
        val highlightBg = urgency?.let(PrayerTheme::surfaceColor)

        val row = PrayerRowPanel(
            isNext = isNext,
            highlightFill = highlightBg,
        ).apply {
            border = JBUI.Borders.empty(6, 8)
            alignmentX = Component.LEFT_ALIGNMENT
            maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(34))
        }

        val left = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
            isOpaque = false
        }
        val nameLabel = plainLabel(prayer.displayName).apply {
            font = if (isNext) JBFont.label().asBold() else JBFont.label()
            if (isPassed) {
                foreground = PrayerTheme.secondaryForeground()
            }
        }
        left.add(nameLabel)
        if (isNext && urgency != null) {
            val nextBadge = PillBadgeLabel(
                text = JadwalShalatBundle.message("toolwindow.badge.next"),
                pillBackground = PrayerTheme.borderColor(urgency),
                foregroundColor = PrayerTheme.accentColor(urgency),
            )
            left.add(nextBadge)
        }

        val timeLabel = plainLabel(prayer.timeText).apply {
            font = PrayerTheme.tabularFont(sizeDelta = 0f, bold = isNext)
            horizontalAlignment = SwingConstants.RIGHT
            foreground = when {
                isNext && accent != null -> accent
                isPassed -> PrayerTheme.secondaryForeground()
                else -> foreground
            }
        }

        if (isNext) {
            nextRowPanel = row
            nextTimeLabel = timeLabel
        }

        val a11yKey = when {
            isNext -> "a11y.row.next"
            isPassed -> "a11y.row.passed"
            else -> "a11y.row.upcoming"
        }
        row.accessibleContext?.accessibleName = JadwalShalatBundle.message(a11yKey, prayer.displayName, prayer.timeText)

        row.add(left, BorderLayout.CENTER)
        row.add(timeLabel, BorderLayout.EAST)
        return row
    }

    private fun buildFooter(): JComponent {
        return plainLabel(JadwalShalatBundle.message("toolwindow.source")).apply {
            font = JBFont.small()
            foreground = PrayerTheme.secondaryForeground()
            border = JBUI.Borders.empty(0, 2)
            alignmentX = Component.LEFT_ALIGNMENT
        }
    }

    private fun triggerManualRetry() {
        ProgressManager.getInstance().run(object : Task.Backgroundable(
            project,
            JadwalShalatBundle.message("status.loading"),
            true,
        ) {
            override fun run(indicator: ProgressIndicator) {
                runCatching { PrayerCoordinator.getInstance().refreshSync(indicator) }
            }
        })
    }

    private fun verticalStack(): JPanel {
        return JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            isOpaque = false
            alignmentX = Component.LEFT_ALIGNMENT
        }
    }

    private fun plainLabel(text: String): JBLabel {
        return JBLabel(text, SwingConstants.LEFT).apply {
            putClientProperty("html.disable", true)
        }
    }

    private fun disposeLoadingIcon() {
        loadingIcon?.dispose()
        loadingIcon = null
    }

    override fun dispose() {
        disposed = true
        disposeLoadingIcon()
        removeHierarchyListener(visibilityListener)
        if (registeredVisible) {
            registeredVisible = false
            PrayerCoordinator.getInstance().unregisterPanelVisible()
        }
        heroCard = null
        heroUrgencyBadge = null
        heroCountdownLabel = null
        heroPercentLabel = null
        nextProgressBar = null
        nextRowPanel = null
        nextTimeLabel = null
        lastUrgency = null
    }
}

/**
 * Tracks viewport width inside JBScrollPane so cards wrap/shrink gracefully on narrow sidebars
 * without triggering horizontal scrollbars.
 */
private class ResponsiveVerticalPanel : JPanel(), Scrollable {
    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        isOpaque = false
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize

    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int {
        return JBUI.scale(16)
    }

    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int {
        return visibleRect.height
    }

    override fun getScrollableTracksViewportWidth(): Boolean = true

    override fun getScrollableTracksViewportHeight(): Boolean = false
}

/**
 * Prayer schedule row with rounded selection/next highlight and subtle hover micro-interaction.
 */
private class PrayerRowPanel(
    private val isNext: Boolean,
    var highlightFill: Color?,
) : JPanel(BorderLayout(JBUI.scale(8), 0)) {
    private var hovered = false

    init {
        isOpaque = false
        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                hovered = false
                repaint()
            }
        })
    }

    override fun paintComponent(g: Graphics) {
        val bg = when {
            isNext && highlightFill != null -> highlightFill
            hovered -> PrayerTheme.ROW_HOVER_BACKGROUND
            else -> null
        }
        if (bg != null) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(7).toFloat()
                g2.color = bg
                g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), arc, arc))
            } finally {
                g2.dispose()
            }
        }
        super.paintComponent(g)
    }
}

/**
 * Clickable city header with subtle hover highlight and hand cursor micro-interaction.
 */
private class ClickableHeaderLabel(
    cityName: String,
    private val onClick: () -> Unit,
) : JBLabel(cityName, AllIcons.Actions.Find, SwingConstants.LEFT) {
    private var hovered = false

    init {
        putClientProperty("html.disable", true)
        font = JBFont.h4().asBold()
        iconTextGap = JBUI.scale(6)
        border = JBUI.Borders.empty(3, 5)
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = JadwalShalatBundle.message("toolwindow.city.changeHint")
        accessibleContext?.accessibleDescription = toolTipText
        isOpaque = false

        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                hovered = true
                repaint()
            }

            override fun mouseExited(e: MouseEvent) {
                hovered = false
                repaint()
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.button == MouseEvent.BUTTON1) {
                    onClick()
                }
            }
        })
    }

    override fun paintComponent(g: Graphics) {
        if (hovered) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(6).toFloat()
                g2.color = PrayerTheme.ROW_HOVER_BACKGROUND
                g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), arc, arc))
            } finally {
                g2.dispose()
            }
        }
        super.paintComponent(g)
    }
}
