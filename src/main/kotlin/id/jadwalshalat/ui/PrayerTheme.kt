package id.jadwalshalat.ui

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import id.jadwalshalat.JadwalShalatBundle
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.LayoutManager
import java.awt.RenderingHints
import java.awt.geom.RoundRectangle2D
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants

internal enum class UrgencyLevel {
    NORMAL,
    SOON,
    URGENT,
}

/**
 * Theme-adaptive colors, typography helpers, and rounded Swing primitives tuned for
 * both Light and Dark/Darcula/New UI themes with accessible contrast.
 */
internal object PrayerTheme {
    private const val URGENT_THRESHOLD_MILLIS = 5 * 60_000L
    private const val SOON_THRESHOLD_MILLIS = 15 * 60_000L

    val CARD_BACKGROUND: JBColor = JBColor(Color(0xF8FAFC), Color(0x2B2D30))
    val CARD_BORDER: JBColor = JBColor(Color(0xE2E8F0), Color(0x3C3F44))
    val ROW_HOVER_BACKGROUND: JBColor = JBColor(Color(0xEEF2F6), Color(0x35383D))
    val PROGRESS_TRACK: JBColor = JBColor(Color(0xE2E8F0), Color(0x3E4248))

    val NORMAL_ACCENT: JBColor = JBColor(Color(0x047857), Color(0x6EE7B7))
    val NORMAL_SURFACE: JBColor = JBColor(Color(0xECFDF5), Color(0x1E332B))
    val NORMAL_BORDER: JBColor = JBColor(Color(0xA7F3D0), Color(0x2D5244))

    val SOON_ACCENT: JBColor = JBColor(Color(0xB45309), Color(0xFBBF24))
    val SOON_SURFACE: JBColor = JBColor(Color(0xFFFBEB), Color(0x382D1B))
    val SOON_BORDER: JBColor = JBColor(Color(0xFDE68A), Color(0x5E4926))

    val URGENT_ACCENT: JBColor = JBColor(Color(0xB91C1C), Color(0xF87171))
    val URGENT_SURFACE: JBColor = JBColor(Color(0xFEF2F2), Color(0x3B2326))
    val URGENT_BORDER: JBColor = JBColor(Color(0xFECACA), Color(0x66343A))

    val BADGE_NEUTRAL_BG: JBColor = JBColor(Color(0xE2E8F0), Color(0x3B3F46))
    val BADGE_NEUTRAL_FG: JBColor = JBColor(Color(0x334155), Color(0xCBD5E1))

    val MUTED_BANNER_BG: JBColor = JBColor(Color(0xFFF7ED), Color(0x362B20))
    val MUTED_BANNER_BORDER: JBColor = JBColor(Color(0xFED7AA), Color(0x59422C))
    val MUTED_BANNER_FG: JBColor = JBColor(Color(0x9A3412), Color(0xFDBA74))

    fun urgencyFor(remainingMillis: Long): UrgencyLevel = when {
        remainingMillis <= URGENT_THRESHOLD_MILLIS -> UrgencyLevel.URGENT
        remainingMillis <= SOON_THRESHOLD_MILLIS -> UrgencyLevel.SOON
        else -> UrgencyLevel.NORMAL
    }

    fun accentColor(urgency: UrgencyLevel): JBColor = when (urgency) {
        UrgencyLevel.URGENT -> URGENT_ACCENT
        UrgencyLevel.SOON -> SOON_ACCENT
        UrgencyLevel.NORMAL -> NORMAL_ACCENT
    }

    fun surfaceColor(urgency: UrgencyLevel): JBColor = when (urgency) {
        UrgencyLevel.URGENT -> URGENT_SURFACE
        UrgencyLevel.SOON -> SOON_SURFACE
        UrgencyLevel.NORMAL -> NORMAL_SURFACE
    }

    fun borderColor(urgency: UrgencyLevel): JBColor = when (urgency) {
        UrgencyLevel.URGENT -> URGENT_BORDER
        UrgencyLevel.SOON -> SOON_BORDER
        UrgencyLevel.NORMAL -> NORMAL_BORDER
    }

