package id.jadwalshalat.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import id.jadwalshalat.JadwalShalatBundle
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.BoxLayout
import javax.swing.JPanel
import javax.swing.Scrollable
import javax.swing.SwingConstants

/**
 * Tracks viewport width inside JBScrollPane so cards wrap/shrink gracefully on narrow sidebars
 * without triggering horizontal scrollbars.
 */
internal class ResponsiveVerticalPanel : JPanel(), Scrollable {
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
internal class PrayerRowPanel(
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
 * Keyboard- and pointer-accessible city header with hover highlight, focus ring, and button role.
 */
internal class ClickableHeaderLabel(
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
        isFocusable = true
        isOpaque = false
        getAccessibleContext().accessibleDescription = toolTipText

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
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER || e.keyCode == KeyEvent.VK_SPACE) {
                    e.consume()
                    onClick()
                }
            }
        })
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
    }

    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJLabel() {
                override fun getAccessibleRole(): AccessibleRole = AccessibleRole.PUSH_BUTTON
            }
        }
        return accessibleContext
    }

    override fun paintComponent(g: Graphics) {
        val focused = hasFocus()
        if (hovered || focused) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val arc = JBUI.scale(6).toFloat()
                if (hovered) {
                    g2.color = PrayerTheme.ROW_HOVER_BACKGROUND
                    g2.fill(RoundRectangle2D.Float(0f, 0f, width.toFloat(), height.toFloat(), arc, arc))
                }
                if (focused) {
                    g2.color = JBUI.CurrentTheme.Focus.focusColor()
                    g2.stroke = BasicStroke(1.5f)
                    g2.draw(
                        RoundRectangle2D.Float(
                            1f,
                            1f,
                            (width - 2).coerceAtLeast(0).toFloat(),
                            (height - 2).coerceAtLeast(0).toFloat(),
                            arc,
                            arc,
                        ),
                    )
                }
            } finally {
                g2.dispose()
            }
        }
        super.paintComponent(g)
    }
}