    fun urgencyBadgeLabel(urgency: UrgencyLevel): String = when (urgency) {
        UrgencyLevel.URGENT -> JadwalShalatBundle.message("toolwindow.badge.urgent")
        UrgencyLevel.SOON -> JadwalShalatBundle.message("toolwindow.badge.soon")
        UrgencyLevel.NORMAL -> JadwalShalatBundle.message("toolwindow.badge.upcoming")
    }

    fun tabularFont(sizeDelta: Float = 0f, bold: Boolean = false): Font {
        val base = JBFont.label()
        val style = if (bold) Font.BOLD else Font.PLAIN
        return Font(Font.MONOSPACED, style, (base.size2D + sizeDelta).toInt().coerceAtLeast(10))
    }

    fun secondaryForeground(): Color = UIUtil.getContextHelpForeground()
}

/**
 * Anti-aliased rounded container card with hairline border that adapts to IDE Light/Dark themes.
 */
internal class RoundedCardPanel(
    layout: LayoutManager,
    var fillColor: Color = PrayerTheme.CARD_BACKGROUND,
    var strokeColor: Color = PrayerTheme.CARD_BORDER,
    private val cornerRadius: Int = 10,
) : JPanel(layout) {
    init {
        isOpaque = false
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = JBUI.scale(cornerRadius).toFloat()
            val inset = 0.5f
            val shape = RoundRectangle2D.Float(
                inset,
                inset,
                (width - 1).coerceAtLeast(0).toFloat(),
                (height - 1).coerceAtLeast(0).toFloat(),
                arc,
                arc,
            )
            g2.color = fillColor
            g2.fill(shape)
            g2.color = strokeColor
            g2.stroke = BasicStroke(1f)
            g2.draw(shape)
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

/**
 * Compact rounded pill badge (e.g., WIB/WITA/WIT or Upcoming/Soon/Imminent) for color-blind-safe status cues.
 */
internal class PillBadgeLabel(
    text: String,
    var pillBackground: Color,
    foregroundColor: Color,
) : JLabel(text, SwingConstants.CENTER) {
    init {
        putClientProperty("html.disable", true)
        isOpaque = false
        foreground = foregroundColor
        font = JBFont.small().asBold()
        border = JBUI.Borders.empty(2, 7)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val arc = height.toFloat()
            g2.color = pillBackground
            g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), arc, arc))
        } finally {
            g2.dispose()
        }
        super.paintComponent(g)
    }
}

/**
 * Sleek rounded pill progress bar with accessible status updates and theme-aware track/fill.
 */
internal class RoundedPillProgressBar(
    initialPercent: Int = 0,
    var fillColor: Color = PrayerTheme.NORMAL_ACCENT,
) : JComponent() {
    var percent: Int = initialPercent.coerceIn(0, 100)
        set(value) {
            val clamped = value.coerceIn(0, 100)
            if (field != clamped) {
                field = clamped
                updateAccessibility()
                repaint()
            }
        }

    var targetPrayerName: String = ""
        set(value) {
            if (field != value) {
                field = value
                updateAccessibility()
            }
        }

    init {
        isOpaque = false
        preferredSize = Dimension(JBUI.scale(100), JBUI.scale(6))
        minimumSize = Dimension(JBUI.scale(40), JBUI.scale(6))
        maximumSize = Dimension(Int.MAX_VALUE, JBUI.scale(6))
        updateAccessibility()
    }

    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PROGRESS_BAR
            }
        }
        return accessibleContext
    }

    private fun updateAccessibility() {
        val ctx = getAccessibleContext()
        ctx.accessibleName = JadwalShalatBundle.message("a11y.progress.name")
        ctx.accessibleDescription = if (targetPrayerName.isNotEmpty()) {
            JadwalShalatBundle.message("a11y.progress.desc", percent, targetPrayerName)
        } else {
            "$percent%"
        }
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val w = width.toFloat()
            val h = height.toFloat()
            val arc = h
            g2.color = PrayerTheme.PROGRESS_TRACK
            g2.fill(RoundRectangle2D.Float(0f, 0f, w, h, arc, arc))

            if (percent > 0 && w > 0f) {
                val fillW = (w * percent / 100f).coerceAtLeast(h.coerceAtMost(w))
                g2.color = fillColor
                g2.fill(RoundRectangle2D.Float(0f, 0f, fillW, h, arc, arc))
            }
        } finally {
            g2.dispose()
        }
    }
}
